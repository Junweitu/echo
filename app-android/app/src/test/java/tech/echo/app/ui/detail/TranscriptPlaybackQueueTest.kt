package tech.echo.app.ui.detail

import org.junit.Assert.*
import org.junit.Test
import tech.echo.app.core.model.TranscriptSegment

class TranscriptPlaybackQueueTest {
    private fun part(id: String, path: String = "/tmp/$id.wav") = TranscriptSegment(
        id = id, speakerKey = null, time = "02:38", speakerLabel = "A",
        claimed = false, audioPath = path, durationMs = 60000L, status = "DONE", text = "",
    )

    @Test fun playsAllElevenPartsInOrderDespiteBackgroundUpdates() {
        val original = (1..11).map { part(it.toString()) }
        val queue = TranscriptPlaybackQueue(original)
        val seen = mutableListOf<String>()
        while (!queue.finished) {
            val latest = original.map { it.copy(audioPath = it.audioPath.replace(".wav", ".ogg")) } + part("12")
            val current = checkNotNull(queue.resolve(latest))
            assertTrue(current.audioPath.endsWith(".ogg"))
            seen.add(current.id)
            queue.advance()
        }
        assertEquals((1..11).map { it.toString() }, seen)
        assertNull(queue.resolve(original))
    }

    @Test fun independentSegmentPlaybackContainsOnlySelectedPart() {
        val selected = part("7")
        val queue = TranscriptPlaybackQueue(listOf(selected))
        assertEquals("7", queue.resolve(listOf(part("1"), selected))?.id)
        queue.advance()
        assertTrue(queue.finished)
    }

    @Test fun failedPartCanBeSkippedWithoutResettingQueue() {
        val parts = listOf(part("a"), part("b"), part("c"))
        val queue = TranscriptPlaybackQueue(parts)
        assertEquals("a", queue.resolve(parts)?.id)
        queue.advance()
        assertEquals("b", queue.resolve(parts)?.id)
        queue.advance()
        assertEquals("c", queue.resolve(parts)?.id)
        queue.advance()
        assertTrue(queue.finished)
    }
}
