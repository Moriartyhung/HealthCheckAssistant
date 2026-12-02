package com.healthcheck.patient.v2

import com.healthcheck.patient.v2.data.V2Collection
import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.V2TaskExecutions
import com.healthcheck.patient.v2.data.V2ExamDefinition
import com.healthcheck.patient.v2.data.V2Session
import com.healthcheck.patient.v2.data.V2SessionPage
import com.healthcheck.patient.v2.data.V2Task
import com.healthcheck.patient.v2.data.V2Visit
import com.healthcheck.patient.v2.data.remote.NoTrustedV2Auth
import com.healthcheck.patient.v2.data.remote.PatientV2Api
import com.healthcheck.patient.v2.data.remote.RemotePatientV2Repository
import com.healthcheck.patient.v2.data.remote.V2VisitPage
import com.healthcheck.patient.v2.data.remote.V2TaskPage

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.Response

class RemotePatientV2RepositoryTest {
    private class FakeApi(private val sessions: suspend () -> Response<V2SessionPage>) : PatientV2Api {
        var calls = 0
        override suspend fun listSessions(authorization: String, page: Int, size: Int): Response<V2SessionPage> { calls++; return sessions() }
        override suspend fun getSession(authorization: String, sessionId: String): Response<V2Session> { calls++; throw AssertionError("not used") }
        override suspend fun examDefinitions(authorization: String, versionCode: String): Response<V2Collection<V2ExamDefinition>> { calls++; throw AssertionError("not used") }
        override suspend fun listVisits(authorization: String, sessionId: String, page: Int, size: Int): Response<V2VisitPage> { calls++; throw AssertionError("planned endpoint must not be called") }
        override suspend fun listTasks(authorization: String, visitId: String, page: Int, size: Int): Response<V2TaskPage> { calls++; throw AssertionError("planned endpoint must not be called") }
        override suspend fun listExecutions(authorization: String, taskId: String): Response<V2TaskExecutions> { calls++; throw AssertionError("planned endpoint must not be called") }
    }

    private inline fun <reified E : V2Error> expect(noinline block: suspend () -> Unit): E = runBlocking {
        try { block(); fail("expected ${E::class.simpleName}"); throw AssertionError() } catch (e: V2Error) {
            assertTrue("got ${e::class.simpleName}", e is E); e as E
        }
    }

    @Test fun withoutTrustedAuthNothingConnectsAndNothingFallsBackToDemo() {
        var built = false
        val repo = RemotePatientV2Repository(NoTrustedV2Auth) { built = true; FakeApi { throw AssertionError() } }
        expect<V2Error.AuthUnavailable> { repo.listSessions() }
        expect<V2Error.AuthUnavailable> { repo.findVisits("P") }
        expect<V2Error.AuthUnavailable> { repo.listTasks("1") }
        expect<V2Error.AuthUnavailable> { repo.findVisits("P") }
        expect<V2Error.AuthUnavailable> { repo.listPatients() }
        assertEquals(false, built)
    }

    @Test fun notEnabledAndPendingEndpointsAreRejectedBeforeAnyRequest() {
        val api = FakeApi { throw AssertionError() }
        val repo = RemotePatientV2Repository({ "Bearer test-only" }) { api }
        // 後端已實作、App 尚未啟用（A1 預設）
        expect<V2Error.NotEnabled> { repo.findVisits("P") }
        expect<V2Error.NotEnabled> { repo.listTasks("1") }
        expect<V2Error.NotEnabled> { repo.listExecutions("1") }
        expect<V2Error.NotEnabled> { repo.taskExecutions("1") }
        // V2.1 待完成（未取消）
        expect<V2Error.NotImplemented> { repo.listPatients() }
        assertEquals(0, api.calls)
    }

    @Test fun taskExecutionsWithoutTrustedAuthNeverConnects() {
        var built = false
        val repo = RemotePatientV2Repository(NoTrustedV2Auth, planStoreEnabled = true) { built = true; FakeApi { throw AssertionError() } }
        expect<V2Error.AuthUnavailable> { repo.taskExecutions("1") }
        assertEquals(false, built)
    }

    @Test fun implementedEndpointMapsHttpAndNetworkFailures() {
        fun repoReturning(response: suspend () -> Response<V2SessionPage>) = RemotePatientV2Repository({ "Bearer test-only" }) { FakeApi(response) }
        val body = { status: Int -> Response.error<V2SessionPage>(status, """{"code":"STALE_ROW_VERSION","message":"ORA-1 secret"}""".toResponseBody("application/json".toMediaType())) }
        expect<V2Error.Forbidden> { repoReturning { body(403) }.listSessions() }
        expect<V2Error.NotFound> { repoReturning { body(404) }.listSessions() }
        val conflict = expect<V2Error.Conflict> { repoReturning { body(409) }.listSessions() }
        assertEquals("STALE_ROW_VERSION", conflict.code)
        assertTrue(!conflict.userMessage.contains("ORA"))
        expect<V2Error.Unprocessable> { repoReturning { body(422) }.listSessions() }
        expect<V2Error.Server> { repoReturning { body(500) }.listSessions() }
        expect<V2Error.Offline> { repoReturning { throw IOException("down") }.listSessions() }
        assertEquals(emptyList<V2Session>(), runBlocking { repoReturning { Response.success(V2SessionPage(emptyList(), 0, 0, 20)) }.listSessions() })
    }

    @Test fun errorMappingCoversEveryStatus() {
        assertTrue(V2Error.fromStatus(400) is V2Error.Invalid)
        assertTrue(V2Error.fromStatus(401) is V2Error.Unauthenticated)
        assertTrue(V2Error.fromStatus(503) is V2Error.Server)
        assertTrue(V2Error.from(IOException()) is V2Error.Offline)
        assertTrue(V2Error.from(IllegalStateException()) is V2Error.Server)
    }
}
