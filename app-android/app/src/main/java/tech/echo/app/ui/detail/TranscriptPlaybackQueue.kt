package tech.echo.app.ui.detail

import tech.echo.app.core.model.TranscriptSegment

/** Stable order for a single playback session; resolve the current path immediately before opening. */
internal class TranscriptPlaybackQueue(parts: List<TranscriptSegment>) {
    private val ids = parts.map { it.id }
    private val original = parts.associateBy { it.id }
    val size: Int get() = ids.size
    var index: Int = 0
        private set
    val finished: Boolean get() = index >= size

    fun resolve(latest: List<TranscriptSegment>): TranscriptSegment? {
        val id = ids.getOrNull(index) ?: return null
        return latest.firstOrNull { it.id == id } ?: original[id]
    }

    fun advance() { if (!finished) index++ }
}
