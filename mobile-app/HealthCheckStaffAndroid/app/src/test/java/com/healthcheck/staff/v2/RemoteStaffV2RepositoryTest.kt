package com.healthcheck.staff.v2

import com.healthcheck.staff.v2.data.V2Collection
import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2Execution
import com.healthcheck.staff.v2.data.V2ExamDefinition
import com.healthcheck.staff.v2.data.V2Offering
import com.healthcheck.staff.v2.data.V2PlanState
import com.healthcheck.staff.v2.data.V2TaskCommandResult
import com.healthcheck.staff.v2.data.V2TaskExecutions
import com.healthcheck.staff.v2.data.V2TaskGuard
import com.healthcheck.staff.v2.data.V2Readiness
import com.healthcheck.staff.v2.data.V2Session
import com.healthcheck.staff.v2.data.V2SessionPage
import com.healthcheck.staff.v2.data.V2Task
import com.healthcheck.staff.v2.data.V2Visit
import com.healthcheck.staff.v2.data.remote.AbortRequest
import com.healthcheck.staff.v2.data.remote.CheckpointDto
import com.healthcheck.staff.v2.data.remote.CommandRequest
import com.healthcheck.staff.v2.data.remote.LocationDto
import com.healthcheck.staff.v2.data.remote.NoTrustedV2Auth
import com.healthcheck.staff.v2.data.remote.QueueRequest
import com.healthcheck.staff.v2.data.remote.RemoteStaffV2Repository
import com.healthcheck.staff.v2.data.remote.StaffV2Api
import com.healthcheck.staff.v2.data.remote.V2VisitPage
import com.healthcheck.staff.v2.data.remote.V2TaskPage
import com.healthcheck.staff.v2.data.remote.V2CsrfToken
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.Response

class RemoteStaffV2RepositoryTest {
    private val session = V2Session("9007199254740993", "FIXTURE", "99", "FIXTURE-RULESET", "LIVE", "DRAFT", null, null, "Asia/Taipei", null, "0", "0", null,
        V2Readiness("9007199254740993", "DRAFT", "0", "0", null, "2026-10-23T08:00:00+08:00", false, false, false, false, false, emptyList(), "PARTIALLY_EVALUATED"))

    private class FakeApi(private val sessions: suspend () -> Response<V2SessionPage>, private val session: V2Session) : StaffV2Api {
        var calls = 0
        var plannedCalls = 0
        private fun planned(): Nothing { plannedCalls++; throw AssertionError("planned endpoint must not be called") }
        override suspend fun listSessions(authorization: String, page: Int, size: Int): Response<V2SessionPage> { calls++; return sessions() }
        override suspend fun getSession(authorization: String, sessionId: String): Response<V2Session> { calls++; return Response.success(session) }
        override suspend fun examDefinitions(authorization: String, versionCode: String): Response<V2Collection<V2ExamDefinition>> { calls++; return Response.success(V2Collection(versionCode, "DRAFT", true, emptyList(), 0)) }
        override suspend fun checkpoints(authorization: String, versionCode: String): Response<V2Collection<CheckpointDto>> {
            calls++; return Response.success(V2Collection(versionCode, "DRAFT", true, listOf(CheckpointDto("11", "101", "一樓櫃檯", LocationDto("本館")), CheckpointDto("12", "999", "未知", null)), 2))
        }
        override suspend fun offerings(authorization: String, versionCode: String): Response<V2Collection<V2Offering>> { calls++; return Response.success(V2Collection(versionCode, "DRAFT", true, emptyList(), 0)) }
        override suspend fun listVisits(authorization: String, sessionId: String, page: Int, size: Int): Response<V2VisitPage> = planned()
        override suspend fun listTasks(authorization: String, visitId: String, page: Int, size: Int): Response<V2TaskPage> = planned()
        override suspend fun planState(authorization: String, sessionId: String): Response<V2PlanState> = planned()
        override suspend fun listExecutions(authorization: String, taskId: String): Response<V2TaskExecutions> = planned()
        override suspend fun planStoreCsrf(authorization: String): Response<V2CsrfToken> = planned()
        override suspend fun startTask(authorization: String, sessionId: String, taskId: String, idempotencyKey: String, stateRev: String, planVersion: String?, csrfToken: String, csrfCookie: String): Response<V2TaskCommandResult> = planned()
        override suspend fun completeTask(authorization: String, sessionId: String, taskId: String, idempotencyKey: String, stateRev: String, planVersion: String?, csrfToken: String, csrfCookie: String): Response<V2TaskCommandResult> = planned()
        override suspend fun replan(authorization: String, sessionId: String, stateRev: String, csrfToken: String, csrfCookie: String): Response<com.healthcheck.staff.v2.data.V2ReplanCandidate> = planned()
        override suspend fun activatePlan(authorization: String, sessionId: String, version: String, stateRev: String, csrfToken: String, csrfCookie: String): Response<com.healthcheck.staff.v2.data.V2PlanActivation> = planned()
        override suspend fun checkIn(authorization: String, visitId: String, body: CommandRequest): Response<V2Visit> = planned()
        override suspend fun queueTask(authorization: String, taskId: String, body: QueueRequest): Response<V2Execution> = planned()
        override suspend fun abort(authorization: String, executionId: String, body: AbortRequest): Response<V2Execution> = planned()
    }

