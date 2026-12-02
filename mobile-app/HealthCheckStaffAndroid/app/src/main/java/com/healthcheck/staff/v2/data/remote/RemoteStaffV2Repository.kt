package com.healthcheck.staff.v2.data.remote

import com.healthcheck.staff.v2.data.DemoPatient
import com.healthcheck.staff.v2.data.StaffV2Repository
import com.healthcheck.staff.v2.data.V2Checkpoint
import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2Execution
import com.healthcheck.staff.v2.data.V2ExamDefinition
import com.healthcheck.staff.v2.data.V2Offering
import com.healthcheck.staff.v2.data.V2PlanState
import com.healthcheck.staff.v2.data.V2Session
import com.healthcheck.staff.v2.data.V2Task
import com.healthcheck.staff.v2.data.V2TaskCommandResult
import com.healthcheck.staff.v2.data.V2TaskExecutions
import com.healthcheck.staff.v2.data.V2TaskGuard
import com.healthcheck.staff.v2.data.V2Visit
import java.util.UUID
import retrofit2.Response

/**
 * 正式 Retrofit Repository（工作人員 App）。
 * - 沒有可信認證（[V2AuthProvider] 回 null）時，所有方法都拋 [V2Error.AuthUnavailable]，不建立連線。
 * - 已實作並使用的端點（場次、檢查定義、站點、offering）依實際契約呼叫。
 * - P1–P4（Plan-Store）依實際契約實作；[planStoreEnabled] 為 false（A1 預設，A2 前）時拋 [V2Error.NotEnabled]，不送請求。
 * - Visit／Task 讀取後端已實作但 App 尚未啟用：拋 [V2Error.NotEnabled]。
 * - V2.1 待完成（報到、排入、中止、名冊）：拋 [V2Error.NotImplemented]，不送請求、不假裝成功、不改用 Demo 資料。
 */
class RemoteStaffV2Repository(
    private val auth: V2AuthProvider,
    private val planStoreEnabled: Boolean = false,
    private val idempotencyKey: () -> String = { UUID.randomUUID().toString() },
    api: () -> StaffV2Api,
) : StaffV2Repository {
    private val api by lazy(api)
    private val versions = mutableMapOf<String, String>()

    private fun header(): String = auth.authorizationHeader() ?: throw V2Error.AuthUnavailable()
    private fun planned(endpoint: String): Nothing { header(); throw V2Error.NotImplemented(endpoint) }
    private fun notEnabled(endpoint: String): Nothing { header(); throw V2Error.NotEnabled(endpoint) }
    private fun planStore(endpoint: String): String = if (planStoreEnabled) header() else notEnabled(endpoint)
    private suspend fun versionOf(h: String, sessionId: String): String =
        versions[sessionId] ?: v2Call { api.getSession(h, sessionId) }.versionCode.also { versions[sessionId] = it }

    /** 契約驗證失敗（Gson 反序列化時拋出）一律視為回應格式錯誤，不採用該回應。 */
    private suspend fun <T> checked(block: suspend () -> Response<T>): T = try {
        v2Call(block)
    } catch (e: V2Error) {
        throw e
    } catch (e: RuntimeException) {
        throw V2Error.InvalidResponse()
    }

    override suspend fun listSessions(): List<V2Session> {
        val h = header()
        return v2Call { api.listSessions(h) }.items.onEach { versions[it.sessionId] = it.versionCode }
    }

    override suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition> {
        val h = header()
        return v2Call { api.examDefinitions(h, versionOf(h, sessionId)) }.items
    }

    override suspend fun listCheckpoints(sessionId: String): List<V2Checkpoint> {
        val h = header()
        return v2Call { api.checkpoints(h, versionOf(h, sessionId)) }.items
            .map { V2Checkpoint(it.checkpointId, it.checkpointCode, it.checkpointName, it.location?.locationName) }
    }

    override suspend fun listOfferings(sessionId: String): List<V2Offering> {
        val h = header()
        return v2Call { api.offerings(h, versionOf(h, sessionId)) }.items
    }

    override suspend fun listPatients(): List<DemoPatient> = planned("#11 受檢者名冊")
    override suspend fun listVisits(sessionId: String): List<V2Visit> = notEnabled("C02 GET /api/v2/sessions/{sessionId}/visits")
    override suspend fun listTasks(visitId: String): List<V2Task> = notEnabled("C04 GET /api/v2/visits/{visitId}/tasks")
    override suspend fun listExecutions(taskId: String): List<V2Execution> = notEnabled("P4 GET /api/v2/tasks/{taskId}/executions（站點流程格式）")

    override suspend fun planState(sessionId: String): V2PlanState {
        val h = planStore("P1 GET /api/v2/sessions/{sessionId}/plan-state")
        requireId(sessionId)
        return checked { api.planState(h, sessionId) }.requireSession(sessionId)
    }

    override suspend fun taskExecutions(taskId: String): V2TaskExecutions {
        val h = planStore("P4 GET /api/v2/tasks/{taskId}/executions")
        requireId(taskId)
        return checked { api.listExecutions(h, taskId) }.requireTask(taskId)
    }

    override suspend fun startTask(sessionId: String, taskId: String, guard: V2TaskGuard?): V2TaskCommandResult =
        command("P2 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start", sessionId, taskId, guard) { h, key, rev, version, token, cookie ->
            api.startTask(h, sessionId, taskId, key, rev, version, token, cookie)
        }

    override suspend fun completeTask(sessionId: String, taskId: String, guard: V2TaskGuard?): V2TaskCommandResult =
        command("P3 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete", sessionId, taskId, guard) { h, key, rev, version, token, cookie ->
            api.completeTask(h, sessionId, taskId, key, rev, version, token, cookie)
        }

    /** P2／P3：先驗證參數（不合法就不送），再取 CSRF token 與 cookie，最後送出無本文的命令。 */
    private suspend fun command(
        endpoint: String, sessionId: String, taskId: String, guard: V2TaskGuard?,
        send: suspend (String, String, String, String?, String, String) -> Response<V2TaskCommandResult>,
    ): V2TaskCommandResult {
        val h = planStore(endpoint)
        requireId(sessionId); requireId(taskId)
        if (guard == null || guard.stateRev < 0) throw V2Error.Invalid()
        if (guard.planVersion != null && !PLAN_STORE_VERSION.matches(guard.planVersion)) throw V2Error.Invalid()
        val key = idempotencyKey()
        if (!PLAN_STORE_KEY.matches(key)) throw V2Error.Invalid()
        val csrfResponse = try { api.planStoreCsrf(h) } catch (e: java.io.IOException) { throw V2Error.Offline() } catch (e: RuntimeException) { throw V2Error.InvalidResponse() }
        val token = checked { csrfResponse }
        val cookie = planStoreCsrfCookie(csrfResponse.headers().values("Set-Cookie")) ?: throw V2Error.InvalidResponse()
        return checked { send(h, key, guard.stateRev.toString(), guard.planVersion, token.token, cookie) }.requireTarget(sessionId, taskId)
    }

    private fun requireId(value: String) { if (!PLAN_STORE_ID.matches(value)) throw V2Error.Invalid() }

    override suspend fun checkIn(visitId: String): V2Visit = planned("M4 POST /api/v2/visits/{visitId}/check-in")
    override suspend fun queueTask(taskId: String, offeringId: String): V2Execution = planned("D04 POST /api/v2/tasks/{taskId}/executions")
    override suspend fun abortExecution(executionId: String, reason: String): V2Execution = planned("D08 POST /api/v2/executions/{executionId}/abort")
}
