package com.healthcheck.staff.integrated

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.healthcheck.staff.scanner.QRScanner
import com.healthcheck.staff.ui.PATIENT_ID_MAX
import com.healthcheck.staff.ui.STATION_ID_MAX
import com.healthcheck.staff.ui.ScanTarget
import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2PlanState
import com.healthcheck.staff.v2.data.V2TaskExecutions
import com.healthcheck.staff.v2.data.V2TaskGuard
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class StaffIntegratedState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val stations: List<MobileStationRef> = emptyList(),
    val patientCount: Int = 0,
    val stationId: String? = null,
    val station: MobileStation? = null,
    val patientId: String = "",
    val success: String? = null,
    val error: String? = null,
    val scanTarget: ScanTarget? = null,
    val scanMessage: String? = null,
    // ---- plan store (P1–P4): start／complete with the staff's one-click token
    val planStore: Boolean = false,
    val planState: V2PlanState? = null,
    val planError: String? = null,
    /** The selected patient's own visit, for "is this the next task" (the server only starts a visit's next task). */
    val patient: MobilePatient? = null,
    val resend: PlanCommand? = null,
    val records: String? = null,
    val executions: V2TaskExecutions? = null,
    val recordsError: String? = null,
) {
    private val inProgress: Set<String> get() = planState?.inProgress.orEmpty().map { it.taskId }.toSet()

    /** P2／P3 are only offered on an active, verified plan with a current P1. */
    val commandsOpen: Boolean
        get() = planStore && planState?.active != null && station?.status == "ACTIVE" && station?.guidanceAvailable == true

    fun running(row: MobileAssignment): Boolean = row.taskId in inProgress

    /** Start only the selected patient's next task, when that patient has nothing in progress (the server's own rule). */
    fun canStart(row: MobileAssignment): Boolean {
        val visit = patient ?: return false
        if (!commandsOpen || row.patientId != patientId || visit.patientId != patientId || running(row)) return false
        val own = visit.exams.orEmpty().mapNotNull { it.taskId }.toSet()
        return visit.next?.taskId == row.taskId && inProgress.none { it in own }
    }

    fun canComplete(row: MobileAssignment): Boolean = commandsOpen && running(row)

}

/**
 * V2.2: the station screen of the Staff App. One-click sign-in as STAFF (no password, no separate write account);
 * start and complete always go through the plan store (P2／P3) guarded by the latest P1. Completing an exam triggers the
 * server's automatic replan. Manual replanning is the admin's job and is not offered here.
 */
