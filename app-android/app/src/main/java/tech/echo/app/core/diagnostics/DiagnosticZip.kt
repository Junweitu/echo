package tech.echo.app.core.diagnostics

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Read-only archive: never delete or modify source recordings. */
internal object DiagnosticZip {
    fun write(output: OutputStream, block: (ZipOutputStream) -> Unit) {
        ZipOutputStream(output.buffered()).use { zip -> block(zip) }
    }

    fun text(zip: ZipOutputStream, name: String, contents: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(contents.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    /** A missing file can occur while WAV is being archived. Record it in the manifest. */
    fun audio(zip: ZipOutputStream, name: String, file: File): Boolean {
        val input = try { file.inputStream() } catch (_: java.io.FileNotFoundException) { return false }
        input.use {
            zip.putNextEntry(ZipEntry(name))
            it.copyTo(zip)
            zip.closeEntry()
        }
        return true
    }
}
