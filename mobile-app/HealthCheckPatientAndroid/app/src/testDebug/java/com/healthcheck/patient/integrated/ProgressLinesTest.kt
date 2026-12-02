package com.healthcheck.patient.integrated

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** V2.1 U2: the scheduling job is shown with its real phase, the server elapsed time and its result. */
class ProgressLinesTest {
    private val running = MobileProgress("REPLAN", "SOLVING", "2026-12-02T12:00:00Z", null, 4_250, "2026-12-02T12:00:04.250Z",
        null, null, null)

    @Test fun aRunningJobShowsItsPhaseAndServerElapsedTimeOnly() {
        assertEquals(listOf("自動重排：求解中 · 已經過 4.3 秒（伺服器計時）"), progressLines(running))
    }

    @Test fun aFinishedJobShowsSolverJavaVerificationAndOutcome() {
        val done = running.copy(kind = "INITIAL", phase = "DONE", finishedAt = "2026-12-02T12:00:12Z", elapsedMs = 12_000,
            solverStatus = "OPTIMAL", javaValidation = "PASSED", outcome = "CANDIDATE_READY")
        assertEquals(listOf("初始排程：完成 · 共 12.0 秒（伺服器計時）", "求解 OPTIMAL · Java 驗算 PASSED · 結果 CANDIDATE_READY"),
            progressLines(done))
        val failed = running.copy(kind = "CANDIDATE", phase = "FAILED", finishedAt = "2026-12-02T12:01:05Z", elapsedMs = 65_000,
            outcome = "SOLVER_TIMEOUT")
        assertEquals(listOf("重排候選（P5）：失敗 · 共 1 分 5 秒（伺服器計時）", "求解 — · Java 驗算 — · 結果 SOLVER_TIMEOUT"),
            progressLines(failed))
    }

    @Test fun noJobOrAnOlderServerShowsNothing() {
        assertTrue(progressLines(null).isEmpty())
        assertTrue(progressLines(running.copy(phase = null)).isEmpty())
    }

    @Test fun elapsedTimeIsFormattedFromServerMilliseconds() {
        assertEquals(listOf("0.0 秒", "1.0 秒", "59.9 秒", "1 分 1 秒"), listOf(0L, 950L, 59_940L, 61_000L).map(::elapsedText))
    }

    @Test fun theProgressObjectIsReadFromTheReadModelAndMayBeAbsent() {
        val gson = Gson()
        val json = """{"dataClass":"SYNTHETIC","publicationStatus":"NOT_PUBLISHED","status":"REPLANNING",
            "progress":{"kind":"REPLAN","phase":"VALIDATING","startedAt":"2026-12-02T12:00:00Z","finishedAt":null,
            "elapsedMs":2500,"serverTime":"2026-12-02T12:00:02.500Z","solverStatus":"FEASIBLE","javaValidation":null,"outcome":null}}"""
        val station = gson.fromJson(json, MobileStation::class.java)
        assertEquals("VALIDATING", station.progress?.phase)
        assertEquals(2_500L, station.progress?.elapsedMs)
        assertEquals(listOf("自動重排：Java 驗算中 · 已經過 2.5 秒（伺服器計時）", "求解 FEASIBLE · Java 驗算 —"), progressLines(station.progress))
        assertNull(gson.fromJson("""{"dataClass":"SYNTHETIC"}""", MobilePatient::class.java).progress)
    }
}
