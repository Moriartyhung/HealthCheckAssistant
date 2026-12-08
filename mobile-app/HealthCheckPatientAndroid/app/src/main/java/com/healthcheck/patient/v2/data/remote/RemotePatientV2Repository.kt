package com.healthcheck.patient.v2.data.remote

import com.healthcheck.patient.v2.data.DemoPatient
import com.healthcheck.patient.v2.data.PatientV2Repository
import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.V2Execution
import com.healthcheck.patient.v2.data.V2ExamDefinition
import com.healthcheck.patient.v2.data.V2Session
import com.healthcheck.patient.v2.data.V2Task
import com.healthcheck.patient.v2.data.V2TaskExecutions
import com.healthcheck.patient.v2.data.V2Visit

/**
 * 正式 Retrofit Repository。
 * - 沒有可信認證（[V2AuthProvider] 回 null）時，所有方法都拋 [V2Error.AuthUnavailable]，不建立連線。
 * - 已實作並使用的端點（場次、檢查定義）依實際契約呼叫。
 * - P4 依實際契約實作；[planStoreEnabled] 為 false（A1 預設，A2 前）時拋 [V2Error.NotEnabled]，不送請求。
 * - Visit／Task 讀取後端已實作但 App 尚未啟用：拋 [V2Error.NotEnabled]。
 * - V2.1 待完成（受檢者名冊 #11）：拋 [V2Error.NotImplemented]，不送請求、不改用 Demo 資料。
 * [api] 延遲建立，沒有認證時永遠不會建立 Retrofit。
 */
class RemotePatientV2Repository(
    private val auth: V2AuthProvider,
    private val planStoreEnabled: Boolean = false,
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

    override suspend fun listPatients(): List<DemoPatient> { header(); throw V2Error.NotImplemented("#11 受檢者名冊") }
    override suspend fun findVisits(patientId: String): List<V2Visit> { header(); throw V2Error.NotEnabled("C02 GET /api/v2/sessions/{sessionId}/visits") }
    override suspend fun listTasks(visitId: String): List<V2Task> { header(); throw V2Error.NotEnabled("C04 GET /api/v2/visits/{visitId}/tasks") }
    override suspend fun listExecutions(taskId: String): List<V2Execution> { header(); throw V2Error.NotEnabled("P4 GET /api/v2/tasks/{taskId}/executions（畫面格式）") }

    override suspend fun taskExecutions(taskId: String): V2TaskExecutions {
        val h = header()
        if (!planStoreEnabled) throw V2Error.NotEnabled("P4 GET /api/v2/tasks/{taskId}/executions")
        if (!PLAN_STORE_ID.matches(taskId)) throw V2Error.Invalid()
        val result = try {
            v2Call { api.listExecutions(h, taskId) }
        } catch (e: V2Error) {
            throw e
        } catch (e: RuntimeException) {
            throw V2Error.InvalidResponse() // 契約驗證失敗（Gson 反序列化時拋出）
        }
        return result.requireTask(taskId)
    }
}
