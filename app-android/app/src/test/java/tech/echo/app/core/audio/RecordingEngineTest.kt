package tech.echo.app.core.audio

import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.echo.app.core.data.db.SegmentEntity
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 录音引擎端到端单测（codex-core-audio.md §3 验收点 1/2）：
 * - 说话才落盘、静音不落盘（VAD 链路生效）。
 * - 片段开头不丢字（环形预录缓冲把触发点之前的历史帧补进段开头）。
 *
 * 用「假 VAD」按帧序给定概率，脱离真机用合成 PCM 验证整条链路。
 */
class RecordingEngineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 假 VAD：按预设概率序列逐帧返回，不依赖 ONNX。 */
    private class FakeVad(private val probs: List<Float>) : VadDetector {
        private var i = 0
        override fun probability(frame: ShortArray): Float =
            probs.getOrElse(i++) { 0f }
        override fun reset() { i = 0 }
        override fun close() {}
    }

    /** 用帧内首个采样值作为该帧的「编号」，便于断言补进段开头的是哪些历史帧。 */
    private fun tagged(tag: Int): ShortArray =
        ShortArray(AudioConfig.FRAME_SAMPLES) { tag.toShort() }

    // A constant tag is a test marker, not realistic speech. Vary amplitude across
    // syllables while retaining the marker in the first sample for loss assertions.
    private fun modulated(tag: Int, amplitude: Int, index: Int): ShortArray {
        val scale = if (index % 7 < 3) 1 else 2
        return ShortArray(AudioConfig.FRAME_SAMPLES) { sample ->
            if (sample == 0) tag.toShort()
            else (amplitude * scale * if (sample % 20 < 10) 1 else -1).toShort()
        }
    }

    /** 读出 WAV 的 PCM 部分，按帧还原每帧的 tag（取首采样）。 */
    private fun readFrameTags(file: File): List<Int> {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(WavWriter.WAV_HEADER_SIZE.toLong())
            val pcmLen = raf.length() - WavWriter.WAV_HEADER_SIZE
            val bytes = ByteArray(pcmLen.toInt())
            raf.readFully(bytes)
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val frameBytes = AudioConfig.FRAME_SAMPLES * 2
            val tags = mutableListOf<Int>()
            var off = 0
            while (off + frameBytes <= bytes.size) {
                tags.add(bb.getShort(off).toInt()) // 每帧首采样即 tag
                off += frameBytes
            }
            return tags
        }
    }
    // __CONTINUE_HERE__

    private fun newEngine(
        audioDir: File,
        vad: VadDetector,
        recorded: MutableList<SegmentEntity>,
    ) = RecordingEngine(
        audioDir = audioDir,
        vad = vad,
        onSegmentRecorded = { recorded.add(it) },
    )

    @Test
    fun `全程静音不落盘也不入库`() = runTest {
        val dir = tmp.newFolder("audio")
        val recorded = mutableListOf<SegmentEntity>()
        // 60 帧全静音（概率 0）
        val frames = List(60) { tagged(0) }
        val vad = FakeVad(List(60) { 0f })

        newEngine(dir, vad, recorded).run(frames.asFlow()) { 1_000L }

        assertEquals("静音不应入库", 0, recorded.size)
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        assertTrue("静音不应落盘任何音频", files.isEmpty())
    }

    @Test
    fun `前置静音突然说话 落盘且补回触发点之前的预录帧`() = runTest {
        val dir = tmp.newFolder("audio")
        val recorded = mutableListOf<SegmentEntity>()

        // 帧编排（tag 标记来源）：
        //   静音前缀 tag=7（远多于预录容量，确保环形缓冲被填满）
        //   说话    tag=1（前 3 帧用于确认起始，其中第 3 帧为触发帧）
        //   收尾静音 tag=9（凑满 SILENCE_END_FRAMES 帧判定段结束）
        val prefixCount = AudioConfig.PREROLL_FRAMES + 20
        val voicedTotal = 43               // 有效内容 43 帧 → 43*32=1376ms > MIN_SEGMENT_MS(1000)
        val trailing = AudioConfig.SILENCE_END_FRAMES

        val frames = buildList {
            repeat(prefixCount) { add(tagged(7)) }
            repeat(voicedTotal) { add(tagged(1)) }
            repeat(trailing) { add(tagged(9)) }
        }
        val probs = buildList {
            repeat(prefixCount) { add(0f) }
            repeat(voicedTotal) { add(0.9f) }
            repeat(trailing) { add(0f) }
        }

        newEngine(dir, FakeVad(probs), recorded).run(frames.asFlow()) { 1_700_000_000_000L }

        // 1) 说话才落盘：恰好一段
        assertEquals("应落盘一段", 1, recorded.size)
        val seg = recorded.first()

        // 2) 播放長度以實際音訊檔案為準，包含預錄及尾端。
        assertEquals((File(seg.audioPath).length() - WavWriter.WAV_HEADER_SIZE) * 1000L / (AudioConfig.SAMPLE_RATE * 2L), seg.durationMs)

        // 3) 文件确实存在于 audio/{yyyyMMdd}/ 下
        val file = File(seg.audioPath)
        assertTrue("音频文件应存在", file.exists())

        // 4) 防丢开头：文件开头必须是触发点之前的预录静音帧（tag=7），
        //    且预录帧数 = 环形缓冲容量 - 2（触发前 2 个未确认有声帧也在缓冲里）
        val tags = readFrameTags(file)
        assertEquals("段首帧应是预录历史帧", 7, tags.first())
        val tag7InPreroll = AudioConfig.PREROLL_FRAMES - (AudioConfig.SPEECH_START_FRAMES - 1)
        assertEquals("应补回满缓冲的预录静音帧", tag7InPreroll, tags.count { it == 7 })

        // 5) 总帧数 = 预录静音帧(tag7) + 全部有声内容 + 收尾静音帧。
        //    注意：触发前 2 个未确认有声帧已在环形缓冲里随 snapshot 补进段首，
        //    它们既属预录又属 voicedTotal，故总数用 tag7InPreroll(=46-2) 计，避免重复。
        val expectedTotal = tag7InPreroll + voicedTotal + trailing
        assertEquals("落盘总帧数应等于预录静音+内容+收尾", expectedTotal, tags.size)
    }

    @Test
    fun `两段说话之间静音 分别落盘两段`() = runTest {
        val dir = tmp.newFolder("audio")
        val recorded = mutableListOf<SegmentEntity>()
        val voiced = 43
        val gapAndEnd = AudioConfig.SILENCE_END_FRAMES

        val frames = buildList {
            repeat(10) { add(tagged(7)) }            // 前导静音
            repeat(voiced) { add(tagged(1)) }        // 第一段
            repeat(gapAndEnd) { add(tagged(9)) }     // 段间静音（结束第一段）
            repeat(voiced) { add(tagged(2)) }        // 第二段
            repeat(gapAndEnd) { add(tagged(9)) }     // 结束第二段
        }
        val probs = buildList {
            repeat(10) { add(0f) }
            repeat(voiced) { add(0.9f) }
            repeat(gapAndEnd) { add(0f) }
            repeat(voiced) { add(0.9f) }
            repeat(gapAndEnd) { add(0f) }
        }

        newEngine(dir, FakeVad(probs), recorded).run(frames.asFlow()) { 1_700_000_000_000L }

        assertEquals("应落盘两段", 2, recorded.size)
        recorded.forEach {
            assertEquals((File(it.audioPath).length() - WavWriter.WAV_HEADER_SIZE) * 1000L / (AudioConfig.SAMPLE_RATE * 2L), it.durationMs)
            assertTrue(File(it.audioPath).exists())
        }
    }

    @Test
    fun protectsQuietContinuationAfterNaturalPause() = runTest {
        val dir = tmp.newFolder("protected")
        val recorded = mutableListOf<SegmentEntity>()
        val first = 130
        val pause = 30
        val continuation = 120
        val trailing = AudioConfig.SILENCE_END_FRAMES
        val frames = List(first) { tagged(1) } +
            List(pause) { tagged(2) } +
            List(continuation) { tagged(3) } +
            List(trailing) { tagged(0) }
        val probs = List(first) { 0.9f } + List(pause) { 0f } +
            List(continuation) { 0.4f } + List(trailing) { 0f }

        newEngine(dir, FakeVad(probs), recorded).run(frames.asFlow()) { 1_700_000_000_000L }

        assertEquals(1, recorded.size)
        val tags = readFrameTags(File(recorded.single().audioPath))
        assertEquals(first, tags.count { it == 1 })
        assertEquals(pause, tags.count { it == 2 })
        assertEquals(continuation, tags.count { it == 3 })
        assertEquals(trailing, tags.count { it == 0 })
    }

    @Test
    fun detectsQuietSpeechAfterQuietRoomCalibration() = runTest {
        val dir = tmp.newFolder("quiet")
        val recorded = mutableListOf<SegmentEntity>()
        val quiet = List(60) { tagged(25) }
        val voice = List(100) { modulated(150, 150, it) }
        val tail = List(AudioConfig.SILENCE_END_FRAMES + 20) { tagged(25) }
        newEngine(dir, AdaptiveEnergyVadDetector(), recorded)
            .run((quiet + voice + tail).asFlow()) { 1_700_000_000_000L }
        assertEquals(1, recorded.size)
        assertEquals(100, readFrameTags(File(recorded.single().audioPath)).count { it == 150 })
    }

    @Test
    fun forcedSplitSharesConversationIdButSeparateSpeechDoesNot() = runTest {
        val recorded = mutableListOf<SegmentEntity>()
        val voice = AudioConfig.MAX_SEGMENT_MS / AudioConfig.FRAME_MS + 20
        val tail = AudioConfig.SILENCE_END_FRAMES
        val probs = List(voice) { 0.9f } + List(tail) { 0f } +
            List(20) { 0.9f } + List(tail) { 0f }
        newEngine(tmp.newFolder("conversation"), FakeVad(probs), recorded)
            .run(probs.map { tagged(1) }.asFlow()) { 1_700_000_000_000L }
        assertEquals(3, recorded.size)
        assertTrue(recorded[0].conversationId != null)
        assertEquals(recorded[0].conversationId, recorded[1].conversationId)
        assertTrue(recorded[1].conversationId != recorded[2].conversationId)
    }

    @Test
    fun sustainedSpeechWithQuieterSyllablesIsNotLearnedAsNoise() = runTest {
        val recorded = mutableListOf<SegmentEntity>()
        val quiet = List(60) { tagged(25) }
        val loud = List(20) { tagged(700) }
        val continued = List(400) { modulated(140, 140, it) }
        val tail = List(AudioConfig.SILENCE_END_FRAMES + 10) { tagged(25) }
        newEngine(tmp.newFolder("sustained"), AdaptiveEnergyVadDetector(), recorded)
            .run((quiet + loud + continued + tail).asFlow()) { 1_700_000_000_000L }
        assertEquals(1, recorded.size)
        val tags = readFrameTags(File(recorded.single().audioPath))
        assertEquals(20, tags.count { it == 700 })
        assertEquals(400, tags.count { it == 140 })
        assertEquals(tags.size.toLong() * AudioConfig.FRAME_MS, recorded.single().durationMs)
    }

    @Test
    fun sixSecondPauseDoesNotCutOngoingConversation() = runTest {
        val recorded = mutableListOf<SegmentEntity>()
        val probs = List(50) { 0.9f } + List(60) { 0f } +
            List(100) { 0.4f } + List(AudioConfig.SILENCE_END_FRAMES) { 0f }
        newEngine(tmp.newFolder("pause"), FakeVad(probs), recorded)
            .run(probs.mapIndexed { index, _ -> tagged(index + 1) }.asFlow()) { 1_700_000_000_000L }
        assertEquals(1, recorded.size)
        assertEquals((1..probs.size).toList(), readFrameTags(File(recorded.single().audioPath)))
    }

    @Test
    fun steadyNoiseAfterSpeechEndsRecordingAndSpeechCanResume() = runTest {
        val recorded = mutableListOf<SegmentEntity>()
        val quiet = List(60) { tagged(25) }
        val speech = List(120) { modulated(701, 700, it) }
        val fan = List(1800) { tagged(300 + it % 12) }
        val nextSpeech = List(100) { modulated(702, 900, it) }
        val tail = List(180) { tagged(305) }
        newEngine(tmp.newFolder("fan_after_speech"), AdaptiveEnergyVadDetector(), recorded)
            .run((quiet + speech + fan + nextSpeech + tail).asFlow()) { 1_700_000_000_000L }
        assertEquals(2, recorded.size)
        assertTrue(recorded[0].conversationId != recorded[1].conversationId)
        val first = readFrameTags(File(recorded[0].audioPath))
        val second = readFrameTags(File(recorded[1].audioPath))
        assertEquals(120, first.count { it == 701 })
        assertEquals(100, second.count { it == 702 })
        assertTrue(recorded[0].durationMs < 35_000L)
        assertTrue(recorded[1].durationMs < 35_000L)
    }

    @Test
    fun steadyFanAtStartupDoesNotGenerateMinuteAfterMinuteOfAudio() = runTest {
        val recorded = mutableListOf<SegmentEntity>()
        val fan = List(1800) { tagged(450 + it % 14) }
        newEngine(tmp.newFolder("fan_start"), AdaptiveEnergyVadDetector(), recorded)
            .run(fan.asFlow()) { 1_700_000_000_000L }
        assertTrue(recorded.size <= 1)
        assertTrue(recorded.all { it.durationMs < 20_000L })
    }

    @Test
    fun speechOverEstablishedFanWithSevenSecondPauseRemainsOneRecording() = runTest {
        val recorded = mutableListOf<SegmentEntity>()
        val fan = List(80) { tagged(100 + it % 5) }
        val first = List(110) { modulated(801, 330, it) }
        val pause = List(70) { tagged(102) }
        val second = List(120) { modulated(802, 260, it) }
        val tail = List(180) { tagged(103) }
        newEngine(tmp.newFolder("fan_pause"), AdaptiveEnergyVadDetector(), recorded)
            .run((fan + first + pause + second + tail).asFlow()) { 1_700_000_000_000L }
        // A brief startup false positive is allowed, but both speech portions must
        // remain in a single recording and every tagged speech frame is retained.
        val speechFiles = recorded.map { readFrameTags(File(it.audioPath)) }.filter { it.contains(801) || it.contains(802) }
        assertEquals(1, speechFiles.size)
        assertEquals(110, speechFiles.single().count { it == 801 })
        assertEquals(120, speechFiles.single().count { it == 802 })
    }
}
