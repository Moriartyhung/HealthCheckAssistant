package com.healthcheck.staff.integrated

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class IntegratedDemoClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: IntegratedDemoClient

    @Before fun start() {
        server = MockWebServer().apply { start() }
        client = IntegratedDemoClient(server.url("/").toString())
    }

    @After fun stop() = server.shutdown()

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun expect(code: String?, status: Int, block: suspend () -> Unit) = runBlocking {
        try { block(); fail("expected $code") } catch (e: IntegratedDemoException) {
            assertEquals(status, e.status); assertEquals(code, e.code)
        }
    }

    private val patient = """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED","epochAt":"2099-01-02T00:00:00+08:00",
        "status":"ACTIVE","errorCode":null,"planVersion":"SYN-1","guidanceAvailable":true,"patientId":"P042",
        "patientName":"合成受檢者 042","completedCount":1,"totalCount":6,
        "next":{"patientId":"P042","taskId":"2411","occurrenceNo":1,"offeringId":"404","examId":"E003","examName":"身高體重",
        "stationId":"S005","stationName":"合成身高體重站","startSec":105,"endSec":285},
        "exams":[{"taskId":"2410","examId":"E001","examName":"抽血","state":"COMPLETED","stationId":"S001",
        "stationName":"合成抽血站 A","startSec":0,"endSec":420,"completedSec":420}],
        "declinedOptional":[{"taskId":"2419","examId":"E010","examName":"骨密度"}],"solverStatus":"FEASIBLE","javaValidation":"PASSED"}"""

    private fun login(token: String = "tok-1", role: String = "STAFF") =
        json("""{"tokenType":"Bearer","accessToken":"$token","expiresAt":"2099-01-02T08:00:00Z","role":"$role","subject":"synthetic-staff"}""")

    @Test fun signsInWithOneClickThenReadsTheSelectedVisitWithAndroidHeaderAndNoOrigin() = runBlocking {
        server.enqueue(login())
        server.enqueue(json(patient))
        val view = client.patient("P042")
        val signIn = server.takeRequest()
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/login", signIn.path)
        assertEquals("""{"role":"STAFF"}""", signIn.body.readUtf8())
        assertEquals("synthetic", signIn.getHeader("X-HC-Demo-Login"))
        assertNull(signIn.getHeader("Origin"))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/patients/P042", request.path)
        assertEquals("Bearer tok-1", request.getHeader("Authorization"))
        assertEquals("Bearer tok-1", client.authorizationHeader())
        assertEquals("android-synthetic", request.getHeader("X-HC-Demo-Client"))
        assertNull(request.getHeader("Origin"))
        assertEquals("S005", view.next?.stationId)
        assertEquals("骨密度", view.declinedOptional?.single()?.examName)
        assertEquals("00:01:45", clock(view.epochAt, view.next?.startSec))
    }

    @Test fun refusesAResponseForAnotherVisitOrNonSyntheticData() {
        server.enqueue(login())
        server.enqueue(json(patient))
        expect("INVALID_RESPONSE", 0) { client.patient("P043") }
        server.enqueue(json(patient.replace("\"SYNTHETIC\"", "\"FORMAL\"")))
        expect("INVALID_RESPONSE", 0) { client.patient("P042") }
        expect("INVALID_INPUT", 0) { client.patient("P042/../P001") }
        assertEquals(3, server.requestCount)
    }

    @Test fun commandsFetchACsrfTokenAndReturnItWithItsCookieAndAnEmptyBody() = runBlocking {
        server.enqueue(json("""{"token":"tok-1"}""").addHeader("Set-Cookie",
            "HC_V2_SCHEDULER_CSRF=cookie-1; Path=/api/v2/scheduler-demo; HttpOnly; SameSite=Strict"))
        server.enqueue(json("""{"success":true,"message":"展示檢查完成狀態已更新"}"""))
        assertTrue(client.complete("c0de-1", "P042", "S005", "SYN-1").success)
        assertEquals("/api/v2/scheduler-demo/csrf", server.takeRequest().path)
        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/ws2", post.path)
        assertEquals("tok-1", post.getHeader("X-HC-SCHEDULER-CSRF"))
        assertTrue(post.getHeader("Cookie")!!.contains("HC_V2_SCHEDULER_CSRF=cookie-1"))
        assertEquals("c0de-1", post.getHeader("X-HC-Demo-Code"))
        assertEquals("SYN-1", post.getHeader("X-HC-Demo-Plan-Version"))
        assertEquals(0L, post.bodySize)
        assertNull(post.getHeader("Origin"))
    }

    @Test fun refusesALoginReplyForAnotherRole() {
        server.enqueue(login(role = "ADMIN"))
        expect("INVALID_RESPONSE", 0) { client.directory() }
        assertNull(client.authorizationHeader())
    }

    @Test fun logsInAgainOnceWhenTheTokenHasExpired() = runBlocking {
        server.enqueue(login("tok-old"))
        server.enqueue(json("""{"code":"UNAUTHENTICATED","message":"x"}""", 401))
        server.enqueue(login("tok-new"))
        server.enqueue(json(patient))
        assertEquals("P042", client.patient("P042").patientId)
        assertEquals("Bearer tok-new", client.authorizationHeader())
    }

    @Test fun mapsAuthenticationConflictsAndOfflineErrors() {
        server.enqueue(login())
        server.enqueue(json("""{"code":"UNAUTHENTICATED","message":"x"}""", 401))
        server.enqueue(json("""{"code":"UNAUTHENTICATED","message":"x"}""", 401))
        expect("UNAUTHENTICATED", 401) { client.directory() }
        assertEquals("登入已逾時，請重新登入", IntegratedDemoException(401, "UNAUTHENTICATED").text)
        assertEquals("排程已更新，請重新查詢後再操作", IntegratedDemoException(409, "STALE_PLAN").text)
        server.shutdown()
        expect("OFFLINE", 0) { client.directory() }
    }

    @Test fun guidanceIsHiddenUnlessTheVerifiedPlanIsActive() {
        assertTrue(guidance("ACTIVE", true, null).showSchedule)
        assertFalse(guidance("ACTIVE", false, null).showSchedule)
        assertFalse(guidance("REPLANNING", false, null).showSchedule)
        val failed = guidance("REPLAN_FAILED", false, "SOLVER_TIMEOUT")
        assertFalse(failed.showSchedule)
        assertTrue(failed.message.contains("SOLVER_TIMEOUT"))
        assertFalse(guidance("ACTIVE", true, null, done = true).showSchedule)
        assertEquals("FEASIBLE（可行解，未證明最佳）", solverLabel("FEASIBLE"))
    }
}
