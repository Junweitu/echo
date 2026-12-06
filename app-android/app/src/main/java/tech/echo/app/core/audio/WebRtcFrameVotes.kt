package tech.echo.app.core.audio

/** Convert five 20ms decisions into one 100ms speech score.
 * A single positive decision alone must not keep a recording active.
 */
internal class WebRtcFrameVotes(private val classify: (ShortArray) -> Boolean) {
    private val chunk = ShortArray(320)

    fun score(frame: ShortArray): Float {
        require(frame.size == AudioConfig.FRAME_SAMPLES)
        var speech = 0
        for (offset in frame.indices step chunk.size) {
            frame.copyInto(chunk, 0, offset, offset + chunk.size)
            if (classify(chunk)) speech++
        }
        return speech / 5f
    }
}
