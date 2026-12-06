package tech.echo.app.core.audio

import org.junit.Assert.*
import org.junit.Test

class SileroPcmBlocksTest {
    @Test fun eightCaptureBlocksPreserveEverySampleInTwentyFiveModelWindows() {
        val bridge = SileroPcmBlocks()
        val seen = mutableListOf<Short>()
        repeat(8) { frame ->
            val score = bridge.feed(ShortArray(1600) { (frame * 1600 + it).toShort() }) {
                assertEquals(512, it.size)
                seen.addAll(it.toList())
                .75f
            }
            assertEquals(.75f, score, .0001f)
        }
        assertEquals((0 until 12800).map { it.toShort() }, seen)
    }

    @Test fun returnsMaximumAndRetainsRemainder() {
        val bridge = SileroPcmBlocks()
        var calls = 0
        val peak = bridge.feed(ShortArray(1600)) { (++calls) / 10f }
        assertEquals(3, calls)
        assertEquals(.3f, peak, .0001f)
        bridge.feed(ShortArray(448)) { calls++; 0f }
        assertEquals(4, calls)
    }

    @Test fun resetDropsOnlyOldSessionRemainder() {
        val bridge = SileroPcmBlocks()
        bridge.feed(ShortArray(100) { 9 }) { fail("premature inference"); 0f }
        bridge.reset()
        bridge.feed(ShortArray(512) { 7 }) {
            assertTrue(it.all { sample -> sample == 7.toShort() })
            .5f
        }
    }
}
