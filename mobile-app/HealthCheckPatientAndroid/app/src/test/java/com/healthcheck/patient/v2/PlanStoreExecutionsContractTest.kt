package com.healthcheck.patient.v2

import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.remote.PatientV2Api
import com.healthcheck.patient.v2.data.remote.RemotePatientV2Repository
import com.healthcheck.patient.v2.data.remote.V2ApiFactory
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** P4 實際契約（對照後端 OraclePlanStoreApiService.TaskExecutionsResponse）：路徑、方法、格式驗證與錯誤對應。只連本機 MockWebServer。 */
class PlanStoreExecutionsContractTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() { server.shutdown() }

    private fun repo(enabled: Boolean = true) = RemotePatientV2Repository({ "Basic dGVzdDp0ZXN0" }, planStoreEnabled = enabled) {
        V2ApiFactory.create(server.url("/").toString(), PatientV2Api::class.java)
    }
    private fun json(body: String, status: Int = 200) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)
    private val slot = """{"taskId":"701","offeringId":"21","startSec":0,"endSec":600}"""
    private val done = """{"taskId":"701","status":"COMPLETED","planVersion":"v-1","plannedSlot":$slot,"startedSec":10,"completedSec":500}"""
    private val running = """{"taskId":"701","status":"IN_PROGRESS","planVersion":"v-2","plannedSlot":null,"startedSec":700,"completedSec":null}"""
    private fun body(executions: String, status: String = "IN_PROGRESS") =
        """{"taskId":"701","sessionId":"904400501","revision":9,"status":"$status","executions":[$executions]}"""

    private inline fun <reified E : V2Error> expect(noinline block: suspend () -> Unit): E = runBlocking {
        try { block(); fail("expected ${E::class.simpleName}"); throw AssertionError() } catch (e: V2Error) {
            assertTrue("got ${e::class.simpleName}", e is E); e as E
        }
    }

    @Test fun readsTheRealPathAndFormat() = runBlocking {
        server.enqueue(json(body("$done,$running")))
        val result = repo().taskExecutions("701")
        assertEquals(9L, result.revision)
        assertEquals(listOf("COMPLETED", "IN_PROGRESS"), result.executions.map { it.status })
        assertEquals(null, result.executions[1].completedSec)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v2/tasks/701/executions", request.path)
    }

    @Test fun refusesMalformedOrForeignResponses() {
        for (bad in listOf(
            body(done).replace("\"revision\":9", "\"revision\":\"9\""),
            body(done).replace("\"taskId\":\"701\",\"sessionId\"", "\"taskId\":701,\"sessionId\""),
            body(done.replace("\"startedSec\":10", "\"startedSec\":-1")),
            body(done.replace("\"701\"", "\"702\"")),
        )) {
            server.enqueue(json(bad))
            expect<V2Error.InvalidResponse> { repo().taskExecutions("701") }
        }
    }

    @Test fun mapsHttpFailuresAndSendsNothingWhenDisabledOrInvalid() {
        server.enqueue(json("""{"code":"TASK_NOT_FOUND"}""", 404))
        expect<V2Error.NotFound> { repo().taskExecutions("701") }
        val before = server.requestCount
        expect<V2Error.NotEnabled> { repo(enabled = false).taskExecutions("701") }
        expect<V2Error.Invalid> { repo().taskExecutions("07") }
        assertEquals(before, server.requestCount)
    }
}
