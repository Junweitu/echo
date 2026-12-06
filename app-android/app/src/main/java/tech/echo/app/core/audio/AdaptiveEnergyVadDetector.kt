package tech.echo.app.core.audio

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Low-power, energy-based VAD with a stationary-background escape path.
 * Keep a noise-relative continuation threshold, not an absolute low ceiling.
 * During recording, changing energy is protected from noise-floor learning;
 * a sustained, tightly bounded energy plateau may be treated as background.
 * This is a heuristic, not a semantic speech/noise classifier.
 */
class AdaptiveEnergyVadDetector(
    private val minimumSpeechRms: Float = 0.0040f,
    private val speechToNoiseRatio: Float = 2.0f,
) : VadDetector {
    private var noiseFloor = INITIAL_NOISE_FLOOR
    private var smoothedRms = 0f
    private var initialized = false
    private var recordingActive = false
    private val recent = FloatArray(STATIONARY_FRAMES)
    private var recentIndex = 0
    private var recentCount = 0
    private var stationary = false
    private var lastThreshold = 0f
    private var lastProbability = 0f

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
        } else smoothedRms * SMOOTHING_KEEP + rms * (1f - SMOOTHING_KEEP)

        recent[recentIndex] = rms
        recentIndex = (recentIndex + 1) % recent.size
        recentCount = minOf(recentCount + 1, recent.size)
        stationary = false
        if (recentCount == recent.size) {
            var low = Float.MAX_VALUE
            var high = 0f
            var sum = 0f
            for (value in recent) {
                low = minOf(low, value)
                high = maxOf(high, value)
                sum += value
            }
            // Five seconds of nearly unchanged RMS: allow adaptation even inside a
            // recording, preventing a fan/AC plateau from holding recording forever.
            stationary = high <= max(0.0006f, low * STATIONARY_MAX_RATIO)
            if (stationary) {
                val estimate = sum / recent.size
                noiseFloor = estimate.coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
            }
        }

        val relativeRatio = if (recordingActive) speechToNoiseRatio * 0.8f else speechToNoiseRatio
        val threshold = max(minimumSpeechRms, noiseFloor * relativeRatio)
        val ratio = smoothedRms / threshold.coerceAtLeast(0.0001f)
        lastThreshold = threshold
        lastProbability = ((ratio - 0.72f) / 0.56f).coerceIn(0f, 1f)

        // Outside recording, track low energy. During changing speech, freeze
        // the estimate; only the stationary check above can recalibrate it.
        if (!recordingActive && !stationary) {
            if (smoothedRms >= threshold) {
                val ceiling = (smoothedRms / speechToNoiseRatio).coerceAtMost(MAX_NOISE_FLOOR)
                if (ceiling > noiseFloor) {
                    noiseFloor += (ceiling - noiseFloor) * SPEECH_NOISE_RISE_ALPHA
                }
            } else {
                val alpha = if (smoothedRms > noiseFloor) NOISE_RISE_ALPHA else NOISE_FALL_ALPHA
                noiseFloor += (smoothedRms - noiseFloor) * alpha
            }
        }
        noiseFloor = noiseFloor.coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
        return lastProbability
    }

    override fun diagnosticSnapshot(): String =
        "rms=$smoothedRms noiseFloor=$noiseFloor threshold=$lastThreshold probability=$lastProbability stationary=$stationary recording=$recordingActive"

    override fun reset() {
        noiseFloor = INITIAL_NOISE_FLOOR
        smoothedRms = 0f
        initialized = false
        recordingActive = false
        recentIndex = 0
        recentCount = 0
        stationary = false
        lastThreshold = 0f
        lastProbability = 0f
    }

    override fun close() = Unit

    companion object {
        private const val INITIAL_NOISE_FLOOR = 0.0025f
        private const val MIN_NOISE_FLOOR = 0.0008f
        private const val MAX_NOISE_FLOOR = 0.5f
        private const val SMOOTHING_KEEP = 0.55f
        private const val NOISE_RISE_ALPHA = 0.035f
        private const val NOISE_FALL_ALPHA = 0.080f
        private const val SPEECH_NOISE_RISE_ALPHA = 0.0015f
        private const val STATIONARY_FRAMES = 5_000 / AudioConfig.FRAME_MS
        private const val STATIONARY_MAX_RATIO = 1.22f
    }
}
