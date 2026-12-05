package tech.echo.app.core.data.repository

import kotlinx.coroutines.flow.Flow
import tech.echo.app.core.data.db.DayCount
import tech.echo.app.core.data.db.SegmentDao
import tech.echo.app.core.data.db.SegmentEntity
import tech.echo.app.core.data.db.SegmentStatus
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SegmentRepository @Inject constructor(
    private val dao: SegmentDao,
) {
    suspend fun insertSegment(segment: SegmentEntity) = dao.insert(segment)

    fun observeByDate(date: String): Flow<List<SegmentEntity>> = dao.observeByDate(date)
    fun observeCount(date: String): Flow<Int> = dao.observeCountByDate(date)
    fun observeTotalDuration(date: String): Flow<Long> = dao.observeTotalDurationByDate(date)
    fun observeDailyCounts(): Flow<List<DayCount>> = dao.observeDailyCounts()
    suspend fun deleteOlderThan(beforeDate: String) = dao.deleteOlderThan(beforeDate)

    suspend fun findPendingUpload(limit: Int): List<SegmentEntity> =
        dao.findUploadCandidates().take(limit)

    suspend fun resetInFlightToRecorded(): Int = dao.resetInFlightToRecorded()

    suspend fun resetFailedToRecorded(): Int = dao.resetFailedToRecorded()

    suspend fun updateStatus(id: String, status: String) = dao.updateStatus(id, status)

    suspend fun markFailed(
        id: String,
        asrEngine: String?,
        asrElapsedMs: Long?,
        asrFallbackReason: String?,
    ) = dao.markFailed(id, asrEngine, asrElapsedMs, asrFallbackReason)

    suspend fun markNoSpeech(
        id: String,
        asrEngine: String?,
        asrElapsedMs: Long?,
        asrFallbackReason: String?,
    ) = dao.markNoSpeech(id, asrEngine, asrElapsedMs, asrFallbackReason)

    suspend fun markTranscribed(
        id: String,
        text: String,
        speakerLabel: String?,
        asrEngine: String?,
        asrElapsedMs: Long?,
        asrFallbackReason: String?,
    ) = dao.markTranscribed(id, text, speakerLabel, asrEngine, asrElapsedMs, asrFallbackReason)

    suspend fun replaceDoneAudioPath(id: String, originalPath: String, archivePath: String): Int =
        dao.replaceDoneAudioPath(id, originalPath, archivePath)

    suspend fun updateCorrection(id: String, date: String, text: String?): Boolean =
        dao.updateCorrection(id, date, text?.trim()?.takeIf { it.isNotBlank() }) == 1

    suspend fun claimSpeaker(
        date: String,
        segmentId: String,
        speakerLabel: String?,
        personName: String,
    ) {
        val name = personName.trim()
        if (name.isBlank()) return

        if (speakerLabel.isNullOrBlank()) {
            dao.claimSpeakerForSegment(segmentId, name)
        } else {
            dao.claimSpeakerByDateAndLabel(date, speakerLabel, name)
        }
    }

    suspend fun getDoneByDate(date: String): List<SegmentEntity> = dao.getDoneByDate(date)
    suspend fun getByDate(date: String): List<SegmentEntity> = dao.getByDate(date)

}
