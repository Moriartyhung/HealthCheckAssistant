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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
            title = { Text("100 人合成排程・站點作業（Debug 限定）") },
            navigationIcon = { TextButton(onClick = { vm.disconnect(); onBack() }) { Text("返回") } },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("本機合成場次 · SYNTHETIC / NOT_PUBLISHED", style = MaterialTheme.typography.labelMedium)
            if (!state.connected) LoginForm(state, vm) else StationPanel(state, vm)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun LoginForm(state: StaffIntegratedState, vm: StaffIntegratedViewModel) {
    val context = LocalContext.current
    var url by rememberSaveable { mutableStateOf(ApiConfig.getBaseUrl(context)) }
    var account by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var writer by rememberSaveable { mutableStateOf("") }
    var writerPassword by remember { mutableStateOf("") }
    OutlinedTextField(url, { url = it }, label = { Text("展示服務位址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(account, { account = it }, label = { Text("本機展示帳號") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        password, { password = it }, label = { Text("本機展示密碼") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
    )
    Text("V2 寫入帳號（選填）：填寫後以 P2／P3 開始與完成檢查，並可用 P5／P6 產生與套用重排候選；未填寫時沿用 WS1／WS2 確認碼流程。",
        style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(writer, { writer = it }, label = { Text("寫入帳號（選填）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        writerPassword, { writerPassword = it }, label = { Text("寫入密碼（選填）") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
    )
    Text("模擬器請用 http://10.0.2.2:8080/。帳密只保留在記憶體，離開即清除。", style = MaterialTheme.typography.bodySmall)
    Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(), onClick = {
        vm.connect(url, account, password, writer, writerPassword)
        password = ""
        writerPassword = ""
    }) { Text(if (state.busy) "連線中…" else "連線至展示服務") }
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
    Text("合成受檢者共 ${state.patientCount} 位（P001～P${"%03d".format(state.patientCount)}）", style = MaterialTheme.typography.bodySmall)

    val station = state.station
    val g = guidance(station?.status, station?.guidanceAvailable ?: false, station?.errorCode)
    if (station != null) {
        Text("排程版本 ${station.planVersion ?: "尚未套用"} · ${g.message}", style = MaterialTheme.typography.bodySmall)
        progressLines(station.progress).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    state.planStoreNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    // V2.1 M1: with the write account, start／complete go through P2／P3 instead of the WS1／WS2 codes.
    if (state.planStore) {
        state.success?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        PlanStoreList(state, vm, station, g)
        OutlinedButton(onClick = vm::disconnect, modifier = Modifier.fillMaxWidth()) { Text("斷開展示連線") }
        return
    }
    Button(enabled = !state.busy && station != null && g.showSchedule, modifier = Modifier.fillMaxWidth(),
        onClick = vm::check) { Text(if (state.busy) "處理中…" else "判斷是否可進行檢查（WS1）") }

    val confirmation = state.usableConfirmation
    if (confirmation != null) {
        val reply = confirmation.reply
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
            containerColor = if (reply.allowed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (reply.allowed) "允許檢查：${reply.examName}" else "暫不可檢查", fontWeight = FontWeight.Bold)
                Text(reply.message ?: "")
                val code = reply.code1
                if (reply.allowed && code != null) {
                    Text("確認碼 $code", style = MaterialTheme.typography.bodySmall)
                    Button(enabled = !state.busy, onClick = vm::complete) { Text("確定完成此站點（WS2）") }
                }
                if (!reply.remainingExams.isNullOrEmpty()) {
                    Text("其他待完成：" + reply.remainingExams.joinToString("、") { it.examName ?: "" },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    state.success?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

    if (station != null) {
        Text("站點安排：${station.station?.name}（已完成 ${station.completedHere} 項）", fontWeight = FontWeight.Bold)
        val rows = if (g.showSchedule) station.assignments.orEmpty() else emptyList()
        if (rows.isEmpty()) Text(if (g.showSchedule) "此站點目前沒有待檢查的安排" else g.message, style = MaterialTheme.typography.bodySmall)
        // The list takes only the remaining height so the disconnect button below always stays on screen.
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f, fill = false)) {
            items(rows, key = { it.taskId ?: "" }) { row ->
                TextButton(onClick = { vm.setPatient(row.patientId ?: "") }) {
                    Text("${row.patientId} · ${row.examName} · ${clock(station.epochAt, row.startSec)}–${clock(station.epochAt, row.endSec)}")
                }
            }
        }
    }
    OutlinedButton(onClick = vm::disconnect, modifier = Modifier.fillMaxWidth()) { Text("斷開展示連線") }
}

/** V2.1 M1: the station queue operated with P2／P3, P4 records per task, and the P5／P6 replan card. */
@Composable
private fun ColumnScope.PlanStoreList(state: StaffIntegratedState, vm: StaffIntegratedViewModel, station: MobileStation?, g: Guidance) {
    val plan = state.planState
    Text(plan?.let { "P1 排程版本 ${it.active?.version ?: "尚未套用"} · revision ${it.revision}" +
        if (it.replanPending) " · 有檢查進行中，自動重排會等它們完成" else "" } ?: "正在讀取排程狀態（P1）…",
        style = MaterialTheme.typography.bodySmall)
    state.planError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (station?.status == "REPLANNING") Text("正在重排，暫停開始／完成；完成後畫面會自動更新。", fontWeight = FontWeight.Bold)
    else if (station != null && !state.commandsOpen) Text("排程尚未套用或重排失敗，暫停開始／完成。", style = MaterialTheme.typography.bodySmall)
    if (state.patientId.isBlank()) Text("開始檢查前請先輸入或掃描受檢者代碼；進行中的檢查可直接完成。", style = MaterialTheme.typography.bodySmall)
    state.resend?.let { command ->
        Button(enabled = !state.busy, onClick = vm::resend, modifier = Modifier.fillMaxWidth()) {
            Text("重送（${command.row.patientId} ${if (command.action == "start") "開始" else "完成"}）")
        }
    }
    val rows = if (g.showSchedule && station != null) station.assignments.orEmpty() else emptyList()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f, fill = false)) {
        if (station != null) item {
            Text("站點作業（V2 P2／P3）：${station.station?.name}（已完成 ${station.completedHere} 項）", fontWeight = FontWeight.Bold)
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
                            Button(enabled = !state.busy && state.canComplete(row), onClick = { vm.completeTask(row) }) { Text("完成") }
                        } else {
                            Button(enabled = !state.busy && state.canStart(row), onClick = { vm.startTask(row) }) { Text("開始") }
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
                                Text("${if (e.status == "COMPLETED") "已完成" else if (e.status == "IN_PROGRESS") "進行中" else e.status} · 版本 ${e.planVersion ?: "—"}" +
                                    " · 開始 ${clock(station?.epochAt, e.startedSec)}" + (e.completedSec?.let { " · 完成 ${clock(station?.epochAt, it)}" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        item { ReplanCard(state, vm, station) }
    }
}

@Composable
private fun ReplanCard(state: StaffIntegratedState, vm: StaffIntegratedViewModel, station: MobileStation?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("動態重排（P5／P6）", fontWeight = FontWeight.Bold)
            Text("伺服器依目前完成紀錄重新求解並經 Java 驗算；求解或驗算失敗時原有排程維持不變。", style = MaterialTheme.typography.bodySmall)
            val status = station?.status
            Button(enabled = !state.busy && state.planState != null && (status == null || status == "ACTIVE" || status == "REPLAN_FAILED"),
                onClick = vm::proposeReplan) { Text(if (state.busy && state.candidate == null) "處理中…" else "產生重排候選") }
            state.replanError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.candidate?.let { c ->
                val current = state.planState?.active?.slots.orEmpty().associateBy { it.taskId }
                val changed = c.slots.count { slot -> current[slot.taskId]?.let { it.startSec != slot.startSec || it.offeringId != slot.offeringId } ?: true }
                Text("候選 ${c.candidateVersion}（以版本 ${c.baseVersion ?: "—"}、revision ${c.baseRevision} 為基礎）")
                Text("Solver ${solverLabel(c.solverStatus)} · Java 驗算 ${c.javaValidation} · 尚未套用、未發布", style = MaterialTheme.typography.bodySmall)
                Text("${c.slots.size} 個時段，其中 $changed 項與目前排程不同", style = MaterialTheme.typography.bodySmall)
                if (state.candidateStale) Text("候選產生後排程已變更（有人開始或完成檢查），套用會被拒絕，請重新產生。", color = MaterialTheme.colorScheme.error)
                Button(enabled = !state.busy && !state.candidateStale, onClick = vm::applyCandidate) { Text("套用此候選") }
            }
            state.activation?.let { a ->
                Text("已套用版本 ${a.version}（前一版 ${a.parentVersion ?: "—"}）· revision ${a.revision}", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
