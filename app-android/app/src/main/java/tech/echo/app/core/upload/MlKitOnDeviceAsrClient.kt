package tech.echo.app.core.upload

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.echo.app.core.audio.AudioConfig
import tech.echo.app.core.audio.WavWriter
import java.io.File
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Google ML Kit 裝置端繁體中文 ASR。
 *
 * 目標：
 * 1. 不使用火山/豆包等按時數計費的 ASR。
 * 2. Echo 先用低功耗 VAD 錄成 WAV；辨識器直接讀檔，不再搶第二支麥克風。
 * 3. 優先 Advanced（Gemini Nano，本機、品質較高）；裝置/AICore 不支援時退回 Basic。
 * 4. 兩種模式都使用 cmn-Hant-TW，最後仍由 TraditionalChinese 做一道繁體保險。
 *
 * 模型第一次使用可能需要下載；完成後辨識在裝置端執行。
 */
@Singleton
class MlKitOnDeviceAsrClient @Inject constructor(
    private val diagnosticsStore: AsrDiagnosticsStore,
) : AsrClient {

    private val recognizerMutex = Mutex()
    private var prepared: PreparedRecognizer? = null
    private var forceBasic = false
    private var advancedUnavailableReason: String? = null

    override suspend fun transcribe(audioFile: File): List<AsrUtterance> =
        recognizerMutex.withLock {
            require(audioFile.exists()) { "錄音檔案不存在：${audioFile.absolutePath}" }
            val startedAt = System.currentTimeMillis()

            try {
                val result = recognizeWithFallback(audioFile)
                val elapsed = System.currentTimeMillis() - startedAt
                diagnosticsStore.record(
                    audioFile.absolutePath,
                    AsrDiagnostic(
                        engine = result.engine,
                        elapsedMs = elapsed,
                        fallbackReason = result.fallbackReason,
                    ),
                )

                if (result.text.isBlank()) {
                    emptyList()
                } else {
                    listOf(
                        AsrUtterance(
                            speakerLabel = null,
                            text = result.text,
                            startMs = 0L,
                            endMs = wavDurationMs(audioFile),
                        )
                    )
                }
            } catch (t: Throwable) {
                diagnosticsStore.record(
                    audioFile.absolutePath,
                    AsrDiagnostic(
                        engine = prepared?.label ?: "Google ML Kit（本機）",
                        elapsedMs = System.currentTimeMillis() - startedAt,
                        fallbackReason = t.message ?: t.javaClass.simpleName,
                    ),
                )
                throw t
            }
        }

    /**
     * Advanced 若「準備成功但真正辨識失敗」，自動關閉它並只重試一次 Basic。
     * 這對中國版 HyperOS / AICore 狀態不完整的裝置特別重要：
     * 不會因為 Advanced 不可用而整條全天轉寫停擺。
     */
    private suspend fun recognizeWithFallback(audioFile: File): RecognitionResult {
        val first = ensureRecognizer()
        try {
            return RecognitionResult(
                text = recognizeFile(first.client, audioFile),
                engine = first.label,
                fallbackReason = first.fallbackReason,
            )
        } catch (noSpeech: NoSpeechDetectedException) {
            throw noSpeech
        } catch (advancedError: Throwable) {
            if (first.mode != SpeechRecognizerOptions.Mode.MODE_ADVANCED) throw advancedError

            runCatching { first.client.close() }
            prepared = null
            forceBasic = true
            advancedUnavailableReason =
                "Advanced 辨識失敗，已自動改用 Basic：${advancedError.message ?: advancedError.javaClass.simpleName}"

            val basic = ensureRecognizer()
            return RecognitionResult(
                text = recognizeFile(basic.client, audioFile),
                engine = basic.label,
                fallbackReason = advancedUnavailableReason,
            )
        }
    }

    private suspend fun recognizeFile(client: SpeechRecognizer, audioFile: File): String {
        val finalTexts = mutableListOf<String>()

        AudioSource.fromFile(audioFile).use { source ->
            val request = speechRecognizerRequest {
                audioSource = source
                recognitionOptions {
                    // 靜態檔案不需要字詞時間；alpha2 對 ONE_SHOT 音源也要求關閉。
                    enableWordTiming = false
                }
            }

            client.startRecognition(request).collect { response ->
                when (response) {
                    is SpeechRecognizerResponse.FinalTextResponse -> {
                        val text = response.text.trim()
                        if (text.isNotEmpty()) finalTexts += text
                    }
                    is SpeechRecognizerResponse.ErrorResponse -> {
                        val message = response.e.message ?: "未知錯誤"
                        if (
                            response.e.errorCode == 0 &&
                            message.contains("NO_SPEECH_DETECTED", ignoreCase = true)
                        ) {
                            throw NoSpeechDetectedException(
                                "Google 本機語音辨識未偵測到可辨識語音：$message (code=${response.e.errorCode})"
                            )
                        }
                        throw IOException(
                            "Google 本機語音辨識失敗：$message (code=${response.e.errorCode})"
                        )
                    }
                    else -> Unit
                }
            }
        }

        return finalTexts.joinToString(" ").trim()
    }

    private suspend fun ensureRecognizer(): PreparedRecognizer {
        prepared?.let { return it }

        if (!forceBasic) {
            prepareMode(
                SpeechRecognizerOptions.Mode.MODE_ADVANCED,
                "Google ML Kit Advanced（本機）",
            )?.let {
                prepared = it
                return it
            }
        }

        val basic = prepareMode(
            SpeechRecognizerOptions.Mode.MODE_BASIC,
            "Google ML Kit Basic（本機）",
        ) ?: throw AsrConfigurationException(
            buildString {
                append("這台手機目前沒有可用的 Google 本機繁體中文語音模型。")
                advancedUnavailableReason?.let {
                    append(" Advanced：")
                    append(it)
                    append("。")
                }
                append("請確認 Google Play 服務 / Speech Services by Google / Android AICore 已更新，")
                append("保持網路連線後回到設定頁重新測試。")
            }
        )

        prepared = basic.copy(fallbackReason = advancedUnavailableReason)
        return prepared!!
    }

    private suspend fun prepareMode(
        mode: Int,
        label: String,
    ): PreparedRecognizer? {
        val locale = Locale.Builder().setLanguageTag(LOCALE_TAG).build()
        val client = SpeechRecognition.getClient(
            speechRecognizerOptions {
                this.locale = locale
                preferredMode = mode
            }
        )

        try {
            var status = client.checkStatus()
            when (status) {
                FeatureStatus.AVAILABLE -> Unit
                FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                    var downloadFailure: Throwable? = null
                    client.download().collect { downloadStatus ->
                        if (downloadStatus is DownloadStatus.DownloadFailed) {
                            downloadFailure = downloadStatus.e
                        }
                    }
                    downloadFailure?.let { throw it }
                    status = client.checkStatus()
                    if (status != FeatureStatus.AVAILABLE) {
                        throw IllegalStateException("模型下載後仍不可用，status=$status")
                    }
                }
                else -> {
                    if (mode == SpeechRecognizerOptions.Mode.MODE_ADVANCED) {
                        advancedUnavailableReason = "Advanced 模式不可用，status=$status"
                    }
                    client.close()
                    return null
                }
            }

            // warmup 失敗不等於模型不可辨識；真正 startRecognition 時仍可再驗證。
            runCatching { client.warmup() }

            return PreparedRecognizer(
                client = client,
                mode = mode,
                label = label,
                fallbackReason = if (mode == SpeechRecognizerOptions.Mode.MODE_BASIC) {
                    advancedUnavailableReason
                } else {
                    null
                },
            )
        } catch (t: Throwable) {
            if (mode == SpeechRecognizerOptions.Mode.MODE_ADVANCED) {
                advancedUnavailableReason =
                    "Advanced 模式初始化失敗：${t.message ?: t.javaClass.simpleName}"
            }
            runCatching { client.close() }
            return null
        }
    }

    private fun wavDurationMs(file: File): Long {
        val pcmBytes = (file.length() - WavWriter.WAV_HEADER_SIZE).coerceAtLeast(0L)
        val bytesPerSecond = AudioConfig.SAMPLE_RATE * 2L
        return pcmBytes * 1000L / bytesPerSecond
    }

    private data class PreparedRecognizer(
        val client: SpeechRecognizer,
        val mode: Int,
        val label: String,
        val fallbackReason: String? = null,
    )

    private data class RecognitionResult(
        val text: String,
        val engine: String,
        val fallbackReason: String?,
    )

    companion object {
        private const val LOCALE_TAG = "cmn-Hant-TW"
    }
}
