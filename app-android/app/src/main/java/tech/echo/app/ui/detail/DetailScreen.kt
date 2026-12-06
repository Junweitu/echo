package tech.echo.app.ui.detail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.echo.app.ui.theme.EchoSpacing
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
fun DetailScreen(
    date: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("整理", "原始記錄")
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var exportDialog by remember { mutableStateOf(false) }
    var includeAudio by remember { mutableStateOf(false) }
    var includeTranscript by remember { mutableStateOf(true) }
    var exporting by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            exporting = true
            scope.launch {
                try {
                    val result = viewModel.exportDiagnostics(context, uri, includeTranscript, includeAudio)
                    exportResult = "已匯出 ${result.segmentCount} 段紀錄、${result.eventCount} 筆診斷事件。" +
                        if (result.missingAudioCount > 0) "另有 ${result.missingAudioCount} 段音訊無法讀取，詳見報告。" else ""
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    exportResult = "匯出失敗，請重新選擇儲存位置。未完成的 ZIP 請勿使用。"
                } finally {
                    exporting = false
                }
            }
        }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            DetailHeader(title = state.summary.displayDate, onBack = onBack)
            MinimalTabs(tabs = tabs, selected = tab, onSelected = { tab = it })
            if (tab == 1) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !exporting, onClick = {
                        includeAudio = false
                        includeTranscript = true
                        exportDialog = true
                    }) { Text(if (exporting) "正在匯出…" else "匯出診斷報告") }
                }
            }
            when (tab) {
                0 -> SummaryTab(
                    summary = state.summary,
                    isRegenerating = state.isRegeneratingSummary,
                    onRegenerateSummary = viewModel::regenerateSummary,
                    modifier = Modifier.weight(1f),
                )
                else -> TranscriptTab(
                    segments = state.segments,
                    onClaimSpeaker = viewModel::claimSpeaker,
                    onSaveCorrection = viewModel::saveCorrection,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    if (exportDialog) {
        AlertDialog(
            onDismissRequest = { exportDialog = false },
            title = { Text("匯出當日診斷報告") },
            text = {
                Column {
                    Text("ZIP 包含版本、裝置資訊、錄音片段、辨識結果狀態及目前程序保留的 VAD 診斷。")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeTranscript, onCheckedChange = { includeTranscript = it })
                        Text("附加逐字稿（可能含私人談話）")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeAudio, onCheckedChange = { includeAudio = it })
                        Text("附加現存錄音檔（選擇性）")
                    }
                    Text("檔案僅儲存於你選擇的位置，不會自動上傳。分享前請確認內容。")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exportDialog = false
                    launcher.launch("Echo-diagnostics-$date.zip")
                }) { Text("匯出 ZIP") }
            },
            dismissButton = { TextButton(onClick = { exportDialog = false }) { Text("取消") } },
        )
    }
    exportResult?.let { message ->
        AlertDialog(onDismissRequest = { exportResult = null }, title = { Text("診斷報告") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { exportResult = null }) { Text("確定") } })
    }
}

@Composable
private fun DetailHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 24.dp, end = 16.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                modifier = Modifier.size(32.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge.copy(
                fontWeight = FontWeight.Normal,
                fontSize = 22.sp,
                lineHeight = 30.sp,
            ),
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MinimalTabs(tabs: List<String>, selected: Int, onSelected: (Int) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.pageHorizontal)) {
        tabs.forEachIndexed { index, title ->
            Column(
                modifier = Modifier.weight(1f).clickable { onSelected(index) }.padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = if (index == selected) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    ),
                    color = if (index == selected) MaterialTheme.colorScheme.onBackground
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Box(modifier = Modifier.size(width = 48.dp, height = 4.dp), contentAlignment = Alignment.Center) {
                    if (index == selected) {
                        HorizontalDivider(
                            modifier = Modifier.fillMaxWidth(),
                            thickness = 4.dp,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
}
