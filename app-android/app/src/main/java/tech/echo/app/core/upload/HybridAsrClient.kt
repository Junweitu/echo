package tech.echo.app.core.upload

import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * K100 Pro Max 預設辨識策略：
 *
 * 1. Android/Google 系統 SpeechRecognizer：優先追求高準確率、自動標點、低手機算力，
 *    不需要 ASR API Key，也不按 Echo 錄音時數計費。
 * 2. 若系統服務不存在、沒有網路、不支援 EXTRA_AUDIO_SOURCE 或暫時失敗，
 *    自動退回 Google ML Kit 裝置端繁體中文模型。
 *
 * 使用者不需要手動切換；單一片段的第一順位失敗不會讓全天佇列卡死。
 */
@Singleton
class HybridAsrClient @Inject constructor(
    private val systemSpeech: SystemSpeechAsrClient,
    private val onDevice: MlKitOnDeviceAsrClient,
    private val diagnosticsStore: AsrDiagnosticsStore,
) : AsrClient {

    override suspend fun transcribe(audioFile: File): List<AsrUtterance> {
        val startedAt = System.currentTimeMillis()
        return try {
            systemSpeech.transcribe(audioFile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (systemError: Throwable) {
            val systemReason =
                "${systemError.javaClass.simpleName}: ${systemError.message ?: "未知錯誤"}"
            Log.i(
                TAG,
                "system high-accuracy ASR unavailable; falling back to ML Kit: $systemReason",
            )

            try {
                val result = onDevice.transcribe(audioFile)
                val localDiagnostic = diagnosticsStore.consume(audioFile.absolutePath)
                val reasons = buildList {
                    add("系統高準確率辨識失敗：$systemReason")
                    localDiagnostic?.fallbackReason?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
                diagnosticsStore.record(
                    audioFile.absolutePath,
                    AsrDiagnostic(
                        engine = localDiagnostic?.engine ?: "Google ML Kit（本機）",
                        elapsedMs = System.currentTimeMillis() - startedAt,
                        fallbackReason = reasons.joinToString("；"),
                    ),
                )
                result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (localError: Throwable) {
                val localDiagnostic = diagnosticsStore.consume(audioFile.absolutePath)
                val reasons = buildList {
                    add("系統高準確率辨識失敗：$systemReason")
                    localDiagnostic?.fallbackReason?.takeIf { it.isNotBlank() }?.let { add(it) }
                    add("本機辨識最終失敗：${localError.javaClass.simpleName}: ${localError.message ?: "未知錯誤"}")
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
    }

    companion object {
        private const val TAG = "EchoHybridAsr"
    }
}
