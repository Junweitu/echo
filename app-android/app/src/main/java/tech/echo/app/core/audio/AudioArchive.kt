package tech.echo.app.core.audio

import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tech.echo.app.core.data.repository.SegmentRepository
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Archive only successful transcripts. Existing WAV files and failed/no-speech ASR are unchanged. */
@Singleton
class AudioArchive @Inject constructor(
    private val repository: SegmentRepository,
) {
    private val mutex = Mutex()

    suspend fun compressDone(id: String, original: File): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < 29 ||
                !original.extension.equals("wav", ignoreCase = true) ||
                !original.isFile
            ) return@withContext

            val context = currentCoroutineContext()
            // Unique candidate in the same private directory; never overwrite an existing archive.
            val candidate = File.createTempFile(original.nameWithoutExtension + "-", ".ogg", original.parentFile)
            try {
                OpusArchiveEncoder.encodeAndVerify(original, candidate) { context.ensureActive() }
                require(candidate.length() in 1L until original.length()) { "Archive not smaller than WAV" }
                context.ensureActive()
            } catch (error: Throwable) {
                candidate.delete()
                throw error
            }

            // Cancellation/uncertain database failure must never remove a potentially referenced archive.
            // After verified encoding, commit the path and only then remove the original.
            val committed = withContext(NonCancellable) {
                SafeAudioReplacement.commit(original, candidate) {
                    repository.replaceDoneAudioPath(id, original.absolutePath, candidate.absolutePath)
                }
            }
            if (committed) {
                Log.i(TAG, "archive committed id=$id bytes=${candidate.length()} wavRemaining=${original.exists()}")
            }
        }
    }

    companion object {
        private const val TAG = "EchoAudioArchive"
    }
}
