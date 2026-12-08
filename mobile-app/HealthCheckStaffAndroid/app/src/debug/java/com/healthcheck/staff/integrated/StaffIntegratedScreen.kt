package com.healthcheck.staff.integrated

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.healthcheck.staff.data.api.ApiConfig
import com.healthcheck.staff.ui.ScanTarget
import com.healthcheck.staff.ui.ScannerScreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StaffIntegratedScreen(onBack: () -> Unit) {
    val vm: StaffIntegratedViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val target = state.scanTarget
    if (target != null) {
        ScannerScreen(target = target, message = state.scanMessage, onScanned = vm::onQrScanned,
            onError = vm::onScanMessage, onCancel = vm::cancelScan)
        return
    }
    BackHandler { vm.disconnect(); onBack() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("工作人員工作站") },
            navigationIcon = { TextButton(onClick = { vm.disconnect(); onBack() }) { Text("返回") } },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!state.connected) LoginForm(state, vm) else StationPanel(state, vm)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun LoginForm(state: StaffIntegratedState, vm: StaffIntegratedViewModel) {
    val context = LocalContext.current
    var url by rememberSaveable { mutableStateOf(ApiConfig.getBaseUrl(context)) }
    Text("登入工作人員工作站", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Text("按下「登入」後，選擇您所在的檢查站即可開始作業。")
    Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(), onClick = { vm.connect(url) }) {
        Text(if (state.busy) "登入中…" else "登入")
    }
    OutlinedTextField(url, { url = it }, label = { Text("服務位址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Text("模擬器請用 http://10.0.2.2:8080/。登入狀態只保留在記憶體，離開即清除。", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ColumnScope.StationPanel(state: StaffIntegratedState, vm: StaffIntegratedViewModel) {
    var stationInput by rememberSaveable { mutableStateOf(state.stationId ?: "S001") }
    var patientInput by rememberSaveable { mutableStateOf(state.patientId) }
    LaunchedEffect(state.stationId) { state.stationId?.let { stationInput = it } }
    LaunchedEffect(state.patientId) { patientInput = state.patientId }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(stationInput, { stationInput = it }, label = { Text("站點代碼") }, singleLine = true,
            modifier = Modifier.weight(1f))
        Button(enabled = !state.busy, onClick = { vm.selectStation(stationInput) }, modifier = Modifier.padding(top = 8.dp)) { Text("查看") }
        OutlinedButton(enabled = !state.busy, onClick = { vm.startScan(ScanTarget.STATION) }, modifier = Modifier.padding(top = 8.dp)) { Text("掃描") }
    }
    Text(state.stations.joinToString("、") { "${it.id} ${it.name}" }, style = MaterialTheme.typography.bodySmall,
        maxLines = 3)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(patientInput, { patientInput = it; vm.setPatient(it) }, label = { Text("受檢者代碼") },
            singleLine = true, modifier = Modifier.weight(1f))
        OutlinedButton(enabled = !state.busy, onClick = { vm.startScan(ScanTarget.PATIENT) }, modifier = Modifier.padding(top = 8.dp)) { Text("掃描") }
    }
    Text("今日受檢者共 ${state.patientCount} 位（P001～P${"%03d".format(state.patientCount)}）", style = MaterialTheme.typography.bodySmall)

    val station = state.station
    val g = guidance(station?.status, station?.guidanceAvailable ?: false, station?.errorCode)
    if (station != null) {
        Text(g.message, style = MaterialTheme.typography.bodySmall)
        friendlyProgress(station.progress)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    state.success?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    PlanStoreList(state, vm, station, g)
    OutlinedButton(onClick = vm::disconnect, modifier = Modifier.fillMaxWidth()) { Text("登出工作站") }
}

/** The station queue operated with start／complete (P2／P3) and execution records (P4) per task. */
@Composable
private fun ColumnScope.PlanStoreList(state: StaffIntegratedState, vm: StaffIntegratedViewModel, station: MobileStation?, g: Guidance) {
    val plan = state.planState
    Text(plan?.let { (if (it.active != null) "依目前的健檢排程作業。" else "健檢排程尚未套用。") +
        if (it.replanPending) "有檢查進行中，排程調整會在它們完成後進行。" else "" } ?: "正在讀取目前排程…",
        style = MaterialTheme.typography.bodySmall)
    state.planError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (station?.status == "REPLANNING") Text("正在調整排程，暫停開始／完成；完成後畫面會自動更新。", fontWeight = FontWeight.Bold)
    else if (station != null && !state.commandsOpen) Text("健檢排程尚未套用或排程調整失敗，暫停開始／完成。", style = MaterialTheme.typography.bodySmall)
    if (state.patientId.isBlank()) Text("開始檢查前請先輸入或掃描受檢者代碼；進行中的檢查可直接完成。", style = MaterialTheme.typography.bodySmall)
    state.resend?.let { command ->
        Button(enabled = !state.busy, onClick = vm::resend, modifier = Modifier.fillMaxWidth()) {
            Text("重送（${command.row.patientId} ${if (command.action == "start") "開始" else "完成"}）")
        }
    }
    val rows = if (g.showSchedule && station != null) station.assignments.orEmpty() else emptyList()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f, fill = false)) {
        if (station != null) item {
            Text("站點作業：${station.station?.name}（已完成 ${station.completedHere} 項）", fontWeight = FontWeight.Bold)
            if (rows.isEmpty()) Text(if (g.showSchedule) "此站點目前沒有待檢查的安排" else g.message, style = MaterialTheme.typography.bodySmall)
        }
        items(rows, key = { it.taskId ?: "" }) { row ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { vm.setPatient(row.patientId ?: "") }) {
                        Text("${row.patientId} · ${row.examName} · ${clock(station?.epochAt, row.startSec)}–${clock(station?.epochAt, row.endSec)}" +
                            if (state.running(row)) " · 進行中" else "")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.running(row)) {
                            Button(enabled = !state.busy && state.canComplete(row), onClick = { vm.completeTask(row) }) { Text("完成檢查") }
                        } else {
                            Button(enabled = !state.busy && state.canStart(row), onClick = { vm.startTask(row) }) { Text("開始檢查") }
                        }
                        OutlinedButton(onClick = { row.taskId?.let(vm::toggleRecords) }) { Text("紀錄") }
                    }
                    if (state.records != null && state.records == row.taskId) {
                        state.recordsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        val records = state.executions
                        when {
                            records == null && state.recordsError == null -> Text("讀取執行紀錄中…", style = MaterialTheme.typography.bodySmall)
                            records != null && records.executions.isEmpty() -> Text("尚無執行紀錄", style = MaterialTheme.typography.bodySmall)
                            records != null -> records.executions.forEach { e ->
                                Text("${if (e.status == "COMPLETED") "已完成" else if (e.status == "IN_PROGRESS") "進行中" else e.status}" +
                                    " · 開始 ${clock(station?.epochAt, e.startedSec)}" + (e.completedSec?.let { " · 完成 ${clock(station?.epochAt, it)}" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
