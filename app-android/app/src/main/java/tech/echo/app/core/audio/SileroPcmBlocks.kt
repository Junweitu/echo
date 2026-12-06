package tech.echo.app.core.audio

/**
 * Reframe 100ms capture blocks into the official 512-sample Silero windows.
 * Incomplete windows carry over to the next capture block without dropping samples.
 */
internal class SileroPcmBlocks {
    private val block = ShortArray(512)
    private var used = 0

    fun feed(frame: ShortArray, infer: (ShortArray) -> Float): Float {
        var offset = 0
        var peak = 0f
        while (offset < frame.size) {
            val count = minOf(block.size - used, frame.size - offset)
            frame.copyInto(block, used, offset, offset + count)
            used += count
            offset += count
            if (used == block.size) {
                used = 0
                peak = maxOf(peak, infer(block))
            }
        }
        return peak
    }

    fun reset() {
        used = 0
        block.fill(0)
    }
}
