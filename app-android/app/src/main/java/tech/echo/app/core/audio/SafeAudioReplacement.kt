package tech.echo.app.core.audio

import java.io.File

/** The caller must have fully validated the unique archive before invoking this method.
 * If database outcome is uncertain, keep both files. Never delete the source before commit.
 */
internal object SafeAudioReplacement {
    suspend fun commit(
        original: File,
        verifiedArchive: File,
        updatePath: suspend () -> Int,
    ): Boolean {
        require(original.canonicalFile != verifiedArchive.canonicalFile)
        require(original.isFile && verifiedArchive.isFile)
        require(verifiedArchive.length() in 1L until original.length())
        if (updatePath() != 1) {
            // No matching row changed; this candidate is unique to the current attempt.
            verifiedArchive.delete()
            return false
        }
        original.delete()
        return true
    }
}
