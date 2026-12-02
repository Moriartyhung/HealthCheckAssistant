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
    OutlinedTextField(url, { url = it }, label = { Text("展示服務位址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(account, { account = it }, label = { Text("本機展示帳號") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        password, { password = it }, label = { Text("本機展示密碼") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
    )
    Text("模擬器請用 http://10.0.2.2:8080/。帳密只保留在記憶體，離開即清除。", style = MaterialTheme.typography.bodySmall)
    Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(), onClick = {
        vm.connect(url, account, password)
        password = ""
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
