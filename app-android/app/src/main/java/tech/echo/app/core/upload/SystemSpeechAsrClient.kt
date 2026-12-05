package tech.echo.app.core.upload

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tech.echo.app.core.audio.AudioConfig
import tech.echo.app.core.audio.WavWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * HyperOS 高準確率 ASR 第一順位。
 *
 * Android 13 / API 33 起，RecognitionService 可以透過 EXTRA_AUDIO_SOURCE 直接讀取
 * Echo 已錄好的 PCM，而不是再次打開麥克風。這讓全天錄音可持續進行，不會出現
 * 「兩個 App 搶麥克風」的問題。
 *
 * 使用裝置目前的「系統語音辨識服務」（有 Google Speech Services 時通常由其處理）。
 * 不需要申請雲端 ASR API Key，也沒有 Echo 端的按分鐘/小時計費；實際辨識服務
 * 可能使用網路，因此這條路以準確率與低手機算力消耗為優先。
 */
@Singleton
class SystemSpeechAsrClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val diagnosticsStore: AsrDiagnosticsStore,
) {

    suspend fun transcribe(audioFile: File): List<AsrUtterance> {
        if (Build.VERSION.SDK_INT < 33) {
            throw UnsupportedOperationException("系統高準確率音訊注入需要 Android 13 以上")
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            throw UnsupportedOperationException("這台手機目前沒有可用的系統語音辨識服務")
        }

        val startedAt = System.currentTimeMillis()
        val rawPcm = createRawPcmFile(audioFile)

        return try {
            val text = try {
                withTimeout(RECOGNITION_TIMEOUT_MS) {
                    recognizeRawPcm(rawPcm)
                }.trim()
            } catch (timeout: TimeoutCancellationException) {
                throw IOException("系統語音辨識逾時（30 秒）", timeout)
            }

            if (text.isBlank()) throw IOException("系統語音辨識沒有回傳文字")

            diagnosticsStore.record(
                audioFile.absolutePath,
                AsrDiagnostic(
                    engine = "Google／系統高準確率語音辨識",
                    elapsedMs = System.currentTimeMillis() - startedAt,
                    fallbackReason = null,
                ),
            )

            listOf(
                AsrUtterance(
                    speakerLabel = null,
                    text = text,
                    startMs = 0L,
                    endMs = wavDurationMs(audioFile),
                )
            )
        } finally {
            rawPcm.delete()
        }
    }

    /**
     * RecognitionService 的 EXTRA_AUDIO_SOURCE 要的是 raw PCM，不是含 44-byte header 的 WAV。
     * 每個語音片段最多約 60 秒，臨時檔通常不到 2 MB；辨識完成立即刪除。
     */
    private fun createRawPcmFile(wav: File): File {
        require(wav.exists()) { "錄音檔案不存在：${wav.absolutePath}" }
        val out = File.createTempFile("echo-system-asr-", ".pcm", context.cacheDir)

        FileInputStream(wav).use { input ->
            var remaining = WavWriter.WAV_HEADER_SIZE.toLong()
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped <= 0) {
                    if (input.read() == -1) throw IOException("WAV 檔案過短")
                    remaining -= 1
                } else {
                    remaining -= skipped
                }
            }
            FileOutputStream(out).use { output ->
                input.copyTo(output, DEFAULT_COPY_BUFFER)
            }
        }
        return out
    }

    private suspend fun recognizeRawPcm(rawPcm: File): String =
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                val recognizer = try {
                    SpeechRecognizer.createSpeechRecognizer(context)
                } catch (t: Throwable) {
                    continuation.resumeWith(Result.failure(t))
                    return@suspendCancellableCoroutine
                }

                val pfd = try {
                    ParcelFileDescriptor.open(rawPcm, ParcelFileDescriptor.MODE_READ_ONLY)
                } catch (t: Throwable) {
                    runCatching { recognizer.destroy() }
                    continuation.resumeWith(Result.failure(t))
                    return@suspendCancellableCoroutine
                }

                var completed = false

                fun finish(result: Result<String>) {
                    if (completed) return
                    completed = true
                    runCatching { pfd.close() }
                    runCatching { recognizer.destroy() }
                    if (continuation.isActive) continuation.resumeWith(result)
                }

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit

                    override fun onError(error: Int) {
                        finish(
                            Result.failure(
                                SystemSpeechException(
                                    errorCode = error,
                                    errorName = errorName(error),
                                )
                            )
                        )
                    }

                    override fun onResults(results: Bundle?) {
                        val texts = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            .orEmpty()
                            .map(String::trim)
                            .filter(String::isNotEmpty)

                        if (texts.isEmpty()) {
                            finish(Result.failure(IOException("系統語音辨識沒有回傳文字")))
                        } else {
                            // 開啟 EXTRA_ENABLE_FORMATTING 時，支援的服務會把格式化結果放第一筆。
                            finish(Result.success(texts.first()))
                        }
                    }
                })

                continuation.invokeOnCancellation {
                    if (!completed) {
                        completed = true
                        runCatching { recognizer.cancel() }
                        runCatching { pfd.close() }
                        runCatching { recognizer.destroy() }
                    }
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-TW")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)

                    // 追求「像三星語音錄製一樣」的標點與完整句型，而不是最低延遲。
                    putExtra(
                        RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                        RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY,
                    )

                    // 常見工作領域詞彙；RecognitionService 不支援時會安全忽略。
                    putStringArrayListExtra(
                        RecognizerIntent.EXTRA_BIASING_STRINGS,
                        ArrayList(DOMAIN_BIAS_TERMS),
                    )

                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(
                        RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                    putExtra(
                        RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                        AudioConfig.SAMPLE_RATE,
                    )
                }

                runCatching { recognizer.startListening(intent) }
                    .onFailure { finish(Result.failure(it)) }
            }
        }

    private fun wavDurationMs(file: File): Long {
        val pcmBytes = (file.length() - WavWriter.WAV_HEADER_SIZE).coerceAtLeast(0L)
        return pcmBytes * 1000L / (AudioConfig.SAMPLE_RATE * 2L)
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "ERROR_TOO_MANY_REQUESTS"
        else -> "UNKNOWN"
    }

    companion object {
        private const val RECOGNITION_TIMEOUT_MS = 30_000L
        private const val DEFAULT_COPY_BUFFER = 64 * 1024

        private val DOMAIN_BIAS_TERMS = listOf(
            "監視器", "監視系統", "攝影機", "網路設備", "網路", "交換器", "路由器",
            "Wi-Fi", "光纖", "光纖熔接", "門禁", "電話總機", "公共廣播",
            "車牌辨識", "柵欄機", "DVR", "NVR", "PoE", "報價", "客戶", "工程",
        )
    }
}
