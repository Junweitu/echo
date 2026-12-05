package tech.echo.app.core.summary

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.echo.app.core.data.db.SegmentEntity
import tech.echo.app.core.data.db.SegmentStatus

class CorrectedTranscriptSummaryTest {
    @Test
    fun correctionIsUsedWithoutOverwritingStoredRecognition() {
        val original = "預計報價9200元"
        val segment = SegmentEntity(
            id = "amount", date = "20261206", startTime = 0L,
            durationMs = 1000L, audioPath = "/tmp/amount.ogg",
            transcriptText = original, status = SegmentStatus.DONE.name,
            correctedTranscriptText = "預計報價92500元",
        )
        val prompt = SummaryPromptBuilder.build("20261206", listOf(segment), convertToTraditional = { it })
        assertTrue(prompt.contains("預計報價92500元"))
        assertFalse(prompt.contains(original))
        assertTrue(segment.transcriptText == original)
        val restored = SummaryPromptBuilder.build("20261206", listOf(segment.copy(correctedTranscriptText = null)), convertToTraditional = { it })
        assertTrue(restored.contains(original))
    }
}