class StaffIntegratedViewModel(
    private val clientFactory: (baseUrl: String) -> IntegratedDemoClient = { url -> IntegratedDemoClient(url) },
    private val intervalMs: Long = 2_000,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
    private val _state = MutableStateFlow(StaffIntegratedState())
    val state: StateFlow<StaffIntegratedState> = _state.asStateFlow()
    private var client: IntegratedDemoClient? = null
    private var planStore: StaffPlanStore? = null
    private var polling: Job? = null
    private var planPolling: Job? = null

    fun connect(baseUrl: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val candidate = clientFactory(baseUrl)
                candidate.login()
                val directory = candidate.directory()
                val sessionId = directory.sessionId
                if (!StaffPlanStore.validSession(sessionId)) {
                    _state.update { it.copy(busy = false, error = "找不到今日健檢場次，請確認服務版本") }
                    return@launch
                }
                client = candidate
                val link = StaffPlanStore.create(baseUrl, sessionId!!, candidate)
                planStore = link
                _state.update {
                    StaffIntegratedState(connected = true, stations = directory.stations.orEmpty(),
                        patientCount = directory.patientIds.orEmpty().size, planStore = true)
                }
                startPlanPolling(link)
            } catch (e: IntegratedDemoException) {
                _state.update { it.copy(busy = false, error = e.text) }
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(busy = false, error = "伺服器位址格式不正確") }
            }
        }
    }

    fun selectStation(raw: String) {
        val id = raw.trim().uppercase()
        if (!IntegratedDemoClient.validId(id)) {
            _state.update { it.copy(error = "請輸入站點代碼，例如 S001") }
            return
        }
        polling?.cancel()
        _state.update { it.copy(stationId = id, station = null, success = null, error = null,
            resend = null, records = null, executions = null) }
        polling = viewModelScope.launch {
            while (isActive) {
                refresh(id)
                delay(intervalMs)
            }
        }
    }

    fun setPatient(raw: String) = _state.update {
        it.copy(patientId = raw.trim().uppercase(), patient = null, success = null, error = null, resend = null)
    }

    suspend fun refresh(id: String) {
        val current = client ?: return
        try {
            val view = current.station(id)
            _state.update { if (it.stationId == id) it.copy(station = view) else it }
        } catch (e: IntegratedDemoException) {
            _state.update { if (it.stationId == id) it.copy(station = null, error = e.text) else it }
        }
    }

    /** After a command: the station view and P1 together, so the screen never shows the old revision. */
    private suspend fun refreshAll() {
        _state.value.stationId?.let { refresh(it) }
        refreshPlan()
    }

    /** P1 and the selected patient's own visit. A failed P1 never leaves an outdated revision behind. */
    suspend fun refreshPlan() {
        val link = planStore ?: return
        try {
            val plan = link.reader.planState(link.sessionId)
            _state.update { if (it.planStore) it.copy(planState = plan, planError = null) else it }
        } catch (e: V2Error) {
            // An expired token: sign in again once, the next poll reads with the new token.
            if (e is V2Error.Unauthenticated) runCatching { client?.login() }
            _state.update { if (it.planStore) it.copy(planState = null, planError = planStoreMessage(e)) else it }
        }
        val current = client ?: return
        val patient = _state.value.patientId
        if (!IntegratedDemoClient.validId(patient)) return
        val visit = try { current.patient(patient) } catch (e: IntegratedDemoException) { null }
        _state.update { if (it.patientId == patient) it.copy(patient = visit) else it }
    }

    private fun startPlanPolling(link: StaffPlanStore) {
        planPolling?.cancel()
        planPolling = viewModelScope.launch {
            while (isActive && planStore === link) {
                refreshPlan()
                delay(intervalMs)
            }
        }
    }

    // ---------------------------------------------------------------- P2／P3／P4

    /** P2 for the selected patient's next task at this station. */
    fun startTask(row: MobileAssignment) {
        if (_state.value.canStart(row)) send(row, "start", null, newKey())
    }

    /** P3 for a task in progress at this station. */
    fun completeTask(row: MobileAssignment) {
        if (_state.value.canComplete(row)) send(row, "complete", null, newKey())
    }

    /** Resends the command that failed on the network, with the same guard and idempotency key. */
    fun resend() {
        val command = _state.value.resend ?: return
        send(command.row, command.action, command.guard, command.key)
    }

    private fun send(row: MobileAssignment, action: String, kept: V2TaskGuard?, key: String) {
        val link = planStore ?: return
        val s = _state.value
        if (s.busy) return // 防止重複送出
        val taskId = row.taskId ?: return
        val guard = kept ?: s.planState?.active?.let { V2TaskGuard(s.planState.revision, it.version) } ?: run {
            _state.update { it.copy(error = "排程狀態讀取中，請稍候再操作") }
            return
        }
        val command = PlanCommand(row, action, guard, key)
        _state.update { it.copy(busy = true, success = null, error = null, resend = null) }
        viewModelScope.launch {
            try {
                val result = if (action == "start") link.writer.startTask(link.sessionId, taskId, guard, key)
                else link.writer.completeTask(link.sessionId, taskId, guard, key)
                val done = if (action == "start") "已開始檢查" else "檢查完成。系統正在為受檢者更新下一站"
                _state.update {
                    it.copy(busy = false, success = "${row.patientId} ${row.examName}：$done" +
                        if (result.outcome == "REPLAYED") "（這個操作先前已送達，這次沒有重複記錄）" else "")
                }
            } catch (e: V2Error) {
                _state.update { it.copy(busy = false, error = planStoreMessage(e), resend = if (e is V2Error.Offline) command else null) }
            }
            refreshAll()
        }
    }

    /** P4 records of one task; tapping the same task again closes them. */
    fun toggleRecords(taskId: String) {
        val link = planStore ?: return
        if (_state.value.records == taskId) {
            _state.update { it.copy(records = null, executions = null, recordsError = null) }
            return
        }
        _state.update { it.copy(records = taskId, executions = null, recordsError = null) }
        viewModelScope.launch {
            try {
                val result = link.reader.taskExecutions(taskId)
                _state.update { if (it.records == taskId) it.copy(executions = result) else it }
            } catch (e: V2Error) {
                _state.update { if (it.records == taskId) it.copy(recordsError = planStoreMessage(e)) else it }
            }
        }
    }

    fun startScan(target: ScanTarget) = _state.update { if (it.busy) it else it.copy(scanTarget = target, scanMessage = null) }
    fun cancelScan() = _state.update { it.copy(scanTarget = null, scanMessage = null) }
    fun onScanMessage(message: String) = _state.update { it.copy(scanMessage = message) }

    fun onQrScanned(raw: String): Boolean {
        val target = _state.value.scanTarget ?: return false
        val patient = target == ScanTarget.PATIENT
        val error = QRScanner.validate(raw, if (patient) PATIENT_ID_MAX else STATION_ID_MAX, if (patient) 'P' else 'S')
        if (error != null) {
            _state.update { it.copy(scanMessage = error) }
            return false
        }
        _state.update { it.copy(scanTarget = null, scanMessage = null) }
        if (patient) setPatient(raw) else selectStation(raw)
        return true
    }

    fun disconnect() {
        polling?.cancel()
        planPolling?.cancel()
        client = null
        planStore = null
        _state.value = StaffIntegratedState()
    }

    override fun onCleared() {
        client = null
        planStore = null
    }
}
