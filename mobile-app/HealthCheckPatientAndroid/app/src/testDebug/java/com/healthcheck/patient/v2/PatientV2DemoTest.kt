package com.healthcheck.patient.v2

import com.healthcheck.patient.v2.data.DemoScenario
import com.healthcheck.patient.v2.data.DemoV2Data
import com.healthcheck.patient.v2.data.ExecutionStatus
import com.healthcheck.patient.v2.data.InMemoryPatientV2Repository
import com.healthcheck.patient.v2.data.SessionStatus
import com.healthcheck.patient.v2.data.TaskStatus
import com.healthcheck.patient.v2.data.V2Error
import com.healthcheck.patient.v2.data.V2Progress
import com.healthcheck.patient.v2.data.VisitStatus
import com.healthcheck.patient.v2.data.canExecute
import com.healthcheck.patient.v2.data.canRegisterVisit
import com.healthcheck.patient.v2.data.computeProgress
import com.healthcheck.patient.v2.data.repositoryFor
import com.healthcheck.patient.v2.ui.buildVisitCard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PatientV2DemoTest {
    private val repo = InMemoryPatientV2Repository()

    private fun card(patientId: String) = runBlocking {
        val visit = repo.findVisits(patientId).single()
        val session = repo.listSessions().first { it.sessionId == visit.sessionId }
        val tasks = repo.listTasks(visit.visitId)
        buildVisitCard(session, visit, tasks, repo.listExamDefinitions(session.sessionId), tasks.associate { it.taskId to repo.listExecutions(it.taskId) })
    }

    @Test fun demoDataIsClearlySynthetic() = runBlocking {
        assertTrue(repo.listSessions().all { it.sessionId.startsWith("DEMO-") && it.sessionCode.startsWith("DEMO-") })
        assertTrue(repo.listPatients().all { it.patientId.startsWith("DEMO-") && it.displayName.startsWith("示範") })
        assertTrue(DemoV2Data.visits.all { it.visitId.startsWith("DEMO-") })
    }

    @Test fun draftSessionNeverAllowsRegistrationOrExecutionEvenWithContradictoryFlags() = runBlocking {
        val draft = repo.listSessions().first { it.status == SessionStatus.DRAFT }
        assertFalse(draft.canRegisterVisit())
        assertFalse(draft.canExecute())
        val contradictory = draft.copy(readiness = draft.readiness.copy(canRegisterVisit = true, canExecute = true, rulesetStatus = "APPROVED"))
        assertFalse(contradictory.canRegisterVisit())
        assertFalse(contradictory.canExecute())
        assertTrue(DemoV2Data.visits.none { it.sessionId == draft.sessionId })
    }

    @Test fun simulatedOpenSessionIsOnlyEnabledByItsSimulatedReadiness() = runBlocking {
        val open = repo.listSessions().first { it.status == SessionStatus.OPEN }
        assertTrue(open.canRegisterVisit())
        assertTrue(open.canExecute())
        assertEquals("DEMO_SIMULATED", open.readiness.assessmentStatus)
        assertFalse(open.copy(readiness = open.readiness.copy(rulesetStatus = "DRAFT")).canExecute())
    }

    @Test fun checkedInPatientShowsProgressPendingReminderAndLatestExecution() {
        val c = card("DEMO-P02")
        assertEquals(VisitStatus.CHECKED_IN, c.visit.status)
        assertEquals(V2Progress(2, 5), c.progress)
        assertEquals(40, c.progress.percent)
        assertEquals(listOf("抽血（示範）", "胸部X光（示範）", "離場服務（示範）"), c.pendingRequired.map { it.examName })
        val xray = c.rows.first { it.task.examName == "胸部X光（示範）" }
        assertEquals(TaskStatus.IN_PROGRESS, xray.task.status)
        assertEquals(ExecutionStatus.IN_PROGRESS, xray.latestExecution?.status)
        assertEquals("FIRST", c.rows.first().flowRole)
        assertEquals("LAST", c.rows.last().flowRole)
    }

    @Test fun optionalTasksAreExcludedFromRequiredProgress() {
        val c = card("DEMO-P01")
        assertEquals(VisitStatus.PLANNED, c.visit.status)
        assertEquals(V2Progress(0, 3), c.progress)
        assertEquals(3, c.pendingRequired.size)
        assertFalse(c.rows.first { it.task.examName == "磁振造影（示範）" }.task.required)
    }

    @Test fun finishedPatientIsFullyComplete() {
        val c = card("DEMO-P03")
        assertEquals(V2Progress(4, 4), c.progress)
        assertEquals(100, c.progress.percent)
        assertTrue(c.pendingRequired.isEmpty())
        assertTrue(c.rows.all { it.task.completedAt != null })
    }

    @Test fun patientWithoutRegistrationHasNoVisits() = runBlocking {
        assertTrue(repo.findVisits("DEMO-P04").isEmpty())
    }

    @Test fun cancelledRequiredTasksLeaveTheDenominator() {
        val base = DemoV2Data.tasks.filter { it.visitId == "DEMO-V2" }
        val cancelled = base.mapIndexed { i, t -> if (i == 1) t.copy(status = TaskStatus.CANCELLED) else t }
        assertEquals(V2Progress(0, 2), computeProgress(cancelled))
    }

    /** Demo 原始碼不得接觸網路、正式 API 設定或持久儲存。 */
    @Test fun demoSourcesStayIsolatedFromNetworkAndStorage() {
        val dir = File("src/debug/java/com/healthcheck/patient/v2")
        val files = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("expected demo sources under ${dir.absolutePath}", files.size >= 7)
        val forbidden = listOf("import retrofit2", "import okhttp3", "HttpURLConnection", "SharedPreferences", "http://", "https://", "ApiConfig", "openFileOutput")
        val offenders = files.flatMap { f -> forbidden.filter { f.readText().contains(it) }.map { "${f.name}: $it" } }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun releaseEntryPointDisablesTheDemo() {
        val release = File("src/release/java/com/healthcheck/patient/v2/V2DemoEntry.kt").readText()
        assertTrue(release.contains("const val AVAILABLE: Boolean = false"))
        assertFalse(release.contains("PatientV2DemoScreen"))
    }

    @Test fun debugScenariosCoverEmptyOfflineForbiddenServerAndOfficial() = runBlocking {
        val empty = repositoryFor(DemoScenario.EMPTY)
        assertTrue(empty.listSessions().isEmpty())
        assertTrue(empty.findVisits("DEMO-P02").isEmpty())
        assertTrue(empty.listPatients().isNotEmpty())
        fun failure(s: DemoScenario) = runBlocking { try { repositoryFor(s).listSessions(); null } catch (e: V2Error) { e } }
        assertTrue(failure(DemoScenario.OFFLINE) is V2Error.Offline)
        assertTrue(failure(DemoScenario.FORBIDDEN) is V2Error.Forbidden)
        assertTrue(failure(DemoScenario.SERVER) is V2Error.Server)
        assertTrue(failure(DemoScenario.OFFICIAL) is V2Error.AuthUnavailable)
    }
}
