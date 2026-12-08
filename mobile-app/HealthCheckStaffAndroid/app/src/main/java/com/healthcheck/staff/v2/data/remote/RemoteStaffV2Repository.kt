package com.healthcheck.staff.v2.data.remote

import com.healthcheck.staff.v2.data.DemoPatient
import com.healthcheck.staff.v2.data.StaffV2Repository
import com.healthcheck.staff.v2.data.V2Checkpoint
import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2Execution
import com.healthcheck.staff.v2.data.V2ExamDefinition
import com.healthcheck.staff.v2.data.V2Offering
import com.healthcheck.staff.v2.data.V2PlanActivation
import com.healthcheck.staff.v2.data.V2PlanState
import com.healthcheck.staff.v2.data.V2ReplanCandidate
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
 * - P1–P4（Plan-Store）依實際契約實作；[planStoreEnabled] 為 false（預設）時拋 [V2Error.NotEnabled]，不送請求。
 *   後端在 Plan-Store 模式（A2 起本機展示、或 Oracle 測試）才有這些路徑，由呼叫端開啟（V2.1 M1 的整合展示站點作業）。
 * - P5／P6（V2.1 M1）：只在本機展示模式的後端存在；同樣受 [planStoreEnabled] 把關，需要寫入帳號。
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
        startTask(sessionId, taskId, guard, idempotencyKey())

    override suspend fun completeTask(sessionId: String, taskId: String, guard: V2TaskGuard?): V2TaskCommandResult =
        completeTask(sessionId, taskId, guard, idempotencyKey())

    /** V2.1 M1：指定冪等鍵；網路中斷後重送要沿用同一個鍵，伺服器才會回 REPLAYED 而不是重複記錄。 */
    suspend fun startTask(sessionId: String, taskId: String, guard: V2TaskGuard?, key: String): V2TaskCommandResult =
        command("P2 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start", sessionId, taskId, guard, key) { h, k, rev, version, token, cookie ->
            api.startTask(h, sessionId, taskId, k, rev, version, token, cookie)
        }

    suspend fun completeTask(sessionId: String, taskId: String, guard: V2TaskGuard?, key: String): V2TaskCommandResult =
        command("P3 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete", sessionId, taskId, guard, key) { h, k, rev, version, token, cookie ->
            api.completeTask(h, sessionId, taskId, k, rev, version, token, cookie)
        }

    /** P5：伺服器產生重排候選（不套用）。stateRev 取自最近一次 P1。 */
    suspend fun replan(sessionId: String, stateRev: Long): V2ReplanCandidate {
        val h = planStore("P5 POST /api/v2/sessions/{sessionId}/replans")
        requireId(sessionId)
        if (stateRev < 0) throw V2Error.Invalid()
        val (token, cookie) = csrf(h)
        return checked { api.replan(h, sessionId, stateRev.toString(), token, cookie) }.requireSession(sessionId)
    }

    /** P6：套用 P5 產生、仍然有效的候選。 */
    suspend fun activatePlan(sessionId: String, version: String, stateRev: Long): V2PlanActivation {
        val h = planStore("P6 POST /api/v2/sessions/{sessionId}/plans/{version}/activate")
        requireId(sessionId)
        if (stateRev < 0 || !PLAN_STORE_VERSION.matches(version)) throw V2Error.Invalid()
        val (token, cookie) = csrf(h)
        return checked { api.activatePlan(h, sessionId, version, stateRev.toString(), token, cookie) }.requireTarget(sessionId, version)
    }

    /** CSRF token 與 cookie（App 沒有 CookieJar，cookie 以 Cookie 標頭送回）。 */
    private suspend fun csrf(h: String): Pair<String, String> {
        val response = try { api.planStoreCsrf(h) } catch (e: java.io.IOException) { throw V2Error.Offline() } catch (e: RuntimeException) { throw V2Error.InvalidResponse() }
        val token = checked { response }
        val cookie = planStoreCsrfCookie(response.headers().values("Set-Cookie")) ?: throw V2Error.InvalidResponse()
        return token.token to cookie
    }

    /** P2／P3：先驗證參數（不合法就不送），再取 CSRF token 與 cookie，最後送出無本文的命令。 */
    private suspend fun command(
        endpoint: String, sessionId: String, taskId: String, guard: V2TaskGuard?, key: String,
        send: suspend (String, String, String, String?, String, String) -> Response<V2TaskCommandResult>,
    ): V2TaskCommandResult {
        val h = planStore(endpoint)
        requireId(sessionId); requireId(taskId)
        if (guard == null || guard.stateRev < 0) throw V2Error.Invalid()
        if (guard.planVersion != null && !PLAN_STORE_VERSION.matches(guard.planVersion)) throw V2Error.Invalid()
        if (!PLAN_STORE_KEY.matches(key)) throw V2Error.Invalid()
        val (token, cookie) = csrf(h)
        return checked { send(h, key, guard.stateRev.toString(), guard.planVersion, token, cookie) }.requireTarget(sessionId, taskId)
    }

    private fun requireId(value: String) { if (!PLAN_STORE_ID.matches(value)) throw V2Error.Invalid() }

    override suspend fun checkIn(visitId: String): V2Visit = planned("M4 POST /api/v2/visits/{visitId}/check-in")
    override suspend fun queueTask(taskId: String, offeringId: String): V2Execution = planned("D04 POST /api/v2/tasks/{taskId}/executions")
    override suspend fun abortExecution(executionId: String, reason: String): V2Execution = planned("D08 POST /api/v2/executions/{executionId}/abort")
}
