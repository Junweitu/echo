package tech.echo.app.core.audio

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Speaker-independent, local Silero v6.3 16kHz ONNX classifier.
 * Official recurrent model interface: input[1,576], state[2,1,128], scalar sr.
 * Preserve the 64-sample context and recurrent state over the entire listening session.
 * No speaker enrollment, no audio upload. Fall back explicitly if native inference fails.
 */
class SileroOnnxVadDetector(
    private val context: Context,
    private val onFallback: (Throwable) -> Unit = {},
) : VadDetector {
    private val blocks = SileroPcmBlocks()
    private val input = FloatArray(576)
    private val state = FloatArray(256)
    private val contextTail = FloatArray(64)
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var fallback: WebRtcVadDetector? = null
    private var recording = false
    private var lastScore = 0f
    private var calls = 0L
    private var inferenceNs = 0L
    private var maximumNs = 0L

    override fun reset() {
        close()
        blocks.reset()
        input.fill(0f)
        state.fill(0f)
        contextTail.fill(0f)
        recording = false
        lastScore = 0f
        calls = 0
        inferenceNs = 0
        maximumNs = 0
        try {
            val runtime = OrtEnvironment.getEnvironment()
            env = runtime
            val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(1)
                options.setInterOpNumThreads(1)
                options.addConfigEntry("session.intra_op.allow_spinning", "0")
                options.addConfigEntry("session.inter_op.allow_spinning", "0")
                session = runtime.createSession(bytes, options)
            }
            val model = checkNotNull(session)
            require(model.inputNames == setOf("input", "state", "sr"))
            require(model.outputNames == setOf("output", "stateN"))
        } catch (error: Exception) {
            activateFallback(error)
        } catch (error: LinkageError) {
            activateFallback(error)
        }
    }

    override fun setRecordingActive(active: Boolean) {
        recording = active
        fallback?.setRecordingActive(active)
    }

    override fun probability(frame: ShortArray): Float {
        fallback?.let {
            lastScore = it.probability(frame)
            return lastScore
        }
        lastScore = try {
            // Max within this capture block protects brief syllables; the existing
            // recording state machine supplies the start and end debounce.
            blocks.feed(frame, ::infer)
        } catch (error: Exception) {
            activateFallback(error)
            checkNotNull(fallback).probability(frame)
        } catch (error: LinkageError) {
            activateFallback(error)
            checkNotNull(fallback).probability(frame)
        }
        return lastScore
    }

    private fun infer(pcm: ShortArray): Float {
        val runtime = checkNotNull(env)
        val model = checkNotNull(session)
        val started = System.nanoTime()
        contextTail.copyInto(input)
        for (i in pcm.indices) input[64 + i] = pcm[i] / 32768f
        OnnxTensor.createTensor(runtime, FloatBuffer.wrap(input), longArrayOf(1, 576)).use { audio ->
            OnnxTensor.createTensor(runtime, FloatBuffer.wrap(state), longArrayOf(2, 1, 128)).use { memory ->
                OnnxTensor.createTensor(runtime, LongBuffer.wrap(longArrayOf(16000)), longArrayOf()).use { sr ->
                    model.run(mapOf("input" to audio, "state" to memory, "sr" to sr)).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        val output = result.get("output").get().value as Array<FloatArray>
                        @Suppress("UNCHECKED_CAST")
                        val next = result.get("stateN").get().value as Array<Array<FloatArray>>
                        val score = output[0][0]
                        require(score.isFinite() && score in 0f..1f)
                        next[0][0].copyInto(state, 0)
                        next[1][0].copyInto(state, 128)
                        input.copyInto(contextTail, 0, input.size - 64, input.size)
                        val elapsed = System.nanoTime() - started
                        calls++
                        inferenceNs += elapsed
                        maximumNs = maxOf(maximumNs, elapsed)
                        return score
                    }
                }
            }
        }
    }

    private fun activateFallback(error: Throwable) {
        closeSession()
        onFallback(error)
        fallback = WebRtcVadDetector(onFallback).also {
            it.reset()
            it.setRecordingActive(recording)
        }
    }

    override fun diagnosticSnapshot(): String {
        val avgMs = if (calls == 0L) 0.0 else inferenceNs / 1e6 / calls
        return "vad=${if (fallback == null) "silero_v6.3" else "silero_fallback"} " +
            "speechProbability=$lastScore recording=$recording inferCalls=$calls " +
            "inferTotalMs=${inferenceNs / 1e6} inferAvgMs=$avgMs inferMaxMs=${maximumNs / 1e6} " +
            "modelAudioMs=${calls * 32} threads=1 " +
            (fallback?.diagnosticSnapshot() ?: "")
    }

    private fun closeSession() {
        runCatching { session?.close() }
        session = null
        // OrtEnvironment is a process-wide singleton; do not close it here.
        env = null
    }

    override fun close() {
        closeSession()
        fallback?.close()
        fallback = null
    }

    companion object {
        private const val MODEL_ASSET = "silero_vad_v63.onnx"
    }
}
