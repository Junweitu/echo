package tech.echo.app.core.audio

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class SafeAudioReplacementTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun deletesWavOnlyAfterSuccessfulDatabaseUpdate() = runTest {
        val wav = tmp.newFile("a.wav").apply { writeBytes(ByteArray(4096)) }
        val ogg = tmp.newFile("a.ogg").apply { writeBytes(ByteArray(512)) }
        assertTrue(SafeAudioReplacement.commit(wav, ogg) {
            assertTrue(wav.isFile)
            assertTrue(ogg.isFile)
            1
        })
        assertFalse(wav.exists())
        assertTrue(ogg.isFile)
    }

    @Test
    fun staleRowKeepsOriginalAndRemovesUnreferencedCandidate() = runTest {
        val wav = tmp.newFile("b.wav").apply { writeBytes(ByteArray(4096)) }
        val ogg = tmp.newFile("b.ogg").apply { writeBytes(ByteArray(512)) }
        assertFalse(SafeAudioReplacement.commit(wav, ogg) { 0 })
        assertTrue(wav.isFile)
        assertFalse(ogg.exists())
    }

    @Test
    fun uncertainDatabaseFailureKeepsBothFiles() = runTest {
        val wav = tmp.newFile("c.wav").apply { writeBytes(ByteArray(4096)) }
        val ogg = tmp.newFile("c.ogg").apply { writeBytes(ByteArray(512)) }
        val result = runCatching {
            SafeAudioReplacement.commit(wav, ogg) { throw IOException("uncertain commit") }
        }
        assertTrue(result.isFailure)
        assertTrue(wav.isFile)
        assertTrue(ogg.isFile)
    }

    @Test
    fun invalidOrLargerArchiveCannotChangeDatabaseOrDeleteWav() = runTest {
        val wav = tmp.newFile("d.wav").apply { writeBytes(ByteArray(512)) }
        val ogg = tmp.newFile("d.ogg").apply { writeBytes(ByteArray(1024)) }
        var called = false
        assertTrue(runCatching { SafeAudioReplacement.commit(wav, ogg) { called = true; 1 } }.isFailure)
        assertFalse(called)
        assertTrue(wav.isFile)
    }
}
