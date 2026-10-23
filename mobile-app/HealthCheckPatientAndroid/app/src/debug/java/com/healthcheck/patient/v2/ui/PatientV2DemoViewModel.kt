package com.healthcheck.patient.v2.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.healthcheck.patient.v2.data.DemoPatient
import com.healthcheck.patient.v2.data.DemoScenario
import com.healthcheck.patient.v2.data.PatientV2Repository
import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.V2ExamDefinition
import com.healthcheck.patient.v2.data.V2Execution
import com.healthcheck.patient.v2.data.V2Progress
import com.healthcheck.patient.v2.data.V2Session
import com.healthcheck.patient.v2.data.V2Task
import com.healthcheck.patient.v2.data.V2Visit
import com.healthcheck.patient.v2.data.computeProgress
import com.healthcheck.patient.v2.data.pendingRequiredTasks
import com.healthcheck.patient.v2.data.repositoryFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TaskRow(val task: V2Task, val flowRole: String?, val latestExecution: V2Execution?)

data class VisitCard(
    val session: V2Session,
    val visit: V2Visit,
    val rows: List<TaskRow>,
    val progress: V2Progress,
    val pendingRequired: List<V2Task>,
) {
    val requiredRows: List<TaskRow> get() = rows.filter { it.task.required }
    val optionalRows: List<TaskRow> get() = rows.filter { !it.task.required }
}

data class PatientDemoUiState(
    val scenario: DemoScenario = DemoScenario.NORMAL,
    val loading: Boolean = true,
    val patients: List<DemoPatient> = emptyList(),
    val sessions: List<V2Session> = emptyList(),
    val selectedPatientId: String? = null,
    val cards: List<VisitCard> = emptyList(),
    val error: V2Error? = null,
) {
    val selectedPatient: DemoPatient? get() = patients.firstOrNull { it.patientId == selectedPatientId }
}

/** 把讀到的資料組成畫面用的卡片；純函式，方便單元測試。 */
fun buildVisitCard(
    session: V2Session,
    visit: V2Visit,
    tasks: List<V2Task>,
    definitions: List<V2ExamDefinition>,
    executionsByTask: Map<String, List<V2Execution>>,
): VisitCard = VisitCard(
    session = session,
    visit = visit,
    rows = tasks.map { task ->
        TaskRow(
            task = task,
            flowRole = definitions.firstOrNull { it.examDefId == task.examDefId }?.flowRole,
            latestExecution = executionsByTask[task.taskId].orEmpty().maxByOrNull { it.attemptNo.toBigInteger() },
        )
    },
    progress = computeProgress(tasks),
    pendingRequired = pendingRequiredTasks(tasks),
)

class PatientV2DemoViewModel(private val factory: (DemoScenario) -> PatientV2Repository = ::repositoryFor) : ViewModel() {
    private val _state = MutableStateFlow(PatientDemoUiState())
    val state: StateFlow<PatientDemoUiState> = _state.asStateFlow()
    private var repository = factory(DemoScenario.NORMAL)
    private var loadJob: Job? = null

    init { reload() }

    fun setScenario(scenario: DemoScenario) {
        repository = factory(scenario)
        _state.value = PatientDemoUiState(scenario = scenario)
        reload()
    }

    /** 重新載入（錯誤畫面的「重試」）。 */
    fun reload() {
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                val patients = repository.listPatients()
                val sessions = repository.listSessions()
                val selected = _state.value.selectedPatientId?.takeIf { id -> patients.any { it.patientId == id } } ?: patients.firstOrNull()?.patientId
                _state.update { it.copy(patients = patients, sessions = sessions, selectedPatientId = selected) }
                _state.update { it.copy(loading = false, cards = loadCards(selected, sessions)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, cards = emptyList(), error = V2Error.from(e)) }
            }
        }
    }

    fun select(patientId: String) {
        _state.update { it.copy(selectedPatientId = patientId) }
        reload()
    }

    private suspend fun loadCards(patientId: String?, sessions: List<V2Session>): List<VisitCard> {
        if (patientId == null) return emptyList()
        return repository.findVisits(patientId).mapNotNull { visit ->
            val session = sessions.firstOrNull { it.sessionId == visit.sessionId } ?: return@mapNotNull null
            val tasks = repository.listTasks(visit.visitId)
            val executions = tasks.associate { it.taskId to repository.listExecutions(it.taskId) }
            buildVisitCard(session, visit, tasks, repository.listExamDefinitions(session.sessionId), executions)
        }
    }
}
