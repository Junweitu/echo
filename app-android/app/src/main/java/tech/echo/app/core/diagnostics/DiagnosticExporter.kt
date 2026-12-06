package tech.echo.app.core.diagnostics

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import tech.echo.app.core.data.db.SegmentEntity
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class DiagnosticExportResult(val segmentCount: Int, val eventCount: Int, val missingAudioCount: Int)

object DiagnosticExporter {
    suspend fun export(
        context: Context,
        uri: Uri,
        date: String,
        segments: List<SegmentEntity>,
        includeTranscript: Boolean,
        includeAudio: Boolean,
    ): DiagnosticExportResult = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val snapshot = RecordingDiagnostics.snapshot()
        val dayEvents = snapshot.events.filter {
            Instant.ofEpochMilli(it.timeMs).atZone(zone).toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE) == date
        }
        val rows = segments.sortedWith(compareBy<SegmentEntity> { it.startTime }.thenBy { it.id })
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        val meta = JSONObject()
            .put("formatVersion", 1)
            .put("date", date)
            .put("exportedAt", Instant.now().toString())
            .put("timeZone", zone.id)
            .put("appVersion", pkg.versionName)
            .put("versionCode", if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong())
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("androidVersion", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("includesTranscript", includeTranscript)
            .put("includesAudio", includeAudio)
            .put("segmentCount", rows.size)
            .put("totalDurationMs", rows.sumOf { it.durationMs })
            .put("traceProcessStart", Instant.ofEpochMilli(snapshot.processStartMs).toString())
            .put("traceEvictedEvents", snapshot.evicted)
            .put("traceEventCount", dayEvents.size)
            .put("traceScope", "Current app process only; older process logs are unavailable.")
        val manifest = JSONArray()
        var missing = 0
        val output = checkNotNull(context.contentResolver.openOutputStream(uri, "w"))
        DiagnosticZip.write(output) { zip ->
            DiagnosticZip.text(zip, "metadata.json", meta.toString(2))
            val trace = dayEvents.joinToString("\n") { "${Instant.ofEpochMilli(it.timeMs)}\t${it.message}" }
            DiagnosticZip.text(zip, "vad-events.txt", trace)
            rows.forEachIndexed { index, row ->
                val file = File(row.audioPath)
                val ext = file.extension.lowercase(java.util.Locale.ROOT).takeIf { it == "wav" || it == "ogg" } ?: "bin"
                val entry = "audio/segment-${(index + 1).toString().padStart(4, '0')}.$ext"
                val json = JSONObject()
                    .put("index", index + 1)
                    .put("id", row.id)
                    .put("conversationId", row.conversationId ?: JSONObject.NULL)
                    .put("startTime", Instant.ofEpochMilli(row.startTime).toString())
                    .put("durationMs", row.durationMs)
                    .put("status", row.status)
                    .put("asrEngine", row.asrEngine ?: JSONObject.NULL)
                    .put("asrElapsedMs", row.asrElapsedMs ?: JSONObject.NULL)
                    .put("asrFallbackReason", row.asrFallbackReason ?: JSONObject.NULL)
                    .put("audioFormat", ext)
                    .put("audioBytes", if (file.isFile) file.length() else JSONObject.NULL)
                if (includeTranscript) {
                    json.put("transcript", row.transcriptText ?: JSONObject.NULL)
                    json.put("correctedTranscript", row.correctedTranscriptText ?: JSONObject.NULL)
                    json.put("speakerLabel", row.speakerLabel ?: JSONObject.NULL)
                }
                if (includeAudio) {
                    val added = DiagnosticZip.audio(zip, entry, file)
                    if (!added) missing++
                    json.put("archiveAudio", if (added) entry else JSONObject.NULL)
                    json.put("audioExportStatus", if (added) "included" else "unavailable")
                }
                manifest.put(json)
            }
            DiagnosticZip.text(zip, "segments.json", manifest.toString(2))
            DiagnosticZip.text(zip, "README.txt",
                "Echo diagnostic export.\nAudio is optional and may be WAV or Ogg/Opus as currently stored.\n" +
                "VAD events are bounded to the current app process. Historical segment metadata remains available.\n" +
                "Missing audio files: $missing\nThis export does not modify existing recordings.")
        }
        DiagnosticExportResult(rows.size, dayEvents.size, missing)
    }
}
