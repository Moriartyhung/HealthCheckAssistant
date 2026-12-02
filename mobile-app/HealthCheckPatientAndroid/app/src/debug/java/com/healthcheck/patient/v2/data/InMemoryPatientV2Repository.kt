package com.healthcheck.patient.v2.data

/**
 * [PatientV2Repository] 的 Demo 實作：資料只存在記憶體，App 結束即消失。
 * 不發出網路請求、不呼叫任何正式 V2 API、不寫入裝置上的任何持久儲存或檔案。
 */
class InMemoryPatientV2Repository : PatientV2Repository {
    private val sessions = DemoV2Data.sessions
    private val visits = DemoV2Data.visits
    private val tasks = DemoV2Data.tasks
    private val executions = DemoV2Data.executions

    override suspend fun listSessions(): List<V2Session> = sessions

    override suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition> {
        requireSession(sessionId)
        return DemoV2Data.examDefinitions
    }

    override suspend fun listPatients(): List<DemoPatient> = DemoV2Data.patients

    override suspend fun findVisits(patientId: String): List<V2Visit> = visits.filter { it.patientId == patientId }

    override suspend fun listTasks(visitId: String): List<V2Task> {
        require(visits.any { it.visitId == visitId }) { "找不到此受檢者登記" }
        return tasks.filter { it.visitId == visitId }
    }

    override suspend fun listExecutions(taskId: String): List<V2Execution> =
        executions.filter { it.taskId == taskId }.sortedBy { it.attemptNo.toBigInteger() }

    /** Demo 沒有 Plan-Store；P4 正式格式只由正式 Repository 提供。 */
    override suspend fun taskExecutions(taskId: String): V2TaskExecutions = throw V2Error.NotEnabled("P4 task executions（Demo 不提供）")

    private fun requireSession(sessionId: String) {
        require(sessions.any { it.sessionId == sessionId }) { "找不到此 Demo 場次" }
    }
}