    private inline fun <reified E : V2Error> expect(noinline block: suspend () -> Unit): E = runBlocking {
        try { block(); fail("expected ${E::class.simpleName}"); throw AssertionError() } catch (e: V2Error) {
            assertTrue("got ${e::class.simpleName}", e is E); e as E
        }
    }

    @Test fun withoutTrustedAuthNothingConnects() {
        var built = false
        val repo = RemoteStaffV2Repository(NoTrustedV2Auth) { built = true; FakeApi({ throw AssertionError() }, session) }
        expect<V2Error.AuthUnavailable> { repo.listSessions() }
        expect<V2Error.AuthUnavailable> { repo.listVisits("1") }
        expect<V2Error.AuthUnavailable> { repo.listTasks("1") }
        expect<V2Error.AuthUnavailable> { repo.queueTask("1", "2") }
        expect<V2Error.AuthUnavailable> { repo.completeTask("1", "2", V2TaskGuard(3, null)) }
        expect<V2Error.AuthUnavailable> { repo.planState("1") }
        assertEquals(false, built)
    }

    @Test fun notEnabledAndPendingEndpointsAreRejectedBeforeAnyRequest() {
        val api = FakeApi({ throw AssertionError() }, session)
        val repo = RemoteStaffV2Repository({ "Bearer test-only" }) { api }
        // 後端已實作、App 尚未啟用（A1 預設）
        expect<V2Error.NotEnabled> { repo.listVisits("1") }
        expect<V2Error.NotEnabled> { repo.listTasks("1") }
        expect<V2Error.NotEnabled> { repo.listExecutions("1") }
        expect<V2Error.NotEnabled> { repo.planState("1") }
        expect<V2Error.NotEnabled> { repo.taskExecutions("1") }
        expect<V2Error.NotEnabled> { repo.startTask("1", "2", V2TaskGuard(3, null)) }
        expect<V2Error.NotEnabled> { repo.completeTask("1", "2", V2TaskGuard(3, null)) }
        // V2.1 待完成（後端尚未實作，未取消）
        expect<V2Error.NotImplemented> { repo.listPatients() }
        expect<V2Error.NotImplemented> { repo.checkIn("1") }
        expect<V2Error.NotImplemented> { repo.queueTask("1", "2") }
        expect<V2Error.NotImplemented> { repo.abortExecution("1", "x") }
        assertEquals(0, api.plannedCalls)
        assertEquals(0, api.calls)
    }

    @Test fun implementedEndpointsFollowTheRealContract() = runBlocking {
        val api = FakeApi({ Response.success(V2SessionPage(listOf(session), 1, 0, 20)) }, session)
        val repo = RemoteStaffV2Repository({ "Bearer test-only" }) { api }
        assertEquals(listOf("FIXTURE"), repo.listSessions().map { it.sessionCode })
        val checkpoints = repo.listCheckpoints(session.sessionId)
        assertEquals("本館", checkpoints[0].locationName)
        assertEquals(null, checkpoints[1].locationName)
        assertEquals(emptyList<V2Offering>(), repo.listOfferings(session.sessionId))
    }

    @Test fun httpAndNetworkFailuresMapToV2Errors() {
        fun repoReturning(response: suspend () -> Response<V2SessionPage>) = RemoteStaffV2Repository({ "Bearer test-only" }) { FakeApi(response, session) }
        val body = { status: Int -> Response.error<V2SessionPage>(status, """{"code":"SESSION_NOT_OPEN"}""".toResponseBody("application/json".toMediaType())) }
        expect<V2Error.Unauthenticated> { repoReturning { body(401) }.listSessions() }
        expect<V2Error.Forbidden> { repoReturning { body(403) }.listSessions() }
        assertEquals("SESSION_NOT_OPEN", expect<V2Error.Conflict> { repoReturning { body(409) }.listSessions() }.code)
        expect<V2Error.Unprocessable> { repoReturning { body(422) }.listSessions() }
        expect<V2Error.Server> { repoReturning { body(500) }.listSessions() }
        expect<V2Error.Offline> { repoReturning { throw IOException("down") }.listSessions() }
    }
}
