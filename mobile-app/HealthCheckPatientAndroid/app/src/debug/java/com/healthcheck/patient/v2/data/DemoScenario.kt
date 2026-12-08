package com.healthcheck.patient.v2.data

import com.healthcheck.patient.v2.data.remote.NoTrustedV2Auth
import com.healthcheck.patient.v2.data.remote.PatientV2Api
import com.healthcheck.patient.v2.data.remote.RemotePatientV2Repository

/**
 * Debug 版的資料情境，用來在 Emulator 上檢查各種畫面狀態（Debug 限定，Release 沒有）。
 * OFFICIAL 會使用正式 Retrofit Repository；因為沒有可信認證，它會顯示「正式 API 未啟用」，不會連線也不會改用 Demo 資料。
 */
enum class DemoScenario(val label: String) {
    NORMAL("Demo 資料"),
    EMPTY("無資料"),
    OFFLINE("網路離線"),
    FORBIDDEN("權限不足 403"),
    SERVER("伺服器錯誤 500"),
    OFFICIAL("正式 API"),
}

fun repositoryFor(scenario: DemoScenario): PatientV2Repository = when (scenario) {
    DemoScenario.NORMAL -> InMemoryPatientV2Repository()
    DemoScenario.OFFICIAL -> RemotePatientV2Repository(NoTrustedV2Auth) { error("沒有可信認證時不應建立 Retrofit") }
    else -> ScenarioPatientV2Repository(InMemoryPatientV2Repository(), scenario)
}

/** 依情境模擬空資料或錯誤（只在 Debug 版）。 */
class ScenarioPatientV2Repository(
    private val delegate: PatientV2Repository,
    private val scenario: DemoScenario,
) : PatientV2Repository {
    private fun fail(): Nothing = when (scenario) {
        DemoScenario.OFFLINE -> throw V2Error.Offline()
        DemoScenario.FORBIDDEN -> throw V2Error.Forbidden()
        DemoScenario.SERVER -> throw V2Error.Server(500)
        else -> throw IllegalStateException("unexpected scenario $scenario")
    }
    private val empty get() = scenario == DemoScenario.EMPTY

    override suspend fun listSessions(): List<V2Session> = if (empty) emptyList() else fail()
    override suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition> = if (empty) emptyList() else fail()
    override suspend fun listPatients(): List<DemoPatient> = if (empty) delegate.listPatients() else fail()
    override suspend fun findVisits(patientId: String): List<V2Visit> = if (empty) emptyList() else fail()
    override suspend fun listTasks(visitId: String): List<V2Task> = if (empty) emptyList() else fail()
    override suspend fun listExecutions(taskId: String): List<V2Execution> = if (empty) emptyList() else fail()
    override suspend fun taskExecutions(taskId: String): V2TaskExecutions =
        if (empty) throw V2Error.NotEnabled("P4 task executions（Demo 不提供）") else fail()
}
