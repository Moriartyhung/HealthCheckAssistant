package com.healthcheck.patient.v2.data.remote

import com.healthcheck.patient.v2.data.DemoPatient
import com.healthcheck.patient.v2.data.PatientV2Repository
import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.V2Execution
import com.healthcheck.patient.v2.data.V2ExamDefinition
import com.healthcheck.patient.v2.data.V2Session
import com.healthcheck.patient.v2.data.V2Task
import com.healthcheck.patient.v2.data.V2Visit

/**
 * 正式 Retrofit Repository。
 * - 沒有可信認證（[V2AuthProvider] 回 null）時，所有方法都拋 [V2Error.AuthUnavailable]，不建立連線。
 * - 已實作端點（場次、檢查定義）依實際契約呼叫。
 * - 尚未實作的端點拋 [V2Error.NotImplemented]，不送請求、不改用 Demo 資料。
 * [api] 延遲建立，沒有認證時永遠不會建立 Retrofit。
 */
class RemotePatientV2Repository(
    private val auth: V2AuthProvider,
    api: () -> PatientV2Api,
) : PatientV2Repository {
    private val api by lazy(api)

    private fun header(): String = auth.authorizationHeader() ?: throw V2Error.AuthUnavailable()

    override suspend fun listSessions(): List<V2Session> {
        val h = header()
        return v2Call { api.listSessions(h) }.items
    }

    override suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition> {
        val h = header()
        val session = v2Call { api.getSession(h, sessionId) }
        return v2Call { api.examDefinitions(h, session.versionCode) }.items
    }

    override suspend fun listPatients(): List<DemoPatient> { header(); throw V2Error.NotImplemented("受檢者名冊（未規劃）") }
    override suspend fun findVisits(patientId: String): List<V2Visit> { header(); throw V2Error.NotImplemented("C02 GET /api/v2/sessions/{sessionId}/visits") }
    override suspend fun listTasks(visitId: String): List<V2Task> { header(); throw V2Error.NotImplemented("C04 GET /api/v2/visits/{visitId}/tasks") }
    override suspend fun listExecutions(taskId: String): List<V2Execution> { header(); throw V2Error.NotImplemented("D01 GET /api/v2/tasks/{taskId}/executions") }
}
