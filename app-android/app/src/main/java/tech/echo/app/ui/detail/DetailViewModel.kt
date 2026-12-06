package tech.echo.app.ui.detail

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.echo.app.core.data.repository.DailySummaryRepository
import tech.echo.app.core.data.repository.SegmentRepository
import tech.echo.app.core.model.DailySummary
import tech.echo.app.core.model.TranscriptSegment
import tech.echo.app.core.summary.SummaryGenerator
import tech.echo.app.core.diagnostics.DiagnosticExporter
import tech.echo.app.core.diagnostics.DiagnosticExportResult
import javax.inject.Inject

data class DetailUiState(
    val summary: DailySummary,
    val segments: List<TranscriptSegment>,
    val isRegeneratingSummary: Boolean,
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val dailySummaryRepository: DailySummaryRepository,
    private val segmentRepository: SegmentRepository,
    private val summaryGenerator: SummaryGenerator,
) : ViewModel() {
    private val date: String = checkNotNull(savedStateHandle["date"]) {
        "detail route requires date argument"
    }
    private val localRegenerating = MutableStateFlow(false)

    val state: StateFlow<DetailUiState> = combine(
        dailySummaryRepository.observeByDate(date),
        segmentRepository.observeByDate(date),
        localRegenerating,
    ) { summary, segments, localLoading ->
        val uiSummary = DetailMappers.toDailySummary(summary, date)
        DetailUiState(
            summary = uiSummary,
            segments = DetailMappers.toTranscriptSegments(segments),
            // 只以這一次直接整理工作是否仍在執行來鎖按鈕。
            // 舊版遺留的 GENERATING 資料不可永久鎖住「重新整理」。
            isRegeneratingSummary = localLoading,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DetailUiState(
            summary = DetailMappers.toDailySummary(null, date),
            segments = emptyList(),
            isRegeneratingSummary = false,
        ),
    )

    suspend fun exportDiagnostics(context: Context, uri: Uri, includeTranscript: Boolean, includeAudio: Boolean): DiagnosticExportResult =
        DiagnosticExporter.export(context, uri, date, segmentRepository.getByDate(date), includeTranscript, includeAudio)

    suspend fun saveCorrection(segmentId: String, text: String?): Boolean {
        if (!segmentRepository.updateCorrection(segmentId, date, text)) return false
        dailySummaryRepository.updateStatus(date, tech.echo.app.core.data.db.SummaryStatusDb.PENDING.name)
        return true
    }

    fun claimSpeaker(segmentId: String, speakerKey: String?, personName: String) {
        viewModelScope.launch {
            segmentRepository.claimSpeaker(
                date = date,
                segmentId = segmentId,
                speakerLabel = speakerKey,
                personName = personName,
            )
        }
    }

    /**
     * 手動整理直接執行 SummaryGenerator，不再把 UI 狀態先寫成 GENERATING
     * 再等待 WorkManager。Generator 自己負責 PENDING / GENERATING / DONE / FAILED，
     * 因此即使目前還沒有完成的逐字稿，畫面也會正確回到可重試狀態。
     */
    fun regenerateSummary() {
        if (localRegenerating.value) return
        viewModelScope.launch {
            localRegenerating.value = true
            try {
                summaryGenerator.generate(date)
            } finally {
                localRegenerating.value = false
            }
        }
    }
}
