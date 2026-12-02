package com.healthcheck.staff.v2

import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2TaskGuard
import com.healthcheck.staff.v2.data.remote.RemoteStaffV2Repository
import com.healthcheck.staff.v2.data.remote.StaffV2Api
import com.healthcheck.staff.v2.data.remote.V2ApiFactory
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * P1–P4 實際契約（對照後端 OraclePlanStoreApiController／OraclePlanStoreApiService）：
 * 路徑、方法、無本文命令、標頭、CSRF cookie、回應驗證與錯誤對應。只連到本機 MockWebServer。
 */
class PlanStoreContractTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() { server.shutdown() }

    private fun repo(enabled: Boolean = true, key: String = "key-0001") =
        RemoteStaffV2Repository({ "Basic dGVzdDp0ZXN0" }, planStoreEnabled = enabled, idempotencyKey = { key }) {
            V2ApiFactory.create(server.url("/").toString(), StaffV2Api::class.java)
        }
    private fun json(body: String, status: Int = 200) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)
    private val csrf get() = json("""{"headerName":"X-HC-V2-CSRF","token":"csrf-token-fixture"}""")
        .addHeader("Set-Cookie", "HC_V2_PLANSTORE_CSRF=cookie-fixture; Path=/api/v2; HttpOnly; SameSite=Strict")
    private val slot = """{"taskId":"701","offeringId":"21","startSec":0,"endSec":600}"""
    private val done = """{"taskId":"701","status":"COMPLETED","planVersion":"v-1","plannedSlot":$slot,"startedSec":10,"completedSec":500}"""
    private val planState = """{"sessionId":"904400501","revision":7,"epochAt":"2026-12-01T08:00:00+08:00",
        "active":{"version":"v-2","parentVersion":"v-1","runId":"run-1","solverStatus":"OPTIMAL","javaValidation":"PASSED","slots":[$slot]},
        "planBasis":2,"replanPending":false,"completed":[$done],"inProgress":[]}"""
    private val accepted = """{"sessionId":"904400501","taskId":"702","outcome":"APPLIED","revision":8,"actualSec":615}"""

    private inline fun <reified E : V2Error> expect(noinline block: suspend () -> Unit): E = runBlocking {
        try { block(); fail("expected ${E::class.simpleName}"); throw AssertionError() } catch (e: V2Error) {
            assertTrue("got ${e::class.simpleName}", e is E); e as E
        }
    }

    @Test fun planStateUsesTheRealPathAndKeepsTheContractFields() = runBlocking {
        server.enqueue(json(planState))
        val state = repo().planState("904400501")
        assertEquals(7L, state.revision)
        assertEquals("v-2", state.active?.version)
        assertEquals(500, state.completed.single().completedSec)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v2/sessions/904400501/plan-state", request.path)
        assertEquals("Basic dGVzdDp0ZXN0", request.getHeader("Authorization"))
    }

    @Test fun planStateAcceptsASessionWithoutStartTimeOrPlan() = runBlocking {
        server.enqueue(json("""{"sessionId":"904400501","revision":0,"epochAt":null,"active":null,"planBasis":0,"replanPending":false,"completed":[],"inProgress":[]}"""))
        val state = repo().planState("904400501")
        assertNull(state.epochAt)
        assertNull(state.active)
    }

    @Test fun malformedOrForeignResponsesAreRefused() {
        for (body in listOf(
            planState.replace("\"revision\":7", "\"revision\":\"7\""),
            planState.replace("\"sessionId\":\"904400501\"", "\"sessionId\":904400501"),
            planState.replace("\"replanPending\":false,", ""),
            planState.replace("\"sessionId\":\"904400501\"", "\"sessionId\":\"904400502\""),
        )) {
            server.enqueue(json(body))
            expect<V2Error.InvalidResponse> { repo().planState("904400501") }
        }
    }

    @Test fun taskExecutionsAreKeyedByTaskAndRefuseRowsOfAnotherTask() = runBlocking {
        server.enqueue(json("""{"taskId":"701","sessionId":"904400501","revision":7,"status":"COMPLETED","executions":[$done]}"""))
        assertEquals("COMPLETED", repo().taskExecutions("701").executions.single().status)
        assertEquals("/api/v2/tasks/701/executions", server.takeRequest().path)
        server.enqueue(json("""{"taskId":"701","sessionId":"904400501","revision":7,"status":"COMPLETED","executions":[${done.replace("\"701\"", "\"702\"")}]}"""))
        expect<V2Error.InvalidResponse> { repo().taskExecutions("701") }
        Unit
    }

    @Test fun startAndCompleteAreBodylessTaskKeyedPostsWithGuardCsrfAndCookie() = runBlocking {
        for (action in listOf("start", "complete")) {
            server.enqueue(csrf)
            server.enqueue(json(accepted))
            val result = if (action == "start") repo().startTask("904400501", "702", V2TaskGuard(7, "v-2"))
            else repo().completeTask("904400501", "702", V2TaskGuard(7, "v-2"))
            assertEquals(8L, result.revision)
            assertEquals(615, result.actualSec)
            val token = server.takeRequest()
            assertEquals("GET", token.method)
            assertEquals("/api/v2/plan-store/csrf", token.path)
            val command = server.takeRequest()
            assertEquals("POST", command.method)
            assertEquals("/api/v2/sessions/904400501/tasks/702/$action", command.path)
            assertEquals(0L, command.bodySize)
            assertEquals("key-0001", command.getHeader("Idempotency-Key"))
            assertEquals("7", command.getHeader("X-HC-State-Rev"))
            assertEquals("v-2", command.getHeader("X-HC-Plan-Version"))
            assertEquals("csrf-token-fixture", command.getHeader("X-HC-V2-CSRF"))
            assertEquals("HC_V2_PLANSTORE_CSRF=cookie-fixture", command.getHeader("Cookie"))
        }
    }

    @Test fun planVersionHeaderIsOmittedWhenTheCallerHasNone() = runBlocking {
        server.enqueue(csrf)
        server.enqueue(json(accepted))
        repo().startTask("904400501", "702", V2TaskGuard(7, null))
        server.takeRequest()
        assertNull(server.takeRequest().getHeader("X-HC-Plan-Version"))
    }

    @Test fun invalidCommandsAreRefusedBeforeAnyRequest() {
        expect<V2Error.Invalid> { repo().startTask("904400501", "702", null) }
        expect<V2Error.Invalid> { repo().startTask("904400501", "07", V2TaskGuard(7, null)) }
        expect<V2Error.Invalid> { repo().completeTask("904400501", "702", V2TaskGuard(-1, null)) }
        expect<V2Error.Invalid> { repo(key = "bad key").completeTask("904400501", "702", V2TaskGuard(7, null)) }
        assertEquals(0, server.requestCount)
    }

    @Test fun refusalsMapToV2ErrorsWithTheBackendCode() {
        for ((status, code) in listOf(409 to "STALE_PLAN", 409 to "ALREADY_STARTED", 409 to "NOT_STARTED", 409 to "IDEMPOTENCY_KEY_REUSED")) {
            server.enqueue(csrf)
            server.enqueue(json("""{"code":"$code","message":"x","requestId":"00000000-0000-4000-8000-000000000000","details":[]}""", status))
            assertEquals(code, expect<V2Error.Conflict> { repo().startTask("904400501", "702", V2TaskGuard(7, null)) }.code)
        }
        server.enqueue(csrf)
        server.enqueue(json("""{"code":"INVALID_TIME"}""", 422))
        assertEquals("INVALID_TIME", expect<V2Error.Unprocessable> { repo().completeTask("904400501", "702", V2TaskGuard(7, null)) }.code)
    }

    @Test fun aCommandIsNotSentWithoutTheCsrfCookieOrForAnotherTask() {
        server.enqueue(json("""{"headerName":"X-HC-V2-CSRF","token":"t"}"""))
        expect<V2Error.InvalidResponse> { repo().startTask("904400501", "702", V2TaskGuard(7, null)) }
        assertEquals(1, server.requestCount)
        server.enqueue(csrf)
        server.enqueue(json(accepted.replace("\"702\"", "\"703\"")))
        expect<V2Error.InvalidResponse> { repo().startTask("904400501", "702", V2TaskGuard(7, null)) }
    }

    @Test fun disabledPlanStoreSendsNothing() {
        expect<V2Error.NotEnabled> { repo(enabled = false).planState("904400501") }
        expect<V2Error.NotEnabled> { repo(enabled = false).startTask("904400501", "702", V2TaskGuard(7, null)) }
        assertEquals(0, server.requestCount)
    }
}
