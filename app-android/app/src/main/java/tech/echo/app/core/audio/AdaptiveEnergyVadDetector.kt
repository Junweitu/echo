package tech.echo.app.core.audio

import kotlin.math.max
import kotlin.math.sqrt

/**
 * 全天待命用的超低功耗 VAD。
 *
 * 不執行神經網路推論，只對 16 kHz PCM 計算 RMS 能量並動態追蹤環境底噪。
 * 目的不是取代 ASR，而是用極低 CPU 成本找出「值得送去本機 ASR」的片段。
 *
 * - 安靜環境：最低門檻避免把麥克風本底噪當成人聲。
 * - 有風扇/冷氣等穩定底噪：noiseFloor 會逐步跟隨，避免長時間誤觸發。
 * - 真正說話：通常會瞬間高於底噪數倍，交由 VadStateMachine 做起止去抖。
 */
class AdaptiveEnergyVadDetector(
    private val minimumSpeechRms: Float = 0.0040f,
    private val speechToNoiseRatio: Float = 2.0f,
) : VadDetector {

    private var noiseFloor = INITIAL_NOISE_FLOOR
    private var smoothedRms = 0f
    private var initialized = false
    private var recordingActive = false

    override fun setRecordingActive(active: Boolean) {
        recordingActive = active
    }

    override fun probability(frame: ShortArray): Float {
        if (frame.isEmpty()) return 0f

        var sumSquares = 0.0
        for (sample in frame) {
            val v = sample / 32768.0
            sumSquares += v * v
        }
        val rms = sqrt(sumSquares / frame.size).toFloat()

        smoothedRms = if (!initialized) {
            initialized = true
            rms
        } else {
            smoothedRms * SMOOTHING_KEEP + rms * (1f - SMOOTHING_KEEP)
        }

        val idleThreshold = max(minimumSpeechRms, noiseFloor * speechToNoiseRatio)
        // 收音啟動後固定背景估計，並限制續錄門檻，避免較小聲的後續句被噪音門檻吞掉。
        val threshold = if (recordingActive) minOf(idleThreshold, max(minimumSpeechRms, 0.006f)) else idleThreshold
        val ratio = smoothedRms / threshold.coerceAtLeast(0.0001f)

        // 靜音/普通底噪快速跟隨；超過語音門檻時仍非常緩慢向上適應，
        // 避免突然出現的持續性風扇或車內噪音讓 Echo 永久錄音。
        val likelySpeech = smoothedRms >= threshold
        if (recordingActive) {
            // 錄音期間不提高或降低背景估計，強制切段時也不重新校準。
        } else if (likelySpeech) {
            val ceiling = (smoothedRms / speechToNoiseRatio).coerceAtMost(MAX_NOISE_FLOOR)
            if (ceiling > noiseFloor) {
                noiseFloor += (ceiling - noiseFloor) * SPEECH_NOISE_RISE_ALPHA
            }
        } else {
            val alpha = if (smoothedRms > noiseFloor) NOISE_RISE_ALPHA else NOISE_FALL_ALPHA
            noiseFloor += (smoothedRms - noiseFloor) * alpha
        }
        noiseFloor = noiseFloor.coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)

        // VadStateMachine 以 0.5 當門檻。這裡把 threshold 附近映射成平滑機率，
        // 避免非常接近門檻時每幀在 0/1 之間抖動。
        return ((ratio - 0.72f) / 0.56f).coerceIn(0f, 1f)
    }

    override fun reset() {
        noiseFloor = INITIAL_NOISE_FLOOR
        smoothedRms = 0f
        initialized = false
        recordingActive = false
    }

    override fun close() = Unit

    companion object {
        private const val INITIAL_NOISE_FLOOR = 0.0025f
        private const val MIN_NOISE_FLOOR = 0.0008f
        private const val MAX_NOISE_FLOOR = 0.0300f
        private const val SMOOTHING_KEEP = 0.55f
        private const val NOISE_RISE_ALPHA = 0.035f
        private const val NOISE_FALL_ALPHA = 0.080f
        private const val SPEECH_NOISE_RISE_ALPHA = 0.0015f
    }
}
