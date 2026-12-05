package tech.echo.app.core.upload

import android.util.Log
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
) : AsrClient {

    override suspend fun transcribe(audioFile: File): List<AsrUtterance> {
        return try {
            systemSpeech.transcribe(audioFile)
        } catch (systemError: Throwable) {
            Log.i(
                TAG,
                "system high-accuracy ASR unavailable; falling back to ML Kit: " +
                    "${systemError.javaClass.simpleName}: ${systemError.message}",
            )
            onDevice.transcribe(audioFile)
        }
    }

    companion object {
        private const val TAG = "EchoHybridAsr"
    }
}
