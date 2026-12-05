package tech.echo.app.core.upload

import android.util.Log
import kotlinx.coroutines.CancellationException
import tech.echo.app.core.audio.AudioArchive
import tech.echo.app.core.data.db.SegmentStatus
import tech.echo.app.core.data.repository.SegmentRepository
import tech.echo.app.core.text.EngineeringTermNormalizer
import tech.echo.app.core.text.TraditionalChinese
import java.io.File
import java.io.IOException
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UploadProcessor @Inject constructor(
    private val segmentRepository: SegmentRepository,
    private val asrClient: AsrClient,
    private val diagnosticsStore: AsrDiagnosticsStore,
    private val audioArchive: AudioArchive,
) {
    suspend fun processPending(limit: Int = DEFAULT_LIMIT): UploadBatchResult {
        val pending = segmentRepository.findPendingUpload(limit)
        var completed = 0
        var failed = 0

        pending.forEach { segment ->
            val audioFile = File(segment.audioPath)
            var transcribed = false
            runCatching {
                segmentRepository.updateStatus(segment.id, SegmentStatus.TRANSCRIBING.name)
                val timeoutMs = segmentTimeoutMs(segment.durationMs)
                val utterances = withTimeout(timeoutMs) {
                    asrClient.transcribe(audioFile)
                }
                if (utterances.isEmpty()) throw IOException("ASR 回傳空白轉寫")
                val diagnostic = diagnosticsStore.consume(audioFile.absolutePath)
                segmentRepository.markTranscribed(
                    id = segment.id,
                    text = EngineeringTermNormalizer.normalize(
                        TraditionalChinese.convert(TranscriptionFormatter.combineText(utterances))
                    ),
                    speakerLabel = TranscriptionFormatter.primarySpeakerLabel(utterances),
                    asrEngine = diagnostic?.engine,
                    asrElapsedMs = diagnostic?.elapsedMs,
                    asrFallbackReason = diagnostic?.fallbackReason?.let(TraditionalChinese::convert),
                )
                completed += 1
                transcribed = true
            }.onFailure { error ->
                val diagnostic = diagnosticsStore.consume(audioFile.absolutePath)
                val reason = buildString {
                    diagnostic?.fallbackReason?.takeIf { it.isNotBlank() }?.let { append(it) }
                    val direct = "${error.javaClass.simpleName}: ${error.message ?: "未知錯誤"}"
                    if (isNotEmpty()) append("；最終失敗：")
                    append(direct)
                }
                Log.w(TAG, "ASR segment failed id=${segment.id} status=${error.javaClass.simpleName}: ${error.message}", error)
                if (error is NoSpeechDetectedException) {
                    segmentRepository.markNoSpeech(
                        id = segment.id,
                        asrEngine = diagnostic?.engine ?: "Google ML Kit（本機）",
                        asrElapsedMs = diagnostic?.elapsedMs,
                        asrFallbackReason = TraditionalChinese.convert(reason),
                    )
                    completed += 1
                } else {
                    segmentRepository.markFailed(
                        id = segment.id,
                        asrEngine = diagnostic?.engine ?: "ASR 未完成",
                        asrElapsedMs = diagnostic?.elapsedMs,
                        asrFallbackReason = TraditionalChinese.convert(reason),
                    )
                    failed += 1
                }
            }
            // 壓縮不屬於 ASR 成敗：只能在成功入庫後執行；失敗仍保留 DONE 及 WAV。
            if (transcribed) {
                try {
                    audioArchive.compressDone(segment.id, audioFile)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Audio archive skipped id=${segment.id}", error)
                }
            }
        }

        return UploadBatchResult(
            total = pending.size,
            completed = completed,
            failed = failed,
        )
    }

    private fun segmentTimeoutMs(durationMs: Long): Long =
        maxOf(MIN_ASR_TIMEOUT_MS, durationMs * 2L + ASR_TIMEOUT_OVERHEAD_MS)
            .coerceAtMost(MAX_ASR_TIMEOUT_MS)

    companion object {
        private const val TAG = "EchoUploadProcessor"
        const val DEFAULT_LIMIT = 10
        private const val MIN_ASR_TIMEOUT_MS = 60_000L
        private const val ASR_TIMEOUT_OVERHEAD_MS = 30_000L
        private const val MAX_ASR_TIMEOUT_MS = 120_000L
    }
}

data class UploadBatchResult(
    val total: Int,
    val completed: Int,
    val failed: Int,
)
