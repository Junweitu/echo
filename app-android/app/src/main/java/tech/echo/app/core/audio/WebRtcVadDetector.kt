package tech.echo.app.core.audio

import com.konovalov.vad.webrtc.VadWebRTC
import com.konovalov.vad.webrtc.config.FrameSize
import com.konovalov.vad.webrtc.config.Mode
import com.konovalov.vad.webrtc.config.SampleRate

/** Local GMM speech classifier. Native VAD receives 20ms PCM16 blocks.
 * RecordingEngine still owns the 100ms frame, pre-roll, WAV and split logic.
 * No network or neural model is required.
 */
class WebRtcVadDetector(
    private val onFallback: (Throwable) -> Unit = {},
) : VadDetector {
    private val fallback = AdaptiveEnergyVadDetector()
    private var native: VadWebRTC? = null
    private var votes: WebRtcFrameVotes? = null
    private val evidence = WebRtcSpeechEvidence()
    private var rawScore = 0f
    private var lastScore = 0f
    private var recordingActive = false

    override fun reset() {
        closeNative()
        fallback.reset()
        evidence.reset()
        rawScore = 0f
        lastScore = 0f
        recordingActive = false
        try {
            val detector = VadWebRTC(
                sampleRate = SampleRate.SAMPLE_RATE_16K,
                frameSize = FrameSize.FRAME_SIZE_320,
                mode = Mode.VERY_AGGRESSIVE,
                speechDurationMs = 0,
                silenceDurationMs = 0,
            )
            native = detector
            votes = WebRtcFrameVotes { detector.isSpeech(it) }
        } catch (error: Exception) {
            onFallback(error)
        } catch (error: LinkageError) {
            onFallback(error)
        }
    }

    override fun setRecordingActive(active: Boolean) {
        recordingActive = active
        fallback.setRecordingActive(active)
    }

    override fun probability(frame: ShortArray): Float {
        // Maintain the fallback state even during native classification, so
        // a failure does not force a fresh noise calibration during speech.
        val backupScore = fallback.probability(frame)
        val classifier = votes
        if (classifier == null) {
            rawScore = backupScore
            lastScore = backupScore
            return lastScore
        }
        lastScore = try {
            rawScore = classifier.score(frame)
            evidence.filter(rawScore)
        } catch (error: Exception) {
            closeNative()
            onFallback(error)
            backupScore
        } catch (error: LinkageError) {
            closeNative()
            onFallback(error)
            backupScore
        }
        return lastScore
    }

    override fun diagnosticSnapshot(): String =
        "vad=${if (votes != null) "webrtc" else "energy_fallback"} mode=3 rawSpeechFraction=$rawScore speechFraction=$lastScore oneSecondSpeechFraction=${evidence.fraction} recording=$recordingActive ${fallback.diagnosticSnapshot()}"

    private fun closeNative() {
        votes = null
        val detector = native
        native = null
        if (detector != null) runCatching { detector.close() }
    }

    override fun close() {
        closeNative()
        fallback.close()
    }
}
