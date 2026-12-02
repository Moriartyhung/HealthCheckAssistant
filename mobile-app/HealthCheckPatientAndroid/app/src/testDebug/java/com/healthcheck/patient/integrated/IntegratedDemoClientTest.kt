package com.healthcheck.patient.integrated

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
        client = IntegratedDemoClient(server.url("/").toString(), "P042", "shared-demo-pass")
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

    @Test fun readsOnlyTheLoggedInPatientsOwnVisitWithAndroidHeaderAndNoOrigin() = runBlocking {
        server.enqueue(json(patient))
        val view = client.me()
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/me", request.path)
        assertEquals(okhttp3.Credentials.basic("P042", "shared-demo-pass", Charsets.UTF_8), request.getHeader("Authorization"))
        assertEquals("android-synthetic", request.getHeader("X-HC-Demo-Client"))
        assertNull(request.getHeader("Origin"))
        assertEquals("S005", view.next?.stationId)
        assertEquals("骨密度", view.declinedOptional?.single()?.examName)
        assertEquals("00:01:45", clock(view.epochAt, view.next?.startSec))
    }

    @Test fun refusesAResponseForAnotherVisitOrNonSyntheticData() {
        server.enqueue(json(patient.replace("\"P042\"", "\"P043\"")))
        expect("INVALID_RESPONSE", 0) { client.me() }
        server.enqueue(json(patient.replace("\"SYNTHETIC\"", "\"FORMAL\"")))
        expect("INVALID_RESPONSE", 0) { client.me() }
        assertEquals(2, server.requestCount)
        assertTrue(IntegratedDemoClient.patientAccount("P001"))
        assertFalse(IntegratedDemoClient.patientAccount("p001"))
        assertFalse(IntegratedDemoClient.patientAccount("synthetic"))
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

    @Test fun mapsAuthenticationConflictsAndOfflineErrors() {
        server.enqueue(json("""{"code":"UNAUTHENTICATED","message":"x"}""", 401))
        expect("UNAUTHENTICATED", 401) { client.me() }
        assertEquals("受檢者代碼或展示密碼錯誤", IntegratedDemoException(401, "UNAUTHENTICATED").text)
        server.enqueue(json("""{"token":"t"}"""))
        server.enqueue(json("""{"code":"STALE_PLAN","message":"x"}""", 409))
        expect("STALE_PLAN", 409) { client.check("P042", "S005", "SYN-old") }
        assertEquals("排程版本已更新，請重新查詢後再操作", IntegratedDemoException(409, "STALE_PLAN").text)
        assertEquals("確認碼已使用，請勿重複送出", IntegratedDemoException(409, "CODE_ALREADY_USED").text)
        server.shutdown()
        expect("OFFLINE", 0) { client.me() }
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
