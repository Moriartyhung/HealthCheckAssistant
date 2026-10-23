package com.healthcheck.patient.v2.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.healthcheck.patient.v2.data.DemoScenario
import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.SessionStatus
import com.healthcheck.patient.v2.data.TaskStatus
import com.healthcheck.patient.v2.data.V2Session
import com.healthcheck.patient.v2.data.canExecute
import com.healthcheck.patient.v2.data.canRegisterVisit

private val DemoAmber = Color(0xFFFFF4D6)
private val DemoAmberText = Color(0xFF5F4316)
private val DoneGreen = Color(0xFF2E7D32)
private val ActiveBlue = Color(0xFF1565C0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PatientV2DemoScreen(onBack: () -> Unit) {
    val vm: PatientV2DemoViewModel = viewModel { PatientV2DemoViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("V2 Demo（模擬資料）") },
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
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DemoScenario.entries.forEach { sc ->
                        FilterChip(selected = sc == state.scenario, onClick = { vm.setScenario(sc) }, label = { Text(sc.label) })
                    }
                }
            }
            if (state.loading) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.height(24.dp))
                        Text("正在載入 V2 資料…")
                    }
                }
            }
            state.error?.let { err -> item { ErrorCard(err, onRetry = vm::reload) } }
            if (!state.loading && state.error == null && state.patients.isEmpty()) {
                item { Text("目前沒有可顯示的受檢者。", style = MaterialTheme.typography.bodyLarge) }
            }
            if (state.patients.isNotEmpty()) item {
                Text("選擇虛構受檢者", style = MaterialTheme.typography.titleSmall)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.patients.forEach { p ->
                        FilterChip(
                            selected = p.patientId == state.selectedPatientId,
                            onClick = { vm.select(p.patientId) },
                            label = { Text("${p.displayName}（${p.patientId}）") },
                        )
                    }
                }
            }
            state.selectedPatient?.let { patient ->
                item {
                    InfoCard("受檢者基本資料") {
                        Field("病歷號", patient.patientId)
                        Field("姓名", "${patient.displayName}（Demo 名冊，正式來源待確認）")
                    }
                }
            }
            if (!state.loading && state.error == null && state.selectedPatient != null && state.cards.isEmpty()) {
                item { Text("此受檢者目前沒有任何場次登記。", style = MaterialTheme.typography.bodyLarge) }
            }
            items(state.cards, key = { it.visit.visitId }) { card -> VisitSection(card) }
            if (state.sessions.isNotEmpty() || (!state.loading && state.error == null)) item {
                Spacer(Modifier.height(8.dp))
                Text("所有場次", style = MaterialTheme.typography.titleMedium)
                if (state.sessions.isEmpty()) Text("目前沒有場次資料。")
            }
            items(state.sessions, key = { it.sessionId }) { s -> SessionCard(s, compact = true) }
        }
    }
}

@Composable
private fun ErrorCard(error: V2Error, onRetry: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(error.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text(error.userMessage)
            if (error is V2Error.Offline || error is V2Error.Server) Button(onClick = onRetry) { Text("重試") }
        }
    }
}

@Composable
private fun DemoBanner() {
    Card(colors = CardDefaults.cardColors(containerColor = DemoAmber, contentColor = DemoAmberText)) {
        Column(Modifier.padding(14.dp)) {
            Text("Demo／模擬資料", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text("非 Oracle 真實資料，也不會呼叫正式 V2 API；資料只存在 App 記憶體。", style = MaterialTheme.typography.bodySmall)
            Text("標示「暫定」的規則與欄位尚未獲後端核定，不是最終 API 契約。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row {
        Text("$label：", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SessionCard(session: V2Session, compact: Boolean) {
    InfoCard("健檢場次：${session.sessionCode}") {
        Field("狀態", V2Labels.session(session.status))
        Field("規則版本", "${session.versionCode}（${session.readiness.rulesetStatus}）")
        Field("開始／結束", "${V2Labels.time(session.startsAt)} ／ ${V2Labels.time(session.endsAt)}")
        Field("可登記／可執行", "${if (session.canRegisterVisit()) "可（模擬）" else "不可"} ／ ${if (session.canExecute()) "可（模擬）" else "不可"}")
        when (session.status) {
            SessionStatus.DRAFT -> Text("此場次為 DRAFT（準備中）：不可登記受檢者，也不可執行檢查。", color = MaterialTheme.colorScheme.error)
            SessionStatus.OPEN -> Text("模擬開場場次，只供 Demo 展示，不代表 Oracle 中已有可營運或已核可的場次。", color = DemoAmberText)
        }
        if (!compact || session.status == SessionStatus.DRAFT) {
            session.readiness.blockers.forEach {
                Text("・${V2Labels.blocker(it.code)} — ${V2Labels.feature(it.feature)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun VisitSection(card: VisitCard) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SessionCard(card.session, compact = false)
        InfoCard("檢查完成進度") {
            Field("登記狀態", V2Labels.visit(card.visit.status))
            Field("報到時間／序號", "${V2Labels.time(card.visit.checkedInAt)} ／ ${card.visit.arrivalSeq ?: "—"}")
            Spacer(Modifier.height(4.dp))
            Text(
                "必做項目完成 ${card.progress.requiredCompleted} / ${card.progress.requiredTotal}（${card.progress.percent}%）",
                style = MaterialTheme.typography.titleMedium,
            )
            LinearProgressIndicator(progress = { card.progress.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            Text("進度計算方式為前端暫定（必做且未取消的項目），待後端確認。", style = MaterialTheme.typography.bodySmall)
        }
        if (card.pendingRequired.isNotEmpty() && card.visit.status != "FINISHED") {
            Card(colors = CardDefaults.cardColors(containerColor = DemoAmber, contentColor = DemoAmberText), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("尚未完成的必做檢查（${card.pendingRequired.size}）", fontWeight = FontWeight.Bold)
                    card.pendingRequired.forEach { Text("・${it.examName} — ${V2Labels.task(it.status)}") }
                    if (card.visit.status == "PLANNED") Text("請先到報到櫃台完成報到。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        TaskSection("必做項目", card.requiredRows)
        TaskSection("選做項目", card.optionalRows)
    }
}

@Composable
private fun TaskSection(title: String, rows: List<TaskRow>) {
    InfoCard("$title（${rows.size}）") {
            if (rows.isEmpty()) Text("沒有$title。", style = MaterialTheme.typography.bodySmall)
            rows.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                val color = when (row.task.status) {
                    TaskStatus.COMPLETED -> DoneGreen
                    TaskStatus.IN_PROGRESS, TaskStatus.QUEUED -> ActiveBlue
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(row.task.examName, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(V2Labels.task(row.task.status), color = color, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    "${V2Labels.flowRole(row.flowRole)}・${if (row.task.required) "必做" else "選做"}・變體 ${V2Labels.variant(row.task.variantCode)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (row.task.completedAt != null) Text("完成時間 ${V2Labels.time(row.task.completedAt)}", style = MaterialTheme.typography.bodySmall)
                else row.latestExecution?.takeIf { it.startedAt != null }?.let {
                    Text("開始時間 ${V2Labels.time(it.startedAt)}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
