package tech.echo.app.core.audio

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import android.os.Build
import java.io.File
import kotlin.math.sin

class OpusArchiveEncoderDeviceTest {
    @Test
    fun encodesAndFullyDecodesWavOnDevice() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val wav = File.createTempFile("opus-test-", ".wav", cache)
        val ogg = File.createTempFile("opus-test-", ".ogg", cache)
        try {
            val writer = WavWriter(wav)
            writer.open()
            repeat(30) { frame ->
                writer.writeFrame(ShortArray(AudioConfig.FRAME_SAMPLES) { sample ->
                    (5000 * sin(2 * Math.PI * 440 * (frame * AudioConfig.FRAME_SAMPLES + sample) / AudioConfig.SAMPLE_RATE)).toInt().toShort()
                })
            }
            writer.close()
            OpusArchiveEncoder.encodeAndVerify(wav, ogg)
            assertTrue(ogg.length() in 1L until wav.length())
            assertTrue(wav.isFile)
        } finally {
            wav.delete()
            ogg.delete()
        }
    }
}
