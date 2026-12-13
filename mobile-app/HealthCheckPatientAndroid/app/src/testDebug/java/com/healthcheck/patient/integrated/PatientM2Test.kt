package com.healthcheck.patient.integrated

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * V2.1 M2: the Patient App shows the applied plan version, the patient's own progress and next station, follows a
 * replan to the new version, explains a missing plan in plain words, retries a limited number of times and never
 * shows one patient's data in another patient's session.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PatientM2Test {
    private val KNOWN = listOf("P001", "P002")
    private lateinit var server: MockWebServer

    /** What `mobile/me` answers right now: a JSON body, or an HTTP error status with an error code. */
    @Volatile private var status = "ACTIVE"
    @Volatile private var version: String? = "SYN-1"
    @Volatile private var nextStation = "ST-A"
    @Volatile private var errorCode: String? = null
    @Volatile private var httpError: Int = 0
    @Volatile private var errorBody: String? = null
    @Volatile private var p001DelayMs = 0L

    private fun body(id: String): String {
        val active = status == "ACTIVE"
        val next = if (active) """{"patientId":"$id","taskId":"T-$id-2","examId":"E2","examName":"抽血",
            "stationId":"$nextStation","stationName":"站 $nextStation","startSec":600,"endSec":900}""" else "null"
        return """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED","epochAt":"2099-01-02T08:00:00+08:00",
            "status":"$status","errorCode":${errorCode?.let { "\"$it\"" } ?: "null"},
            "planVersion":${version?.let { "\"$it\"" } ?: "null"},"guidanceAvailable":$active,
            "patientId":"$id","patientName":"合成受檢者 $id","completedCount":1,"totalCount":3,"next":$next,
            "exams":[],"declinedOptional":[],"solverStatus":${if (active) "\"OPTIMAL\"" else "null"},
            "javaValidation":${if (active) "\"PASSED\"" else "null"},
            "progress":{"kind":"REPLAN","phase":"SOLVING","startedAt":"2099-01-02T08:10:00Z","finishedAt":null,
            "elapsedMs":3200,"serverTime":"2099-01-02T08:10:03.2Z","solverStatus":null,"javaValidation":null,"outcome":null}}"""
    }

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/api/v2/scheduler-demo/integrated/mobile/login") {
                    val patientId = Regex("\"patientId\":\"(P[0-9]{3})\"").find(request.body.readUtf8())?.groupValues?.get(1)
                    return if (request.getHeader("X-HC-Demo-Login") != "synthetic" || patientId == null)
                        MockResponse().setResponseCode(403).setBody("""{"code":"FORBIDDEN"}""")
                    else if (patientId !in KNOWN) MockResponse().setResponseCode(404).setBody("""{"code":"PATIENT_NOT_FOUND"}""")
                    else MockResponse().setBody("""{"tokenType":"Bearer","accessToken":"tok-$patientId","expiresAt":"2099-01-02T08:00:00Z","role":"PATIENT","subject":"$patientId"}""")
                }
                if (request.path != "/api/v2/scheduler-demo/integrated/mobile/me") return MockResponse().setResponseCode(404)
                val account = KNOWN.firstOrNull { request.getHeader("Authorization") == "Bearer tok-$it" }
                    ?: return MockResponse().setResponseCode(401).setBody("""{"code":"UNAUTHENTICATED"}""")
                val response = if (httpError != 0) MockResponse().setResponseCode(httpError).setBody(errorBody ?: "{}")
                else MockResponse().setBody(body(account))
                if (account == "P001" && p001DelayMs > 0) response.setBodyDelay(p001DelayMs, TimeUnit.MILLISECONDS)
                return response
            }
        }
        server.start()
    }

    @After fun stop() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition())
    }

    private fun loggedIn(account: String = "P001", vm: PatientIntegratedViewModel = PatientIntegratedViewModel(intervalMs = 60_000)):
        PatientIntegratedViewModel {
        vm.connect(server.url("/").toString(), account)
        await { vm.state.value.connected }
        return vm
    }

    @Test fun anAppliedPlanShowsTheVersionProgressAndNextStationInPlainWords() {
        val vm = loggedIn()
        val state = vm.state.value
        val view = state.view!!
        assertEquals("SYN-1", view.planVersion)
        assertEquals(1, view.completedCount)
        val shown = patientStatus(view)
        assertTrue(shown.showSchedule)
        assertEquals("請前往下一站", shown.headline)
        assertEquals("ST-A", view.next?.stationId)
        assertEquals("08:10:00", clock(view.epochAt, view.next?.startSec))
        assertNotNull(state.updatedAt)
        assertNull(state.versionNotice)
    }

    @Test fun beforeTheInitialPlanNoStationIsShown() {
        for (s in listOf("NEW", "INITIAL_RUNNING", "INITIAL_READY", "INITIAL_FAILED")) {
            status = s; version = null
            val vm = loggedIn()
            val shown = patientStatus(vm.state.value.view!!)
            assertFalse(s, shown.showSchedule)
            assertNull(s, vm.state.value.view!!.next)
            vm.disconnect()
        }
        status = "NEW"
        assertEquals("檢查順序尚未開始安排", patientStatus(loggedIn().state.value.view!!).headline)
    }

    @Test fun aReplanPausesGuidanceThenTheNewVersionAndStationAppearWithANotice() = runBlocking {
        val vm = loggedIn()
        status = "REPLANNING"
        vm.refresh()
        val replanning = vm.state.value.view!!
        assertFalse(patientStatus(replanning).showSchedule)
        assertEquals("正在重新安排檢查順序", patientStatus(replanning).headline)
        assertEquals("系統正在重新安排檢查順序（計算中，已經過 3.2 秒）", friendlyProgress(replanning.progress))
        assertNull("the applied version did not change yet", vm.state.value.versionNotice)

        status = "ACTIVE"; version = "SYN-2"; nextStation = "ST-B"
        vm.refresh()
        val after = vm.state.value
        assertEquals("SYN-2", after.view?.planVersion)
        assertEquals("ST-B", after.view?.next?.stationId)
        assertEquals("下一站已更新", after.versionNotice)
        vm.dismissNotice()
        assertNull(vm.state.value.versionNotice)
    }

    @Test fun nextStationUpdateFollowsTheServerStatusAndIsNotTheExamProgress() {
        val base = MobilePatient("SYNTHETIC", "NOT_PUBLISHED", null, "ACTIVE", null, "SYN-1", true, "P001", "合成受檢者",
            1, 3, null, emptyList(), emptyList(), null, null, null, "CURRENT_PLAN", null)
        assertNull(nextStationUpdate(base))
        assertEquals("檢查已完成，等待排程調整", nextStationUpdate(base.copy(nextStationStatus = "WAITING_FOR_REPLAN")))
        val job = MobileProgress("REPLAN", "SUBMITTED", "2099-01-02T08:10:00Z", null, 10, null, null, null, null)
        assertEquals("正在確認剩餘檢查項目",
            nextStationUpdate(base.copy(status = "REPLANNING", nextStationStatus = "REPLANNING", progress = job)))
        assertEquals("正在重新安排下一站",
            nextStationUpdate(base.copy(status = "REPLANNING", nextStationStatus = "REPLANNING", progress = job.copy(phase = "SOLVING"))))
        assertNull(nextStationUpdate(base.copy(nextStationStatus = "NEW_PLAN_ACTIVE")))
        assertNull("a finished visit has nothing to update", nextStationUpdate(base.copy(completedCount = 3, nextStationStatus = "WAITING_FOR_REPLAN")))
        assertEquals(Tone.PROBLEM, patientStatus(base.copy(guidanceAvailable = false, nextStationStatus = "FAILED_PLAN_RETAINED",
            status = "REPLAN_FAILED")).tone)
    }

    @Test fun aFailedReplanIsExplainedWithoutShowingItsErrorCodeOnTheMainScreen() = runBlocking {
        val vm = loggedIn()
        status = "REPLAN_FAILED"; errorCode = "SOLVER_TIMEOUT"
        vm.refresh()
        val shown = patientStatus(vm.state.value.view!!)
        assertFalse(shown.showSchedule)
        assertEquals(Tone.PROBLEM, shown.tone)
        assertFalse(shown.headline.contains("SOLVER_TIMEOUT") || shown.detail.orEmpty().contains("SOLVER_TIMEOUT"))
        assertTrue(diagnostics(vm.state.value).any { it.contains("SOLVER_TIMEOUT") })
    }

    @Test fun planNotActiveIsAWaitingStateNotAFailure() = runBlocking {
        val vm = loggedIn()
        httpError = 409; errorBody = """{"code":"PLAN_NOT_ACTIVE"}"""
        vm.refresh()
        val state = vm.state.value
        assertTrue(state.connected)
        assertTrue(state.planNotActive)
        assertNull(state.view)
        assertEquals(Link.LIVE, state.link)
        assertEquals(0, state.failures)
        assertNull(state.error)
        httpError = 0
        vm.refresh()
        assertFalse(vm.state.value.planNotActive)
        assertEquals("SYN-1", vm.state.value.view?.planVersion)
    }

    @Test fun failedReadsAreRetriedALimitedNumberOfTimesThenStopUntilRetryNow() {
        val vm = loggedIn(vm = PatientIntegratedViewModel(intervalMs = 20, retryDelaysMs = listOf(20, 20, 20)))
        httpError = 503; errorBody = """{"code":"FEATURE_DISABLED"}"""
        await { vm.state.value.link == Link.STOPPED }
        val stopped = vm.state.value
        assertNull("no outdated next station while the connection fails", stopped.view)
        assertEquals(4, stopped.failures) // the first failed read and three automatic retries
        assertEquals("健檢服務尚未啟用", stopped.error)
        assertTrue(diagnostics(stopped).any { it.contains("HTTP 503 FEATURE_DISABLED") })
        val requests = server.requestCount
        Thread.sleep(200)
        assertEquals("no automatic reads after the retries are used up", requests, server.requestCount)

        httpError = 0
        vm.retryNow()
        await { vm.state.value.view != null }
        assertEquals(Link.LIVE, vm.state.value.link)
        assertEquals(0, vm.state.value.failures)
        vm.disconnect()
    }

    @Test fun anOfflineServerIsRetriedAndRecovers() {
        val vm = loggedIn(vm = PatientIntegratedViewModel(intervalMs = 20, retryDelaysMs = listOf(50, 50, 50, 50, 50)))
        httpError = 500
        await { vm.state.value.link == Link.RETRYING }
        assertNull(vm.state.value.view)
        httpError = 0
        await { vm.state.value.link == Link.LIVE && vm.state.value.view != null }
        assertEquals(0, vm.state.value.failures)
        vm.disconnect()
    }

    @Test fun aRejectedLoginDuringPollingLogsThePatientOut() = runBlocking {
        val vm = loggedIn()
        httpError = 401
        vm.refresh()
        val state = vm.state.value
        assertFalse(state.connected)
        assertNull(state.view)
        assertNull(state.patientId)
        assertEquals("登入已失效，請重新登入", state.error)
    }

    @Test fun aLateReplyForThePreviousLoginNeverReachesTheNextPatient() {
        p001DelayMs = 400
        val vm = PatientIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "P001")
        vm.disconnect()
        vm.connect(server.url("/").toString(), "P002")
        await { vm.state.value.connected }
        Thread.sleep(600) // P001's delayed reply has arrived by now
        val state = vm.state.value
        assertEquals("P002", state.patientId)
        assertEquals("P002", state.view?.patientId)
    }

    @Test fun loggingOutAndInAsAnotherPatientStartsClean() {
        val vm = loggedIn("P001")
        vm.disconnect()
        assertEquals(PatientIntegratedState(), vm.state.value)
        version = "SYN-9"
        loggedIn("P002", vm)
        val state = vm.state.value
        assertEquals("P002", state.view?.patientId)
        assertNull("a new login never inherits a version notice", state.versionNotice)
        assertEquals("SYN-9", state.lastVersion)
    }
}
