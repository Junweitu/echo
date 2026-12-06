package tech.echo.app.core.audio

import org.junit.Assert.*
import org.junit.Test

class WebRtcVadDetectorDeviceTest {
    @Test fun nativeClassifierLoadsAndRejectsDigitalSilence() {
        val errors = mutableListOf<Throwable>()
        val detector = WebRtcVadDetector { errors.add(it) }
        try {
            detector.reset()
            repeat(100) {
                val score = detector.probability(ShortArray(AudioConfig.FRAME_SAMPLES))
                if (it > 10) assertTrue(score < AudioConfig.VAD_CONTINUATION_THRESHOLD)
            }
            assertTrue(errors.toString(), errors.isEmpty())
            assertTrue(detector.diagnosticSnapshot().startsWith("vad=webrtc "))
        } finally {
            detector.close()
        }
    }
}
