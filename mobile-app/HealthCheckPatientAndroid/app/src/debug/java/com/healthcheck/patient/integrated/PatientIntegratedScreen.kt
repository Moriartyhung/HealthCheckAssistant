package com.healthcheck.patient.integrated

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.LinearProgressIndicator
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
import com.healthcheck.patient.data.api.ApiConfig

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PatientIntegratedScreen(onBack: () -> Unit) {
    val vm: PatientIntegratedViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    BackHandler { vm.disconnect(); onBack() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("100 人合成排程（Debug 限定）") },
            navigationIcon = { TextButton(onClick = { vm.disconnect(); onBack() }) { Text("返回") } },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("本機合成場次 · SYNTHETIC / NOT_PUBLISHED", style = MaterialTheme.typography.labelMedium)
            if (!state.connected) LoginForm(state, vm) else PatientPanel(state, vm)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun LoginForm(state: PatientIntegratedState, vm: PatientIntegratedViewModel) {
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
private fun PatientPanel(state: PatientIntegratedState, vm: PatientIntegratedViewModel) {
    var input by rememberSaveable { mutableStateOf(state.patientId ?: "P001") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(input, { input = it }, label = { Text("合成受檢者代碼") }, singleLine = true,
            modifier = Modifier.weight(1f))
        Button(onClick = { vm.select(input) }, modifier = Modifier.padding(top = 8.dp)) { Text("查看") }
    }
    if (state.patientIds.isNotEmpty()) {
        Text("可用代碼 ${state.patientIds.first()}～${state.patientIds.last()}（共 ${state.patientIds.size} 位）",
            style = MaterialTheme.typography.bodySmall)
    }
    val view = state.view ?: return
    val done = view.totalCount > 0 && view.completedCount == view.totalCount
    val g = guidance(view.status, view.guidanceAvailable, view.errorCode, done)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${view.patientName} · ${view.patientId}", fontWeight = FontWeight.Bold)
                    Text("已完成 ${view.completedCount} / ${view.totalCount} 項")
                    LinearProgressIndicator(
                        progress = { if (view.totalCount == 0) 0f else view.completedCount.toFloat() / view.totalCount },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("排程版本 ${view.planVersion ?: "尚未套用"}", style = MaterialTheme.typography.bodySmall)
                    progressLines(view.progress).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (g.showSchedule) Text("Solver ${solverLabel(view.solverStatus)} · Java 驗算 ${view.javaValidation}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("下一站建議", fontWeight = FontWeight.Bold)
                    val next = view.next
                    if (g.showSchedule && next != null) {
                        Text("${next.stationName}（${next.stationId}）", style = MaterialTheme.typography.titleLarge)
                        Text("${next.examName} · 預計 ${clock(view.epochAt, next.startSec)}–${clock(view.epochAt, next.endSec)}")
                    } else {
                        Text(g.message)
                    }
                }
            }
        }
        val pending = view.exams.orEmpty().filter { it.state != "COMPLETED" }
        val completed = view.exams.orEmpty().filter { it.state == "COMPLETED" }
        item { Text("待完成項目（${pending.size}）", fontWeight = FontWeight.Bold) }
        items(pending, key = { it.taskId ?: "" }) { exam ->
            Text("○ ${exam.examName}" + if (g.showSchedule && exam.stationName != null)
                " · ${exam.stationName} ${clock(view.epochAt, exam.startSec)}" else "")
        }
        item { Text("已完成項目（${completed.size}）", fontWeight = FontWeight.Bold) }
        items(completed, key = { "done-" + (it.taskId ?: "") }) { exam ->
            Text("● ${exam.examName} · ${exam.stationName} 完成於 ${clock(view.epochAt, exam.completedSec)}")
        }
        if (!view.declinedOptional.isNullOrEmpty()) {
            item {
                Text("選做項目（未選，不排入）：" + view.declinedOptional.joinToString("、") { it.examName ?: "" },
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        item { OutlinedButton(onClick = vm::disconnect, modifier = Modifier.fillMaxWidth()) { Text("斷開展示連線") } }
    }
}
