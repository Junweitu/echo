package tech.echo.app.core.audio

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SileroOnnxVadDetectorDeviceTest {
    @Test fun nativeModelLoadsAndProcessesRecurrentSilence() {
        val errors = mutableListOf<Throwable>()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val detector = SileroOnnxVadDetector(context) { errors.add(it) }
        try {
            detector.reset()
            repeat(80) {
                val p = detector.probability(ShortArray(AudioConfig.FRAME_SAMPLES))
                assertTrue(p in 0f..1f)
                if (it >= 20) assertTrue("Silence score: $p", p < .3f)
            }
            assertTrue(errors.toString(), errors.isEmpty())
            val trace = detector.diagnosticSnapshot()
            assertTrue(trace, trace.startsWith("vad=silero_v6.3"))
            assertTrue(trace, trace.contains("inferCalls=250 "))
        } finally {
            detector.close()
        }
    }
}
