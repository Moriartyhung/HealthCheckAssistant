package com.healthcheck.staff.v2.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.healthcheck.staff.v2.data.DemoPatient
import com.healthcheck.staff.v2.data.ExecutionStatus
import com.healthcheck.staff.v2.data.StaffV2Repository
import com.healthcheck.staff.v2.data.TaskStatus
import com.healthcheck.staff.v2.data.V2Checkpoint
import com.healthcheck.staff.v2.data.V2Execution
import com.healthcheck.staff.v2.data.V2Offering
import com.healthcheck.staff.v2.data.V2RuleException
import com.healthcheck.staff.v2.data.V2Session
import com.healthcheck.staff.v2.data.V2Task
import com.healthcheck.staff.v2.data.V2Visit
import com.healthcheck.staff.v2.data.canExecute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 本站的一個待處理（或已處理）檢查項目。 */
data class StationItem(
    val visit: V2Visit,
    val patientName: String?,
    val task: V2Task,
    val offeringId: String,
    val activeExecution: V2Execution?,
    val attempts: Int,
)

data class StationSummary(val total: Int, val completed: Int, val pending: Int)

private val statusOrder = listOf(TaskStatus.IN_PROGRESS, TaskStatus.QUEUED, TaskStatus.PENDING, TaskStatus.COMPLETED, TaskStatus.SKIPPED, TaskStatus.CANCELLED)

/** 找出在指定站點可做（有 offering）的所有項目；純函式，方便單元測試。 */
fun buildStationItems(
    checkpointId: String,
    visits: List<V2Visit>,
    tasksByVisit: Map<String, List<V2Task>>,
    offerings: List<V2Offering>,
    executionsByTask: Map<String, List<V2Execution>>,
    patients: List<DemoPatient>,
): List<StationItem> = visits.flatMap { visit ->
    tasksByVisit[visit.visitId].orEmpty().mapNotNull { task ->
        val offering = offerings.firstOrNull { it.checkpointId == checkpointId && it.examDefId == task.examDefId } ?: return@mapNotNull null
        val executions = executionsByTask[task.taskId].orEmpty()
        StationItem(
            visit = visit,
            patientName = patients.firstOrNull { it.patientId == visit.patientId }?.displayName,
            task = task,
            offeringId = offering.offeringId,
            activeExecution = executions.lastOrNull { it.status == ExecutionStatus.QUEUED || it.status == ExecutionStatus.IN_PROGRESS },
            attempts = executions.size,
        )
    }
}.sortedWith(compareBy({ statusOrder.indexOf(it.task.status).let { i -> if (i < 0) 99 else i } }, { it.visit.arrivalSeq?.toBigIntegerOrNull() }, { it.visit.visitId }))

/** 已完成 = COMPLETED；待處理 = 尚未完成且未取消／略過（含排隊中、檢查中）。 */
fun summarize(items: List<StationItem>) = StationSummary(
    total = items.size,
    completed = items.count { it.task.status == TaskStatus.COMPLETED },
    pending = items.count { it.task.status !in setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED, TaskStatus.SKIPPED) },
)

data class StaffDemoUiState(
    val loading: Boolean = true,
    val sessions: List<V2Session> = emptyList(),
    val selectedSessionId: String? = null,
    val checkpoints: List<V2Checkpoint> = emptyList(),
    val selectedCheckpointId: String? = null,
    val items: List<StationItem> = emptyList(),
    val abortReason: String = "現場中止（模擬）",
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
) {
    val session: V2Session? get() = sessions.firstOrNull { it.sessionId == selectedSessionId }
    val checkpoint: V2Checkpoint? get() = checkpoints.firstOrNull { it.checkpointId == selectedCheckpointId }
    val executable: Boolean get() = session?.canExecute() == true
    val summary: StationSummary get() = summarize(items)
}

class StaffV2DemoViewModel(private val repository: StaffV2Repository) : ViewModel() {
    private val _state = MutableStateFlow(StaffDemoUiState())
    val state: StateFlow<StaffDemoUiState> = _state.asStateFlow()

    init {
        launchSafely {
            val sessions = repository.listSessions()
            _state.update { it.copy(sessions = sessions) }
            selectSessionNow(sessions.firstOrNull()?.sessionId)
        }
    }

    fun selectSession(sessionId: String) = launchSafely { selectSessionNow(sessionId) }

    fun selectCheckpoint(checkpointId: String) = launchSafely {
        _state.update { it.copy(selectedCheckpointId = checkpointId, message = null, error = null) }
        reload()
    }

    fun setAbortReason(value: String) = _state.update { it.copy(abortReason = value.take(100)) }

    fun checkIn(item: StationItem) = act("${item.patientName ?: item.visit.patientId} 已報到（模擬）") { repository.checkIn(item.visit.visitId) }
    fun queue(item: StationItem) = act("${item.task.examName} 已排入本站（模擬）") { repository.queueTask(item.task.taskId, item.offeringId) }
    fun start(item: StationItem) = item.activeExecution?.let { e -> act("${item.task.examName} 開始檢查（模擬）") { repository.startExecution(e.executionId) } }
    fun complete(item: StationItem) = item.activeExecution?.let { e -> act("${item.task.examName} 已完成（模擬）") { repository.completeExecution(e.executionId) } }
    fun abort(item: StationItem) = item.activeExecution?.let { e ->
        act("${item.task.examName} 已中止（模擬），項目回到待檢查") { repository.abortExecution(e.executionId, _state.value.abortReason) }
    }

    private suspend fun selectSessionNow(sessionId: String?) {
        if (sessionId == null) { _state.update { it.copy(loading = false) }; return }
        val checkpoints = repository.listCheckpoints(sessionId)
        _state.update {
            it.copy(selectedSessionId = sessionId, checkpoints = checkpoints, selectedCheckpointId = checkpoints.firstOrNull()?.checkpointId,
                message = null, error = null)
        }
        reload()
    }

    private suspend fun reload() {
        val s = _state.value
        val sessionId = s.selectedSessionId
        val checkpointId = s.selectedCheckpointId
        if (sessionId == null || checkpointId == null) { _state.update { it.copy(loading = false, items = emptyList()) }; return }
        val visits = repository.listVisits(sessionId)
        val tasksByVisit = visits.associate { it.visitId to repository.listTasks(it.visitId) }
        val executionsByTask = tasksByVisit.values.flatten().associate { it.taskId to repository.listExecutions(it.taskId) }
        val items = buildStationItems(checkpointId, visits, tasksByVisit, repository.listOfferings(sessionId), executionsByTask, repository.listDemoPatients())
        _state.update { it.copy(loading = false, items = items) }
    }

    private fun act(success: String, block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, error = null) }
        launchSafely {
            try {
                block()
                _state.update { it.copy(message = success) }
            } finally {
                reload()
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun launchSafely(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: V2RuleException) {
                _state.update { it.copy(loading = false, busy = false, error = e.message) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, busy = false, error = "Demo 操作失敗，請返回後重新進入。") }
            }
        }
    }
}
