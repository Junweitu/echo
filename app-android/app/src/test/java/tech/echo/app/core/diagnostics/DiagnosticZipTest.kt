package tech.echo.app.core.diagnostics

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class DiagnosticZipTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun reportKeepsUtf8AndOptionalAudioWithoutChangingSource() {
        val source = tmp.newFile("recording.wav").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val output = ByteArrayOutputStream()
        DiagnosticZip.write(output) { zip ->
            DiagnosticZip.text(zip, "segments.json", "繁體中文：九萬兩千五百元")
            assertTrue(DiagnosticZip.audio(zip, "audio/segment-0001.wav", source))
            assertFalse(DiagnosticZip.audio(zip, "audio/missing.wav", tmp.root.resolve("missing.wav")))
        }
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        assertEquals("繁體中文：九萬兩千五百元", entries["segments.json"]?.toString(Charsets.UTF_8))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), entries["audio/segment-0001.wav"])
        assertFalse(entries.containsKey("audio/missing.wav"))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), source.readBytes())
    }
}
