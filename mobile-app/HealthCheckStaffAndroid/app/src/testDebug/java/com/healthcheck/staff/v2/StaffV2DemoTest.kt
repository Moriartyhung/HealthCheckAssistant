package com.healthcheck.staff.v2

import com.healthcheck.staff.v2.data.DemoV2Data
import com.healthcheck.staff.v2.data.ExecutionStatus
import com.healthcheck.staff.v2.data.InMemoryStaffV2Repository
import com.healthcheck.staff.v2.data.TaskStatus
import com.healthcheck.staff.v2.data.V2RuleException
import com.healthcheck.staff.v2.data.VisitStatus
import com.healthcheck.staff.v2.data.canExecute
import com.healthcheck.staff.v2.ui.StationSummary
import com.healthcheck.staff.v2.ui.buildStationItems
import com.healthcheck.staff.v2.ui.summarize
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class StaffV2DemoTest {
    private val fixedNow = "2026-11-02T09:30:00+08:00"
    private fun repo() = InMemoryStaffV2Repository(now = { fixedNow })

    private fun rejected(block: suspend () -> Unit): String = runBlocking {
        try { block(); fail("expected V2RuleException"); "" } catch (e: V2RuleException) { e.code }
    }

    private fun station(r: InMemoryStaffV2Repository, checkpointId: String) = runBlocking {
        val visits = r.listVisits("DEMO-S2")
        val tasks = visits.associate { it.visitId to r.listTasks(it.visitId) }
        val execs = tasks.values.flatten().associate { it.taskId to r.listExecutions(it.taskId) }
        buildStationItems(checkpointId, visits, tasks, r.listOfferings("DEMO-S2"), execs, r.listPatients())
    }

    @Test fun draftSessionBlocksEveryStationOperation() = runBlocking {
        val r = repo()
        val draft = r.listSessions().first { it.status == "DRAFT" }
        assertFalse(draft.canExecute())
        assertTrue(r.listVisits(draft.sessionId).isEmpty())
        assertFalse(draft.copy(readiness = draft.readiness.copy(canExecute = true, rulesetStatus = "APPROVED")).canExecute())
    }

    @Test fun stationListAndCountsForImagingStation() {
        val items = station(repo(), "DEMO-C4")
        // 影像站：示範乙 X光檢查中、示範丙 X光已完成、示範甲 磁振造影（選做）待檢查
        assertEquals(listOf(TaskStatus.IN_PROGRESS, TaskStatus.PENDING, TaskStatus.COMPLETED), items.map { it.task.status })
        assertEquals(listOf("示範乙", "示範甲", "示範丙"), items.map { it.patientName })
        assertEquals(StationSummary(total = 3, completed = 1, pending = 2), summarize(items))
        assertEquals(ExecutionStatus.IN_PROGRESS, items.first().activeExecution?.status)
    }

    @Test fun simulatedStartCompleteFlowUpdatesCounts() = runBlocking {
        val r = repo()
        assertEquals("VISIT_BUSY", rejected { r.queueTask("DEMO-T3", "DEMO-O3") })
        val xray = station(r, "DEMO-C4").first { it.task.taskId == "DEMO-T4" }
        val done = r.completeExecution(xray.activeExecution!!.executionId)
        assertEquals(fixedNow, done.endedAt)
        val q = r.queueTask("DEMO-T3", "DEMO-O3")
        assertEquals("1", q.attemptNo)
        assertEquals(StationSummary(1, 0, 1), summarize(station(r, "DEMO-C3")))
        val started = r.startExecution(q.executionId)
        assertEquals(ExecutionStatus.IN_PROGRESS, started.status)
        assertEquals(fixedNow, started.startedAt)
        r.completeExecution(q.executionId)
        val blood = station(r, "DEMO-C3").single()
        assertEquals(TaskStatus.COMPLETED, blood.task.status)
        assertEquals(fixedNow, blood.task.completedAt)
        assertEquals(StationSummary(1, 1, 0), summarize(station(r, "DEMO-C3")))
    }

    @Test fun abortReturnsTaskToPendingAndRetryIsANewAttempt() = runBlocking {
        val r = repo()
        val active = station(r, "DEMO-C4").first { it.task.taskId == "DEMO-T4" }.activeExecution!!
        assertEquals("ABORT_REASON_REQUIRED", rejected { r.abortExecution(active.executionId, " ") })
        assertEquals(ExecutionStatus.ABORTED, r.abortExecution(active.executionId, "受檢者暫離").status)
        assertEquals(TaskStatus.PENDING, r.listTasks("DEMO-V1").first { it.taskId == "DEMO-T4" }.status)
        val retry = r.queueTask("DEMO-T4", "DEMO-O4")
        assertEquals("2", retry.attemptNo)
        assertEquals("EXECUTION_NOT_IN_PROGRESS", rejected { r.completeExecution(retry.executionId) })
        assertEquals(2, station(r, "DEMO-C4").first { it.task.taskId == "DEMO-T4" }.attempts)
    }

    @Test fun provisionalOrderingAndCheckInRules() = runBlocking {
        val r = repo()
        assertEquals("VISIT_NOT_CHECKED_IN", rejected { r.queueTask("DEMO-T6", "DEMO-O1") })
        val checked = r.checkIn("DEMO-V2")
        assertEquals(VisitStatus.CHECKED_IN, checked.status)
        assertEquals("3", checked.arrivalSeq)
        assertEquals("FLOW_ORDER", rejected { r.queueTask("DEMO-T7", "DEMO-O2") })
        assertEquals("OFFERING_MISMATCH", rejected { r.queueTask("DEMO-T6", "DEMO-O2") })
        assertEquals("FLOW_ORDER", rejected { r.queueTask("DEMO-T9", "DEMO-O7") })
        assertEquals("VISIT_NOT_PLANNED", rejected { r.checkIn("DEMO-V2") })
    }

    @Test fun eachRepositoryInstanceStartsFromTheSameSyntheticSeed() = runBlocking {
        val a = repo()
        a.checkIn("DEMO-V2")
        assertEquals(VisitStatus.PLANNED, repo().listVisits("DEMO-S2").first { it.visitId == "DEMO-V2" }.status)
        assertEquals(VisitStatus.PLANNED, DemoV2Data.visits.first { it.visitId == "DEMO-V2" }.status)
    }

    @Test fun demoSourcesStayIsolatedFromNetworkStorageAndCamera() {
        val dir = File("src/debug/java/com/healthcheck/staff/v2")
        val files = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("expected demo sources under ${dir.absolutePath}", files.size >= 7)
        val forbidden = listOf("import retrofit2", "import okhttp3", "HttpURLConnection", "SharedPreferences", "http://", "https://",
            "ApiConfig", "openFileOutput", "androidx.camera", "mlkit", "QRScanner", "Location")
        val offenders = files.flatMap { f -> forbidden.filter { f.readText().contains(it) }.map { "${f.name}: $it" } }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun releaseEntryPointDisablesTheDemo() {
        val release = File("src/release/java/com/healthcheck/staff/v2/V2DemoEntry.kt").readText()
        assertTrue(release.contains("const val AVAILABLE: Boolean = false"))
        assertFalse(release.contains("StaffV2DemoScreen"))
    }

    @Test fun startAndCompleteByTaskIdFollowTheP2P3Shape() = runBlocking {
        val r = repo()
        assertEquals("EXECUTION_NOT_QUEUED", rejected { r.startTask("DEMO-S2", "DEMO-T3", null) })
        assertEquals("TASK_NOT_IN_SESSION", rejected { r.completeTask("DEMO-S1", "DEMO-T4", null) })
        val done = r.completeTask("DEMO-S2", "DEMO-T4", null)
        assertEquals(listOf("DEMO-S2", "DEMO-T4", "APPLIED"), listOf(done.sessionId, done.taskId, done.outcome))
        assertEquals(TaskStatus.COMPLETED, r.listTasks("DEMO-V1").first { it.taskId == "DEMO-T4" }.status)
        r.queueTask("DEMO-T3", "DEMO-O3")
        assertEquals("EXECUTION_NOT_IN_PROGRESS", rejected { r.completeTask("DEMO-S2", "DEMO-T3", null) })
        assertEquals("APPLIED", r.startTask("DEMO-S2", "DEMO-T3", null).outcome)
        assertEquals(TaskStatus.IN_PROGRESS, r.listTasks("DEMO-V1").first { it.taskId == "DEMO-T3" }.status)
    }
}
