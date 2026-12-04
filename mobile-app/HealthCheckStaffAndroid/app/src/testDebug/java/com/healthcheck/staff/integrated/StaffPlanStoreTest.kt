package com.healthcheck.staff.integrated

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Credentials
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

/**
 * V2.1 M1: the Staff App station screen connected with the dedicated write account. P1 (read account) guards P2／P3
 * (write account); only the selected patient's next task can start; refusals and network failures never look like success;
 * P5／P6 produce and apply a verified candidate. Without the write account nothing changes (WS1／WS2).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StaffPlanStoreTest {
    private lateinit var server: MockWebServer
    private val read = Credentials.basic("synthetic", "test-secret", Charsets.UTF_8)
    private val write = Credentials.basic("executor", "writer-secret-1", Charsets.UTF_8)
    @Volatile private var revision = 4L
    @Volatile private var version = "SYN-1"
    @Volatile private var inProgress = listOf<String>()
    @Volatile private var directorySession: String? = "9007199254740993"
    /** While true, every command connection drops after the request (the client sees a network failure). */
    @Volatile private var offline = false
    private val applied = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val queue = ConcurrentLinkedQueue<MockResponse>()
    private val commands = CopyOnWriteArrayList<RecordedRequest>()
    private val planReads = CopyOnWriteArrayList<RecordedRequest>()

    private val xray = """{"patientId":"P001","taskId":"2001","occurrenceNo":1,"offeringId":"31","examId":"E1","examName":"胸部 X 光",
        "stationId":"S002","stationName":"X 光站","startSec":30,"endSec":50}"""
    private val other = """{"patientId":"P002","taskId":"2101","occurrenceNo":1,"offeringId":"31","examId":"E1","examName":"胸部 X 光",
        "stationId":"S002","stationName":"X 光站","startSec":60,"endSec":80}"""
    private val slots = """[{"taskId":"2001","offeringId":"31","startSec":30,"endSec":50},{"taskId":"2101","offeringId":"31","startSec":60,"endSec":80},
        {"taskId":"2002","offeringId":"32","startSec":65,"endSec":85}]"""

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setBody(body)
    private fun error(code: Int, name: String) = json("""{"code":"$name","message":"x","requestId":"00000000-0000-4000-8000-000000000000","details":[]}""", code)

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val auth = request.getHeader("Authorization")
                if (path.startsWith("/api/v2/scheduler-demo/")) {
                    if (auth != read) return error(401, "UNAUTHENTICATED")
                    return when {
                        path.endsWith("/mobile/directory") -> json("""{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED",
                            "patientIds":["P001","P002"],"stations":[{"id":"S002","name":"X 光站"}]""" +
                            (directorySession?.let { ""","sessionId":"$it"}""" } ?: "}"))
                        path.endsWith("/mobile/stations/S002") -> json("""{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED",
                            "epochAt":"2099-01-02T08:00:00+08:00","status":"ACTIVE","planVersion":"$version","guidanceAvailable":true,
                            "station":{"id":"S002","name":"X 光站"},"assignments":[$xray,$other],"completedHere":0}""")
                        path.endsWith("/mobile/patients/P001") -> json("""{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED",
                            "epochAt":"2099-01-02T08:00:00+08:00","status":"ACTIVE","planVersion":"$version","guidanceAvailable":true,
                            "patientId":"P001","patientName":"合成受檢甲","completedCount":0,"totalCount":2,"next":$xray,
                            "exams":[{"taskId":"2001","examId":"E1","examName":"胸部 X 光","state":"PENDING"},
                                     {"taskId":"2002","examId":"E2","examName":"血液檢查","state":"PENDING"}],"declinedOptional":[]}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
                if (path == "/api/v2/sessions/9007199254740993/plan-state") {
                    planReads.add(request)
                    if (auth != read) return error(401, "UNAUTHENTICATED")
                    val running = inProgress.joinToString(",") {
                        """{"taskId":"$it","status":"IN_PROGRESS","planVersion":"$version","plannedSlot":null,"startedSec":30,"completedSec":null}"""
                    }
                    return json("""{"sessionId":"9007199254740993","revision":$revision,"epochAt":"2099-01-02T08:00:00+08:00",
                        "active":{"version":"$version","parentVersion":null,"runId":null,"solverStatus":"OPTIMAL","javaValidation":"PASSED","slots":$slots},
                        "planBasis":0,"replanPending":false,"completed":[],"inProgress":[$running]}""")
                }
                if (path.startsWith("/api/v2/tasks/")) {
                    if (auth != read) return error(401, "UNAUTHENTICATED")
                    return json("""{"taskId":"2001","sessionId":"9007199254740993","revision":$revision,"status":"IN_PROGRESS",
                        "executions":[{"taskId":"2001","status":"IN_PROGRESS","planVersion":"$version","plannedSlot":null,"startedSec":30,"completedSec":null}]}""")
                }
                if (auth != write) return error(403, "FORBIDDEN")
                if (path == "/api/v2/plan-store/csrf") return json("""{"headerName":"X-HC-V2-CSRF","token":"planstore-token"}""")
                    .addHeader("Set-Cookie", "HC_V2_PLANSTORE_CSRF=cookie-1; Path=/api/v2; HttpOnly; SameSite=Strict")
                commands.add(request)
                if (offline) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                queue.poll()?.let { return it }
                val task = Regex("/api/v2/sessions/9007199254740993/tasks/(\\d+)/(start|complete)").matchEntire(path)
                if (task != null) {
                    val (id, action) = task.destructured
                    val replay = !applied.add(request.getHeader("Idempotency-Key").orEmpty())
                    if (!replay) {
                        revision += 1
                        inProgress = if (action == "start") inProgress + id else inProgress - id
                    }
                    return json("""{"sessionId":"9007199254740993","taskId":"$id","outcome":"${if (replay) "REPLAYED" else "APPLIED"}","revision":$revision,"actualSec":30}""")
                }
                if (path.endsWith("/replans")) return json("""{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED",
                    "sessionId":"9007199254740993","outcome":"CANDIDATE_READY","baseRevision":$revision,"baseVersion":"$version",
                    "candidateVersion":"SYN-2","solverStatus":"FEASIBLE","javaValidation":"PASSED",
                    "slots":[{"taskId":"2001","offeringId":"31","startSec":30,"endSec":50},{"taskId":"2101","offeringId":"31","startSec":60,"endSec":80},
                             {"taskId":"2002","offeringId":"32","startSec":95,"endSec":115}]}""")
                if (path.endsWith("/plans/SYN-2/activate")) {
                    revision += 1; version = "SYN-2"
                    return json("""{"dataClass":"SYNTHETIC","sessionId":"9007199254740993","outcome":"ACTIVATED","version":"SYN-2",
                        "parentVersion":"SYN-1","revision":$revision}""")
                }
                return MockResponse().setResponseCode(404)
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

    private fun connected(writer: Boolean = true): StaffIntegratedViewModel {
        val vm = StaffIntegratedViewModel(intervalMs = 60_000)
        if (writer) vm.connect(server.url("/").toString(), "synthetic", "test-secret", "executor", "writer-secret-1")
        else vm.connect(server.url("/").toString(), "synthetic", "test-secret")
        await { vm.state.value.connected }
        vm.selectStation("s002")
        await { vm.state.value.station != null }
        return vm
    }

    private fun row(vm: StaffIntegratedViewModel, taskId: String) = vm.state.value.station!!.assignments!!.first { it.taskId == taskId }

    @Test fun startsOnlyTheSelectedPatientsNextTaskWithP2AndCompletesItWithP3() {
        val vm = connected()
        await { vm.state.value.planState?.revision == 4L }
        assertTrue(vm.state.value.planStore)
        // No patient selected: nothing can start.
        assertFalse(vm.state.value.canStart(row(vm, "2001")))
        vm.setPatient("p001")
        runBlocking { vm.refreshPlan() }
        assertTrue(vm.state.value.canStart(row(vm, "2001")))
        assertFalse("another patient's task", vm.state.value.canStart(row(vm, "2101")))

        vm.startTask(row(vm, "2001"))
        await { vm.state.value.success?.contains("已開始") == true }
        val start = commands.last()
        assertEquals("/api/v2/sessions/9007199254740993/tasks/2001/start", start.path)
        assertEquals("POST", start.method)
        assertEquals(0L, start.bodySize)
        assertEquals("4", start.getHeader("X-HC-State-Rev"))
        assertEquals("SYN-1", start.getHeader("X-HC-Plan-Version"))
        assertEquals("planstore-token", start.getHeader("X-HC-V2-CSRF"))
        assertEquals("HC_V2_PLANSTORE_CSRF=cookie-1", start.getHeader("Cookie"))
        assertNotNull(start.getHeader("Idempotency-Key"))
        await { vm.state.value.planState?.revision == 5L }
        assertTrue(vm.state.value.running(row(vm, "2001")))
        assertFalse("nothing else of a busy visit starts", vm.state.value.canStart(row(vm, "2001")))

        vm.completeTask(row(vm, "2001"))
        await { vm.state.value.success?.contains("已完成") == true }
        assertEquals("/api/v2/sessions/9007199254740993/tasks/2001/complete", commands.last().path)
        assertEquals("5", commands.last().getHeader("X-HC-State-Rev"))
        assertTrue(planReads.all { it.getHeader("Authorization") == read })
    }

    @Test fun refusalsAreExplainedAndANetworkFailureIsResentWithTheSameKey() {
        val vm = connected()
        vm.setPatient("P001")
        runBlocking { vm.refreshPlan() }
        await { vm.state.value.canStart(row(vm, "2001")) }
        queue.add(error(409, "STALE_PLAN"))
        vm.startTask(row(vm, "2001"))
        await { vm.state.value.error?.contains("STALE_PLAN") == true }
        assertNull(vm.state.value.success)
        assertNull(vm.state.value.resend)

        offline = true
        vm.startTask(row(vm, "2001"))
        await { vm.state.value.resend != null }
        assertTrue(vm.state.value.error!!.contains("網路中斷"))
        assertNull("a network failure never looks like success", vm.state.value.success)
        offline = false
        vm.resend()
        await { vm.state.value.success?.contains("已開始") == true }
        val keys = commands.takeLast(2).map { it.getHeader("Idempotency-Key") }
        assertEquals(keys[0], keys[1])
        assertNull(vm.state.value.resend)
    }

    @Test fun showsP4Records() {
        val vm = connected()
        vm.toggleRecords("2001")
        await { vm.state.value.executions != null }
        assertEquals("IN_PROGRESS", vm.state.value.executions!!.executions.single().status)
        vm.toggleRecords("2001")
        assertNull(vm.state.value.records)
    }

    @Test fun producesAVerifiedCandidateWithP5AndAppliesItWithP6() {
        val vm = connected()
        await { vm.state.value.planState != null }
        vm.proposeReplan()
        await { vm.state.value.candidate != null }
        assertEquals("SYN-2", vm.state.value.candidate!!.candidateVersion)
        assertEquals("4", commands.last().getHeader("X-HC-State-Rev"))
        assertFalse(vm.state.value.candidateStale)
        vm.applyCandidate()
        await { vm.state.value.activation != null }
        assertEquals("/api/v2/sessions/9007199254740993/plans/SYN-2/activate", commands.last().path)
        assertNull(vm.state.value.candidate)
        await { vm.state.value.planState?.active?.version == "SYN-2" }
    }

    @Test fun aFailedSolveKeepsThePlanAndAStaleCandidateIsNotApplied() {
        val vm = connected()
        await { vm.state.value.planState != null }
        queue.add(error(422, "SOLVER_TIMEOUT"))
        vm.proposeReplan()
        await { vm.state.value.replanError != null }
        assertTrue(vm.state.value.replanError!!.contains("原有排程維持不變"))
        assertNull(vm.state.value.candidate)

        vm.proposeReplan()
        await { vm.state.value.candidate != null }
        revision = 9 // someone started or completed a task since
        runBlocking { vm.refreshPlan() }
        assertTrue(vm.state.value.candidateStale)
        val sent = commands.size
        vm.applyCandidate()
        assertEquals("no P6 for a stale candidate", sent, commands.size)
    }

    @Test fun aCandidateThatIsNotVerifiedOrNotSyntheticIsNeverShown() {
        val vm = connected()
        await { vm.state.value.planState != null }
        for (bad in listOf("\"javaValidation\":\"FAILED\"", "\"publicationStatus\":\"PUBLISHED\"")) {
            val body = """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED","sessionId":"9007199254740993",
                "outcome":"CANDIDATE_READY","baseRevision":4,"baseVersion":"SYN-1","candidateVersion":"SYN-2","solverStatus":"FEASIBLE",
                "javaValidation":"PASSED","slots":[]}""".replace(if (bad.contains("javaValidation")) "\"javaValidation\":\"PASSED\""
                else "\"publicationStatus\":\"NOT_PUBLISHED\"", bad)
            queue.add(json(body))
            vm.proposeReplan()
            await { vm.state.value.replanError != null && !vm.state.value.busy }
            assertNull(vm.state.value.candidate)
            assertTrue(vm.state.value.replanError!!.contains("格式不正確"))
        }
    }

    @Test fun withoutTheWriteAccountNothingChanges() {
        val vm = connected(writer = false)
        assertFalse(vm.state.value.planStore)
        vm.setPatient("P001")
        vm.startTask(row(vm, "2001"))
        vm.proposeReplan()
        assertTrue(commands.isEmpty())
        assertTrue(planReads.isEmpty())
    }

    @Test fun anIncompleteOrSharedWriteAccountIsRefusedBeforeAnyRequest() {
        val vm = StaffIntegratedViewModel(intervalMs = 60_000)
        vm.connect(server.url("/").toString(), "synthetic", "test-secret", "Synthetic", "writer-secret-1")
        assertTrue(vm.state.value.error!!.contains("不能與展示帳號相同"))
        vm.connect(server.url("/").toString(), "synthetic", "test-secret", "executor", "")
        assertFalse(vm.state.value.connected)
        assertEquals(0, server.requestCount)
    }

    @Test fun anOlderServerWithoutASessionKeepsWs1AndSaysWhy() {
        directorySession = null
        val vm = connected()
        assertFalse(vm.state.value.planStore)
        assertNotNull(vm.state.value.planStoreNote)
        assertTrue(planReads.isEmpty())
    }
}
