package tech.echo.app.core.upload

import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * K100 Pro Max 預設辨識策略：
 *
 * 1. Android/Google 系統 SpeechRecognizer 優先；若 HyperOS 回 ERROR_CLIENT，
 *    視為這個程序內不相容並熔斷，不再每個片段重試浪費電。
 * 2. 自動退回 Google ML Kit 裝置端；Advanced 可用時優先 Advanced。
 * 3. NO_SPEECH_DETECTED 是內容層級結果，不是引擎故障。
 */
@Singleton
class HybridAsrClient @Inject constructor(
    private val systemSpeech: SystemSpeechAsrClient,
    private val onDevice: MlKitOnDeviceAsrClient,
    private val diagnosticsStore: AsrDiagnosticsStore,
) : AsrClient {

    @Volatile
    private var systemDisabledReason: String? = null

    override suspend fun transcribe(audioFile: File): List<AsrUtterance> {
        val startedAt = System.currentTimeMillis()
        // K100 實機已反覆出現 ERROR_CLIENT；暫停自動系統辨識以排除搶麥克風風險。
        // 設定頁獨立 SystemSpeechDiagnostic 仍可手動測試。
        if (!ENABLE_AUTOMATIC_SYSTEM_ASR) {
            return transcribeOnDevice(audioFile, startedAt, "為保護連續錄音，暫停系統語音辨識")
        }
        val disabled = systemDisabledReason
        if (disabled != null) {
            return transcribeOnDevice(
                audioFile = audioFile,
                startedAt = startedAt,
                systemReason = "系統高準確率辨識已在本工作階段停用：$disabled",
            )
        }

        return try {
            systemSpeech.transcribe(audioFile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (systemError: Throwable) {
            val systemReason =
                "${systemError.javaClass.simpleName}: ${systemError.message ?: "未知錯誤"}"

            if (systemError is SystemSpeechException && systemError.errorCode == SYSTEM_ERROR_CLIENT) {
                systemDisabledReason = systemReason
                Log.i(
                    TAG,
                    "system high-accuracy ASR disabled after ERROR_CLIENT: $systemReason",
                )
            } else {
                Log.i(
                    TAG,
                    "system high-accuracy ASR unavailable; falling back to ML Kit: $systemReason",
                )
            }

            transcribeOnDevice(
                audioFile = audioFile,
                startedAt = startedAt,
                systemReason = "系統高準確率辨識失敗：$systemReason",
            )
        }
    }

    private suspend fun transcribeOnDevice(
        audioFile: File,
        startedAt: Long,
        systemReason: String,
    ): List<AsrUtterance> {
        try {
            val result = onDevice.transcribe(audioFile)
            val localDiagnostic = diagnosticsStore.consume(audioFile.absolutePath)
            val reasons = buildList {
                add(systemReason)
                localDiagnostic?.fallbackReason
                    ?.takeIf { it.isNotBlank() }
                    ?.let { add(it) }
            }
            diagnosticsStore.record(
                audioFile.absolutePath,
                AsrDiagnostic(
                    engine = localDiagnostic?.engine ?: "Google ML Kit（本機）",
                    elapsedMs = System.currentTimeMillis() - startedAt,
                    fallbackReason = reasons.joinToString("；"),
                ),
            )
            return result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (localError: Throwable) {
            val localDiagnostic = diagnosticsStore.consume(audioFile.absolutePath)
            val reasons = buildList {
                add(systemReason)
                localDiagnostic?.fallbackReason
                    ?.takeIf { it.isNotBlank() }
                    ?.let { add(it) }
                if (localError !is NoSpeechDetectedException) {
                    add(
                        "本機辨識最終失敗：" +
                            "${localError.javaClass.simpleName}: " +
                            "${localError.message ?: "未知錯誤"}"
                    )
                }
            }
            diagnosticsStore.record(
                audioFile.absolutePath,
                AsrDiagnostic(
                    engine = localDiagnostic?.engine ?: "Google ML Kit（本機）",
                    elapsedMs = System.currentTimeMillis() - startedAt,
                    fallbackReason = reasons.joinToString("；"),
                ),
            )
            throw localError
        }
    }

    companion object {
        private const val TAG = "EchoHybridAsr"
        private const val ENABLE_AUTOMATIC_SYSTEM_ASR = false
        private const val SYSTEM_ERROR_CLIENT = 5
    }
}
