package com.healthcheck.staff.v2.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.healthcheck.staff.v2.data.DemoScenario
import com.healthcheck.staff.v2.data.ExecutionStatus
import com.healthcheck.staff.v2.data.SessionStatus
import com.healthcheck.staff.v2.data.TaskStatus
import com.healthcheck.staff.v2.data.V2Session
import com.healthcheck.staff.v2.data.VisitStatus

private val DemoAmber = Color(0xFFFFF4D6)
private val DemoAmberText = Color(0xFF5F4316)
private val DoneGreen = Color(0xFF2E7D32)
private val ActiveBlue = Color(0xFF1565C0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StaffV2DemoScreen(onBack: () -> Unit) {
    val vm: StaffV2DemoViewModel = viewModel { StaffV2DemoViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<Pair<StationItem, String>?>(null) }
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("V2 站點 Demo（模擬資料）") },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { DemoBanner() }
            item {
                Text("資料情境（Debug 測試用）", style = MaterialTheme.typography.titleSmall)
                ChipRow {
                    DemoScenario.entries.forEach { sc ->
                        FilterChip(selected = sc == state.scenario, onClick = { vm.setScenario(sc) }, enabled = !state.busy, label = { Text(sc.label) })
                    }
                }
            }
            item {
                Text("選擇場次", style = MaterialTheme.typography.titleSmall)
                ChipRow {
                    state.sessions.forEach { s ->
                        FilterChip(
                            selected = s.sessionId == state.selectedSessionId,
                            onClick = { vm.selectSession(s.sessionId) },
                            enabled = !state.busy,
                            label = { Text("${s.sessionCode}（${s.status}）") },
                        )
                    }
                }
            }
            state.session?.let { s -> item { SessionCard(s) } }
            item {
                Text("選擇健檢站點", style = MaterialTheme.typography.titleSmall)
                ChipRow {
                    state.checkpoints.forEach { c ->
                        FilterChip(
                            selected = c.checkpointId == state.selectedCheckpointId,
                            onClick = { vm.selectCheckpoint(c.checkpointId) },
                            enabled = !state.busy,
                            label = { Text(c.checkpointName) },
                        )
                    }
                }
            }
            state.checkpoint?.let { c ->
                item {
                    val sum = state.summary
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text("${c.checkpointName}（${c.locationName ?: "位置未提供"}）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(top = 6.dp)) {
                                Text("已完成 ${sum.completed}", color = DoneGreen, style = MaterialTheme.typography.titleLarge)
                                Text("待處理 ${sum.pending}", color = ActiveBlue, style = MaterialTheme.typography.titleLarge)
                            }
                            Text("待處理包含待檢查、排隊中與檢查中；本站共 ${sum.total} 個項目。", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (state.executable) {
                item {
                    OutlinedTextField(
                        value = state.abortReason,
                        onValueChange = vm::setAbortReason,
                        label = { Text("中止原因") },
                        singleLine = true,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            state.message?.let { m -> item { Text(m, color = DoneGreen, fontWeight = FontWeight.SemiBold) } }
            state.error?.let { m ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(state.errorTitle ?: "操作失敗", fontWeight = FontWeight.Bold)
                            Text(m)
                            OutlinedButton(onClick = vm::retry, enabled = !state.busy) { Text("重新整理") }
                        }
                    }
                }
            }
            if (state.busy) item { Text("送出中，請稍候…（防止重複送出，按鈕已暫停）", color = ActiveBlue) }
            if (state.loading) item { Text("正在載入 V2 資料…") }
            else if (state.error == null && state.sessions.isEmpty()) item { Text("目前沒有場次資料。") }
            else if (state.checkpoint != null && state.items.isEmpty() && state.error == null) item { Text("此站目前沒有需要處理的項目。") }
            items(state.items, key = { it.task.taskId }) { row ->
                StationItemCard(row, state.executable && !state.busy, vm, onConfirm = { item, kind -> confirm = item to kind })
            }
            item {
                Text(
                    "站點順序限制（首站服務先做、末站服務最後、同一人同時只在一站）與「中止後回到待檢查」都是 Demo 暫定規則，尚未獲後端核定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    confirm?.let { (item, kind) ->
        val complete = kind == "complete"
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (complete) "確認完成檢查" else "確認中止檢查") },
            text = {
                Text(
                    if (complete) "確定「${item.patientName ?: item.visit.patientId}」的「${item.task.examName}」已完成嗎？完成後不能從這裡復原。"
                    else "確定要中止「${item.patientName ?: item.visit.patientId}」的「${item.task.examName}」嗎？中止原因：${state.abortReason.ifBlank { "（未填）" }}"
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirm = null
                    if (complete) vm.complete(item) else vm.abort(item)
                }, enabled = !state.busy) { Text(if (complete) "確認完成" else "確認中止") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun DemoBanner() {
    Card(colors = CardDefaults.cardColors(containerColor = DemoAmber, contentColor = DemoAmberText)) {
        Column(Modifier.padding(14.dp)) {
            Text("Demo／模擬資料", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text("非 Oracle 真實資料，也不會呼叫正式 V2 API；操作只改變 App 記憶體中的資料，重新開啟即重設。", style = MaterialTheme.typography.bodySmall)
            Text("標示「暫定」的規則與欄位尚未獲後端核定，不是最終 API 契約。V1 的 QR 掃描與 WS1／WS2 流程不受影響。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SessionCard(session: V2Session) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("健檢場次：${session.sessionCode}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("狀態：${V2Labels.session(session.status)}")
            Text("規則版本：${session.versionCode}（${session.readiness.rulesetStatus}）")
            when (session.status) {
                SessionStatus.DRAFT -> {
                    Text("此場次為 DRAFT（準備中）：不可登記受檢者，也不可執行檢查；所有站點操作已停用。", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    session.readiness.blockers.forEach { Text("・${V2Labels.blocker(it.code)} — ${V2Labels.feature(it.feature)}", style = MaterialTheme.typography.bodySmall) }
                }
                SessionStatus.OPEN -> Text("模擬開場場次，只供 Demo 展示，不代表 Oracle 中已有可營運或已核可的場次。", color = DemoAmberText)
            }
        }
    }
}

@Composable
private fun StationItemCard(row: StationItem, enabled: Boolean, vm: StaffV2DemoViewModel, onConfirm: (StationItem, String) -> Unit) {
    val statusColor = when (row.task.status) {
        TaskStatus.COMPLETED -> DoneGreen
        TaskStatus.IN_PROGRESS, TaskStatus.QUEUED -> ActiveBlue
        else -> MaterialTheme.colorScheme.onSurface
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${row.patientName ?: "未提供姓名"}（${row.visit.patientId}）", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(V2Labels.task(row.task.status), color = statusColor, fontWeight = FontWeight.SemiBold)
            }
            Text("${row.task.examName}・${if (row.task.required) "必做" else "選做"}・${V2Labels.visit(row.visit.status)}", style = MaterialTheme.typography.bodyMedium)
            Text("登記編號 ${row.visit.visitId}・執行次數 ${row.attempts}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            row.activeExecution?.let { e ->
                Text(
                    if (e.status == ExecutionStatus.IN_PROGRESS) "開始時間 ${V2Labels.time(e.startedAt)}" else "排入時間 ${V2Labels.time(e.queuedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (row.task.completedAt != null) Text("完成時間 ${V2Labels.time(row.task.completedAt)}", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                when {
                    row.visit.status == VisitStatus.PLANNED ->
                        OutlinedButton(onClick = { vm.checkIn(row) }, enabled = enabled) { Text("報到（模擬）") }
                    row.task.status == TaskStatus.PENDING ->
                        Button(onClick = { vm.queue(row) }, enabled = enabled && row.visit.status == VisitStatus.CHECKED_IN) { Text("排入本站") }
                    row.activeExecution?.status == ExecutionStatus.QUEUED ->
                        Button(onClick = { vm.start(row) }, enabled = enabled) { Text("開始檢查") }
                    row.activeExecution?.status == ExecutionStatus.IN_PROGRESS ->
                        Button(onClick = { onConfirm(row, "complete") }, enabled = enabled) { Text("完成檢查") }
                }
                if (row.activeExecution != null) {
                    OutlinedButton(onClick = { onConfirm(row, "abort") }, enabled = enabled) { Text("中止") }
                }
            }
        }
    }
}
