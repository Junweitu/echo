package tech.echo.app.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SegmentDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(segment: SegmentEntity)

    @Query("SELECT * FROM segment WHERE date = :date ORDER BY startTime ASC")
    fun observeByDate(date: String): Flow<List<SegmentEntity>>

    @Query("SELECT COUNT(*) FROM segment WHERE date = :date")
    fun observeCountByDate(date: String): Flow<Int>

    @Query("SELECT COALESCE(SUM(durationMs), 0) FROM segment WHERE date = :date")
    fun observeTotalDurationByDate(date: String): Flow<Long>

    @Query(
        "SELECT date AS date, COUNT(*) AS segmentCount, MAX(startTime) AS lastStartTime " +
            "FROM segment GROUP BY date ORDER BY date DESC"
    )
    fun observeDailyCounts(): Flow<List<DayCount>>

    @Query("DELETE FROM segment WHERE date < :beforeDate")
    suspend fun deleteOlderThan(beforeDate: String)

    @Query("SELECT * FROM segment WHERE status = 'RECORDED' ORDER BY startTime ASC")
    suspend fun findUploadCandidates(): List<SegmentEntity>

    @Query("UPDATE segment SET status = 'RECORDED' WHERE status IN ('UPLOADING', 'TRANSCRIBING')")
    suspend fun resetInFlightToRecorded(): Int

    @Query("UPDATE segment SET status = 'RECORDED' WHERE status = 'FAILED'")
    suspend fun resetFailedToRecorded(): Int

    @Query("UPDATE segment SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query(
        "UPDATE segment SET asrEngine = :asrEngine, asrElapsedMs = :asrElapsedMs, " +
            "asrFallbackReason = :asrFallbackReason, status = 'FAILED' WHERE id = :id"
    )
    suspend fun markFailed(
        id: String,
        asrEngine: String?,
        asrElapsedMs: Long?,
        asrFallbackReason: String?,
    )

    @Query(
        "UPDATE segment SET asrEngine = :asrEngine, asrElapsedMs = :asrElapsedMs, " +
            "asrFallbackReason = :asrFallbackReason, status = 'NO_SPEECH' WHERE id = :id"
    )
    suspend fun markNoSpeech(
        id: String,
        asrEngine: String?,
        asrElapsedMs: Long?,
        asrFallbackReason: String?,
    )

    @Query(
        "UPDATE segment SET transcriptText = :text, speakerLabel = :speakerLabel, " +
            "asrEngine = :asrEngine, asrElapsedMs = :asrElapsedMs, asrFallbackReason = :asrFallbackReason, " +
            "status = 'DONE' WHERE id = :id"
    )
    suspend fun markTranscribed(
        id: String,
        text: String,
        speakerLabel: String?,
        asrEngine: String?,
        asrElapsedMs: Long?,
        asrFallbackReason: String?,
    )

    // 僅切換已成功轉寫且仍指向同一原檔的紀錄，避免覆寫較新的資料。
    @Query("UPDATE segment SET audioPath = :archivePath WHERE id = :id AND status = 'DONE' AND audioPath = :originalPath")
    suspend fun replaceDoneAudioPath(id: String, originalPath: String, archivePath: String): Int

    @Query("UPDATE segment SET correctedTranscriptText = :text WHERE id = :id AND date = :date AND status = 'DONE'")
    suspend fun updateCorrection(id: String, date: String, text: String?): Int

    @Query("UPDATE segment SET speakerPersonId = :personName WHERE id = :id")
    suspend fun claimSpeakerForSegment(id: String, personName: String)

    @Query(
        "UPDATE segment SET speakerPersonId = :personName " +
            "WHERE date = :date AND speakerLabel = :speakerLabel"
    )
    suspend fun claimSpeakerByDateAndLabel(date: String, speakerLabel: String, personName: String)

    @Query("SELECT * FROM segment WHERE date = :date AND status = 'DONE' ORDER BY startTime ASC")
    suspend fun getDoneByDate(date: String): List<SegmentEntity>

    @Query("SELECT * FROM segment WHERE date = :date ORDER BY startTime ASC")
    suspend fun getByDate(date: String): List<SegmentEntity>
}

data class DayCount(
    val date: String,
    val segmentCount: Int,
    val lastStartTime: Long,
)
