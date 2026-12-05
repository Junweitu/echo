package tech.echo.app.core.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import androidx.annotation.RequiresApi
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Uses Android's native codec. First ASR is always run against the original WAV.
 * Full decode verification checks that the archive contains readable audio to the expected end.
 * This checks structural integrity and length, not lossless sample equality (Opus is lossy).
 */
@RequiresApi(29)
internal object OpusArchiveEncoder {
    const val BITRATE = 32_000
    private const val MIME = "audio/opus"
    private const val RATE = AudioConfig.SAMPLE_RATE
    private const val PCM_BYTES_PER_SAMPLE = 2
    private const val FRAME_BYTES = RATE / 50 * PCM_BYTES_PER_SAMPLE // 20 ms
    private const val WAIT_US = 10_000L
    private const val TIMEOUT_MS = 45_000L

    fun encodeAndVerify(source: File, destination: File, checkActive: () -> Unit = {}) {
        require(source.canonicalFile != destination.canonicalFile)
        val sourceSamples = RandomAccessFile(source, "r").use { input ->
            val dataBytes = validatedPcmBytes(input)
            encode(input, dataBytes, destination, checkActive)
            dataBytes / PCM_BYTES_PER_SAMPLE
        }
        checkActive()
        val decodedDurationUs = decodeDurationUs(destination, checkActive)
        val expectedUs = sourceSamples * 1_000_000L / RATE
        // Allow modest codec priming/padding differences, but reject a truncated tail.
        val toleranceUs = minOf(120_000L, maxOf(40_000L, expectedUs / 20))
        require(decodedDurationUs > 0 && abs(decodedDurationUs - expectedUs) <= toleranceUs) {
            "Opus duration mismatch expected=$expectedUs actual=$decodedDurationUs"
        }
    }

    private fun validatedPcmBytes(input: RandomAccessFile): Long {
        require(input.length() > WavWriter.WAV_HEADER_SIZE)
        val header = ByteArray(WavWriter.WAV_HEADER_SIZE)
        input.readFully(header)
        val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        require(String(header, 0, 4, Charsets.US_ASCII) == "RIFF")
        require(String(header, 8, 4, Charsets.US_ASCII) == "WAVE")
        require(String(header, 12, 4, Charsets.US_ASCII) == "fmt ")
        require(String(header, 36, 4, Charsets.US_ASCII) == "data")
        require(b.getInt(16) == 16 && b.getShort(20).toInt() == 1)
        require(b.getShort(22).toInt() == 1 && b.getInt(24) == RATE && b.getShort(34).toInt() == 16)
        val data = b.getInt(40).toLong()
        require(data > 0 && data % PCM_BYTES_PER_SAMPLE == 0L &&
            data == input.length() - WavWriter.WAV_HEADER_SIZE)
        require(b.getInt(4).toLong() == data + 36)
        return data
    }

    private fun encode(input: RandomAccessFile, dataBytes: Long, output: File, checkActive: () -> Unit) {
        val codec = MediaCodec.createEncoderByType(MIME)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var codecStarted = false
        try {
            val format = MediaFormat.createAudioFormat(MIME, RATE, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            codecStarted = true
            val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
            muxer = writer
            val info = MediaCodec.BufferInfo()
            val chunk = ByteArray(FRAME_BYTES)
            var fed = 0L
            var inputEos = false
            var outputEos = false
            var track = -1
            var packets = 0
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
            while (!outputEos) {
                checkActive()
                check(SystemClock.elapsedRealtime() < deadline) { "Opus encode timeout" }
                if (!inputEos) {
                    val index = codec.dequeueInputBuffer(WAIT_US)
                    if (index >= 0) {
                        val buffer = checkNotNull(codec.getInputBuffer(index))
                        buffer.clear()
                        val pts = fed / PCM_BYTES_PER_SAMPLE * 1_000_000L / RATE
                        if (fed == dataBytes) {
                            codec.queueInputBuffer(index, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEos = true
                        } else {
                            val size = minOf(chunk.size.toLong(), dataBytes - fed, buffer.remaining().toLong())
                                .toInt() / PCM_BYTES_PER_SAMPLE * PCM_BYTES_PER_SAMPLE
                            check(size > 0)
                            input.readFully(chunk, 0, size)
                            buffer.put(chunk, 0, size)
                            codec.queueInputBuffer(index, 0, size, pts, 0)
                            fed += size
                        }
                    }
                }
                when (val index = codec.dequeueOutputBuffer(info, WAIT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted)
                        track = writer.addTrack(codec.outputFormat)
                        writer.start()
                        muxerStarted = true
                    }
                    else -> if (index >= 0) {
                        try {
                            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                check(muxerStarted && track >= 0)
                                val buffer = checkNotNull(codec.getOutputBuffer(index))
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                writer.writeSampleData(track, buffer, info)
                                packets++
                            }
                            outputEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        } finally {
                            codec.releaseOutputBuffer(index, false)
                        }
                    }
                }
            }
            check(inputEos && fed == dataBytes && muxerStarted && packets > 0)
            writer.stop()
            muxerStarted = false
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            if (codecStarted) runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    private fun decodeDurationUs(file: File, checkActive: () -> Unit): Long {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var started = false
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MIME
            } ?: error("No Opus track")
            val format = extractor.getTrackFormat(track)
            require(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1)
            extractor.selectTrack(track)
            val codec = MediaCodec.createDecoderByType(MIME)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()
            started = true

            val info = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false
            var sampleRate = 0
            var channels = 0
            var bytesPerSample = 2
            var samples = 0L
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
            while (!outputEos) {
                checkActive()
                check(SystemClock.elapsedRealtime() < deadline) { "Opus verification timeout" }
                if (!inputEos) {
                    val index = codec.dequeueInputBuffer(WAIT_US)
                    if (index >= 0) {
                        val buffer = checkNotNull(codec.getInputBuffer(index))
                        buffer.clear()
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEos = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                            extractor.advance()
                        }
                    }
                }
                when (val index = codec.dequeueOutputBuffer(info, WAIT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = codec.outputFormat
                        val newRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val newChannels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        require(newRate > 0 && newChannels == 1)
                        require(samples == 0L || (sampleRate == newRate && channels == newChannels))
                        sampleRate = newRate
                        channels = newChannels
                        bytesPerSample = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            when (out.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                                AudioFormat.ENCODING_PCM_16BIT -> 2
                                AudioFormat.ENCODING_PCM_FLOAT -> 4
                                else -> error("Unsupported decoded PCM")
                            }
                        } else 2
                    }
                    else -> if (index >= 0) {
                        try {
                            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                require(sampleRate > 0 && channels == 1)
                                require(info.size % (channels * bytesPerSample) == 0)
                                checkNotNull(codec.getOutputBuffer(index))
                                samples += info.size / (channels * bytesPerSample)
                            }
                            outputEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        } finally {
                            codec.releaseOutputBuffer(index, false)
                        }
                    }
                }
            }
            require(inputEos && sampleRate > 0 && samples > 0)
            return samples * 1_000_000L / sampleRate
        } finally {
            if (started) runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            extractor.release()
        }
    }
}
