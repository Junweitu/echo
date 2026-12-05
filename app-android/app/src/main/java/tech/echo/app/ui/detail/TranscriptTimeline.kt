package tech.echo.app.ui.detail

import tech.echo.app.core.model.TranscriptSegment

data class TranscriptHourSection(
    val hourKey: String,
    val headerLabel: String,
    val segments: List<TranscriptSegment>,
)

object TranscriptTimeline {
    fun sections(segments: List<TranscriptSegment>): List<TranscriptHourSection> {
        val sorted = mergeConversations(segments).sortedWith(
            compareByDescending<TranscriptSegment> { it.startTimeMs }
                .thenByDescending { it.id }
        )
        return sorted
            .groupBy { it.hourKey() }
            .map { (hour, rows) ->
                TranscriptHourSection(
                    hourKey = hour,
                    headerLabel = "$hour:00",
                    segments = rows,
                )
            }
    }

    /** Only explicitly linked new recordings are merged; no guessing from old timestamps. */
    fun mergeConversations(segments: List<TranscriptSegment>): List<TranscriptSegment> =
        segments.groupBy { it.conversationId?.let { id -> "conversation:$id" } ?: "segment:${it.id}" }
            .values.map { rows ->
                val ordered = rows.sortedWith(compareBy<TranscriptSegment> { it.startTimeMs }.thenBy { it.id })
                val first = ordered.first()
                if (ordered.size == 1) first else first.copy(
                    durationMs = ordered.sumOf { it.durationMs },
                    text = ordered.joinToString("\n") { it.transcriptText },
                    transcriptText = ordered.joinToString("\n") { it.transcriptText },
                    parts = ordered,
                )
            }

    fun itemIndexByHour(sections: List<TranscriptHourSection>): Map<String, Int> {
        var itemIndex = 0
        return buildMap {
            sections.forEach { section ->
                put(section.hourKey, itemIndex)
                itemIndex += 1 + section.segments.size
            }
        }
    }

    private fun TranscriptSegment.hourKey(): String =
        time.substringBefore(':', missingDelimiterValue = time)
            .filter { it.isDigit() }
            .padStart(2, '0')
            .takeLast(2)
}
