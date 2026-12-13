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
        client = IntegratedDemoClient(server.url("/").toString(), "P042")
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

    private fun login(token: String = "tok-1", subject: String = "P042") =
        json("""{"tokenType":"Bearer","accessToken":"$token","expiresAt":"2099-01-02T08:00:00Z","role":"PATIENT","subject":"$subject"}""")

    @Test fun signsInWithOneClickThenReadsOnlyItsOwnVisitWithAndroidHeaderAndNoOrigin() = runBlocking {
        server.enqueue(login())
        server.enqueue(json(patient))
        val view = client.me()
        val signIn = server.takeRequest()
        assertEquals("POST", signIn.method)
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/login", signIn.path)
        assertEquals("synthetic", signIn.getHeader("X-HC-Demo-Login"))
        assertEquals("android-synthetic", signIn.getHeader("X-HC-Demo-Client"))
        assertEquals("""{"role":"PATIENT","patientId":"P042"}""", signIn.body.readUtf8())
        assertNull(signIn.getHeader("Origin"))
        assertNull(signIn.getHeader("Authorization"))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v2/scheduler-demo/integrated/mobile/me", request.path)
        assertEquals("Bearer tok-1", request.getHeader("Authorization"))
        assertEquals("android-synthetic", request.getHeader("X-HC-Demo-Client"))
        assertNull(request.getHeader("Origin"))
        assertEquals("S005", view.next?.stationId)
        assertEquals("骨密度", view.declinedOptional?.single()?.examName)
        assertEquals("00:01:45", clock(view.epochAt, view.next?.startSec))
    }

    @Test fun refusesAResponseForAnotherVisitOrNonSyntheticData() {
        server.enqueue(login())
        server.enqueue(json(patient.replace("\"P042\"", "\"P043\"")))
        expect("INVALID_RESPONSE", 0) { client.me() }
        server.enqueue(json(patient.replace("\"SYNTHETIC\"", "\"FORMAL\"")))
        expect("INVALID_RESPONSE", 0) { client.me() }
        assertEquals(3, server.requestCount)
        assertTrue(IntegratedDemoClient.patientAccount("P001"))
        assertFalse(IntegratedDemoClient.patientAccount("p001"))
        assertFalse(IntegratedDemoClient.patientAccount("synthetic"))
    }

    @Test fun refusesALoginReplyForAnotherPatient() {
        server.enqueue(login(subject = "P043"))
        expect("INVALID_RESPONSE", 0) { client.me() }
        assertEquals(1, server.requestCount)
    }

    @Test fun logsInAgainOnceWhenTheTokenHasExpired() = runBlocking {
        server.enqueue(login("tok-old"))
        server.enqueue(json("""{"code":"UNAUTHENTICATED","message":"x"}""", 401))
        server.enqueue(login("tok-new"))
        server.enqueue(json(patient))
        assertEquals("P042", client.me().patientId)
        server.takeRequest()
        assertEquals("Bearer tok-old", server.takeRequest().getHeader("Authorization"))
        server.takeRequest()
        assertEquals("Bearer tok-new", server.takeRequest().getHeader("Authorization"))
    }

    @Test fun mapsAuthenticationAndOfflineErrorsToPlainWords() {
        server.enqueue(json("""{"code":"PATIENT_NOT_FOUND","message":"x"}""", 404))
        expect("PATIENT_NOT_FOUND", 404) { client.me() }
        assertEquals("找不到這位受檢者，請確認代碼", IntegratedDemoException(404, "PATIENT_NOT_FOUND").text)
        assertEquals("登入已逾時，請重新登入", IntegratedDemoException(401, "UNAUTHENTICATED").text)
        assertEquals("健檢服務尚未啟用", IntegratedDemoException(503, "FEATURE_DISABLED").text)
        assertEquals("一鍵登入尚未啟用，請以一鍵登入模式啟動服務", IntegratedDemoException(404, "FEATURE_DISABLED").text)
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
