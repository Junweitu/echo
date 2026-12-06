package tech.echo.app.core.diagnostics

/** Bounded in-memory trace; no microphone PCM, transcript, credentials or network access. */
internal object RecordingDiagnostics {
    private const val LIMIT = 12_000
    private val events = ArrayDeque<DiagnosticEvent>()
    private var evicted = 0L
    private val startedAt = System.currentTimeMillis()

    @Synchronized fun add(message: String) {
        if (events.size >= LIMIT) {
            events.removeFirst()
            evicted++
        }
        events.addLast(DiagnosticEvent(System.currentTimeMillis(), message.take(1000)))
    }

    @Synchronized fun snapshot(): DiagnosticSnapshot =
        DiagnosticSnapshot(startedAt, evicted, events.toList())
}

internal data class DiagnosticEvent(val timeMs: Long, val message: String)
internal data class DiagnosticSnapshot(val processStartMs: Long, val evicted: Long, val events: List<DiagnosticEvent>)
