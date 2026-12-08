package com.healthcheck.patient.integrated

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.healthcheck.patient.data.api.ApiConfig
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PatientIntegratedScreen(onBack: () -> Unit) {
    val vm: PatientIntegratedViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    BackHandler { vm.disconnect(); onBack() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("我的健檢進度") },
            navigationIcon = { TextButton(onClick = { vm.disconnect(); onBack() }) { Text("返回") } },
        )
    }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!state.connected) {
                LoginForm(state, vm)
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } else {
                PatientPanel(state, vm)
            }
        }
    }
}

@Composable
private fun LoginForm(state: PatientIntegratedState, vm: PatientIntegratedViewModel) {
    val context = LocalContext.current
    var url by rememberSaveable { mutableStateOf(ApiConfig.getBaseUrl(context)) }
    var account by rememberSaveable { mutableStateOf("P001") }
    Text("受檢者登入", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    OutlinedTextField(account, { account = it }, label = { Text("受檢者代碼（例如 P001）") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth())
    Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(), onClick = { vm.connect(url, account) }) {
        Text(if (state.busy) "登入中…" else "登入")
    }
    OutlinedTextField(url, { url = it }, label = { Text("服務位址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Text("模擬器請用 http://10.0.2.2:8080/。登入狀態只保留在記憶體，離開即清除。", style = MaterialTheme.typography.bodySmall)
}

private val UPDATED = DateTimeFormatter.ofPattern("HH:mm:ss")

private fun updatedText(at: Long?): String? =
    at?.let { "最後更新 " + Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(UPDATED) }

@Composable
private fun toneColor(tone: Tone): Color = when (tone) {
    Tone.OK -> MaterialTheme.colorScheme.primaryContainer
    Tone.WAIT -> MaterialTheme.colorScheme.secondaryContainer
    Tone.PROBLEM -> MaterialTheme.colorScheme.errorContainer
}

@Composable
private fun PatientPanel(state: PatientIntegratedState, vm: PatientIntegratedViewModel) {
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    val view = state.view
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.versionNotice?.let { notice ->
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(notice, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        TextButton(onClick = vm::dismissNotice) { Text("知道了") }
                    }
                }
            }
        }
        if (view == null) {
            item { ConnectionCard(state, vm) }
        } else {
            visitItems(view, state)
        }
        item {
            TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                Text(if (showDiagnostics) "隱藏技術資訊" else "顯示技術資訊（開發測試用）")
            }
        }
        if (showDiagnostics) {
            items(diagnostics(state)) { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
        item {
            OutlinedButton(onClick = vm::disconnect, modifier = Modifier.fillMaxWidth()) { Text("登出 ${state.patientId}") }
        }
    }
}

/** Shown when there is no current reading: no applied plan, or the connection is retrying or stopped. */
@Composable
private fun ConnectionCard(state: PatientIntegratedState, vm: PatientIntegratedViewModel) {
    val notActive = state.planNotActive && state.link == Link.LIVE
    val tone = if (notActive) Tone.WAIT else if (state.link == Link.STOPPED) Tone.PROBLEM else Tone.WAIT
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = toneColor(tone))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(state.patientId ?: "", style = MaterialTheme.typography.labelMedium)
            if (notActive) {
                val status = notActiveStatus()
                Text(status.headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                status.detail?.let { Text(it) }
            } else {
                Text("暫時無法取得您的檢查資訊", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                state.error?.let { Text(it) }
                Text("為避免顯示過時的下一站，已暫停顯示排程。", style = MaterialTheme.typography.bodySmall)
                when (state.link) {
                    Link.RETRYING -> Text("正在自動重試（第 ${state.failures} 次，最多 ${vm.maxRetries} 次）…")
                    Link.STOPPED -> Button(enabled = !state.busy, onClick = vm::retryNow) {
                        Text(if (state.busy) "重新連線中…" else "重新連線")
                    }
                    Link.LIVE -> Unit
                }
                if (state.link == Link.STOPPED && state.failures > vm.maxRetries) {
                    Text("已自動重試 ${vm.maxRetries} 次仍未成功，請確認網路後按「重新連線」。", style = MaterialTheme.typography.bodySmall)
                }
            }
            updatedText(state.updatedAt)?.let { Text("上次成功$it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private fun LazyListScope.visitItems(view: MobilePatient, state: PatientIntegratedState) {
    val status = patientStatus(view)
    nextStationUpdate(view)?.let { stage ->
        item {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = toneColor(Tone.WAIT))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("正在為您更新下一站", fontWeight = FontWeight.Bold)
                    // Indeterminate: the server reports the stage, not a percentage.
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("目前狀態：$stage")
                }
            }
        }
    }
    item {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${view.patientName} · ${view.patientId}", fontWeight = FontWeight.Bold)
                Text("健檢整體完成進度：已完成 ${view.completedCount} / ${view.totalCount} 項")
                LinearProgressIndicator(
                    progress = { if (view.totalCount == 0) 0f else view.completedCount.toFloat() / view.totalCount },
                    modifier = Modifier.fillMaxWidth(),
                )
                updatedText(state.updatedAt)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
    item {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = toneColor(status.tone))) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(status.headline, fontWeight = FontWeight.Bold)
                val next = view.next
                if (status.showSchedule && next != null) {
                    Text("${next.stationName}（${next.stationId}）", style = MaterialTheme.typography.titleLarge)
                    Text("${next.examName} · 預計 ${clock(view.epochAt, next.startSec)}–${clock(view.epochAt, next.endSec)}")
                }
                status.detail?.let { Text(it) }
                if (nextStationUpdate(view) == null) {
                    friendlyProgress(view.progress)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    val pending = view.exams.orEmpty().filter { it.state != "COMPLETED" }
    val completed = view.exams.orEmpty().filter { it.state == "COMPLETED" }
    item { Text("待完成項目（${pending.size}）", fontWeight = FontWeight.Bold) }
    items(pending, key = { it.taskId ?: "" }) { exam ->
        Text("○ ${exam.examName}" + if (status.showSchedule && exam.stationName != null)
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
}
