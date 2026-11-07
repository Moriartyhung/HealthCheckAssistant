package com.healthcheck.staff.v2

import com.healthcheck.staff.v2.data.DemoScenario
import com.healthcheck.staff.v2.data.InMemoryStaffV2Repository
import com.healthcheck.staff.v2.ui.StaffV2DemoViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StaffScenarioTest {
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(scenario: DemoScenario = DemoScenario.NORMAL) = StaffV2DemoViewModel { sc ->
        com.healthcheck.staff.v2.data.repositoryFor(sc).let { if (sc == DemoScenario.NORMAL) InMemoryStaffV2Repository(now = { "2026-11-02T09:30:00+08:00" }) else it }
    }.also { if (scenario != DemoScenario.NORMAL) it.setScenario(scenario) }

    @Test fun draftIsSelectedFirstAndBlocksOperations() {
        val s = vm().state.value
        assertEquals("DEMO-DRAFT", s.session?.sessionCode)
        assertFalse(s.executable)
        assertTrue(s.items.isEmpty())
    }

    @Test fun normalScenarioCompletesAnInProgressExamAndUpdatesCounts() {
        val model = vm()
        model.selectSession("DEMO-S2")
        model.selectCheckpoint("DEMO-C4")
        assertEquals(1, model.state.value.summary.completed)
        val xray = model.state.value.items.first { it.task.taskId == "DEMO-T4" }
        model.complete(xray)
        assertEquals(2, model.state.value.summary.completed)
        assertEquals("胸部X光（示範） 已完成（模擬）", model.state.value.message)
        assertFalse(model.state.value.busy)
    }

    @Test fun conflictScenarioShowsAConflictInsteadOfPretendingSuccess() {
        val model = vm(DemoScenario.CONFLICT)
        model.selectSession("DEMO-S2")
        model.selectCheckpoint("DEMO-C4")
        val xray = model.state.value.items.first { it.task.taskId == "DEMO-T4" }
        model.complete(xray)
        assertEquals("資料衝突", model.state.value.errorTitle)
        assertNull(model.state.value.message)
        assertEquals(1, model.state.value.summary.completed)
        assertFalse(model.state.value.busy)
    }

    @Test fun forbiddenOfflineAndOfficialScenariosExplainTheProblem() {
        val forbidden = vm(DemoScenario.FORBIDDEN)
        forbidden.selectSession("DEMO-S2")
        forbidden.selectCheckpoint("DEMO-C4")
        forbidden.complete(forbidden.state.value.items.first { it.task.taskId == "DEMO-T4" })
        assertEquals("權限不足", forbidden.state.value.errorTitle)
        assertEquals("網路離線", vm(DemoScenario.OFFLINE).state.value.errorTitle)
        assertEquals("正式 API 未啟用", vm(DemoScenario.OFFICIAL).state.value.errorTitle)
        assertTrue(vm(DemoScenario.OFFICIAL).state.value.sessions.isEmpty())
    }
}
