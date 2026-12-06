package tech.echo.app.core.audio

import org.junit.Assert.*
import org.junit.Test

class WebRtcFrameVotesTest {
    @Test fun allSamplesAreClassifiedInOrderWithoutLoss() {
        val frame = ShortArray(AudioConfig.FRAME_SAMPLES) { it.toShort() }
        val received = mutableListOf<Short>()
        val votes = WebRtcFrameVotes { chunk ->
            assertEquals(320, chunk.size)
            received.addAll(chunk.toList())
            chunk[0] >= 640
        }
        assertEquals(0.6f, votes.score(frame), 0.0001f)
        assertEquals(frame.toList(), received)
    }

    @Test fun isolatedPositiveCannotStartOrContinueRecording() {
        var i = 0
        val votes = WebRtcFrameVotes { i++ % 5 == 0 }
        val score = votes.score(ShortArray(AudioConfig.FRAME_SAMPLES))
        assertTrue(score < AudioConfig.VAD_THRESHOLD)
        assertTrue(score < AudioConfig.VAD_CONTINUATION_THRESHOLD)
    }

    @Test fun twoPositiveFramesCanProtectOngoingSpeech() {
        var i = 0
        val votes = WebRtcFrameVotes { i++ % 5 < 2 }
        val score = votes.score(ShortArray(AudioConfig.FRAME_SAMPLES))
        assertTrue(score < AudioConfig.VAD_THRESHOLD)
        assertTrue(score >= AudioConfig.VAD_CONTINUATION_THRESHOLD)
    }
}
