package tech.echo.app.core.audio

import kotlin.math.roundToInt

/**
 * Require 15 positive 20ms decisions in the preceding 1 second before
 * a positive 100ms block can start or prolong a recording.
 * Sparse positives from background noise should not reset the eight-second
 * silence timer. The 3s pre-roll recovers audio preceding confirmation.
 * This is a speech-evidence gate, not a guarantee of speech identity.
 */
internal class WebRtcSpeechEvidence {
    private val history = IntArray(10)
    private var cursor = 0
    private var sum = 0
    val fraction: Float get() = sum / 50f

    fun filter(raw: Float): Float {
        val votes = (raw.coerceIn(0f, 1f) * 5).roundToInt()
        sum -= history[cursor]
        history[cursor] = votes
        sum += votes
        cursor = (cursor + 1) % history.size
        return if (sum >= 15) raw else 0f
    }

    fun reset() {
        history.fill(0)
        cursor = 0
        sum = 0
    }
}
