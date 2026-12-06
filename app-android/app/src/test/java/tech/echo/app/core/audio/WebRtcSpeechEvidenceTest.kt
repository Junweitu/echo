package tech.echo.app.core.audio

import org.junit.Assert.*
import org.junit.Test

class WebRtcSpeechEvidenceTest {
    @Test fun sparseFalsePositivesCannotKeepRecordingAlive() {
        val gate = WebRtcSpeechEvidence()
        val state = VadStateMachine()
        repeat(30) { state.feed(gate.filter(1f)) }
        var endCount = 0
        var restartCount = 0
        repeat(1800) { i ->
            val raw = if (i % 10 == 0) 1f else 0f
            when (state.feed(gate.filter(raw))) {
                is VadEvent.SegmentEnd -> endCount++
                is VadEvent.SegmentStart -> restartCount++
                is VadEvent.SegmentSplit -> fail("Sparse noise must not prolong a recording into a split")
                else -> Unit
            }
        }
        assertEquals(1, endCount)
        assertEquals(0, restartCount)
        repeat(30) {
            if (state.feed(gate.filter(1f)) is VadEvent.SegmentStart) restartCount++
        }
        assertEquals(1, restartCount)
    }

    @Test fun sustainedSpeechSurvivesGateAndQuietContinuation() {
        val gate = WebRtcSpeechEvidence()
        repeat(10) { gate.filter(1f) }
        repeat(100) { assertEquals(0.4f, gate.filter(0.4f), 0.0001f) }
    }

    @Test fun evidenceWindowExpiresAndResetClearsIt() {
        val gate = WebRtcSpeechEvidence()
        repeat(10) { gate.filter(1f) }
        assertEquals(1f, gate.fraction, 0.0001f)
        repeat(10) { gate.filter(0f) }
        assertEquals(0f, gate.fraction, 0.0001f)
        repeat(2) { assertEquals(0f, gate.filter(1f), 0.0001f) }
        assertEquals(1f, gate.filter(1f), 0.0001f)
        gate.reset()
        assertEquals(0f, gate.fraction, 0.0001f)
        assertEquals(0f, gate.filter(1f), 0.0001f)
    }
}
