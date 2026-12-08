package com.healthcheck.staff.integrated

import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** Read models of the local synthetic demo (see IntegratedDemoService.Mobile* on the backend). */
data class MobileStationRef(val id: String?, val name: String?)

data class MobileAssignment(
    val patientId: String?, val taskId: String?, val occurrenceNo: Int?, val offeringId: String?,
    val examId: String?, val examName: String?, val stationId: String?, val stationName: String?,
    val startSec: Int?, val endSec: Int?,
)

data class MobileExam(
    val taskId: String?, val examId: String?, val examName: String?, val state: String?,
    val stationId: String?, val stationName: String?, val startSec: Int?, val endSec: Int?, val completedSec: Int?,
)

data class MobileExamRef(val taskId: String?, val examId: String?, val examName: String?)

data class MobilePatient(
    val dataClass: String?, val publicationStatus: String?, val epochAt: String?, val status: String?,
    val errorCode: String?, val planVersion: String?, val guidanceAvailable: Boolean = false,
    val patientId: String?, val patientName: String?, val completedCount: Int = 0, val totalCount: Int = 0,
    val next: MobileAssignment?, val exams: List<MobileExam>?, val declinedOptional: List<MobileExamRef>?,
    val solverStatus: String?, val javaValidation: String?, val progress: MobileProgress? = null,
) {
    fun synthetic() = dataClass == "SYNTHETIC" && publicationStatus == "NOT_PUBLISHED"
}

/**
 * V2.1 U2: the latest scheduling job as the server ran it (kind INITIAL / REPLAN / CANDIDATE; phase SUBMITTED / SOLVING /
 * VALIDATING / DONE / FAILED). Times are server times and elapsedMs is computed by the server; null before any job.
 */
data class MobileProgress(
    val kind: String?, val phase: String?, val startedAt: String?, val finishedAt: String?, val elapsedMs: Long = 0,
    val serverTime: String?, val solverStatus: String?, val javaValidation: String?, val outcome: String?,
    val currentStrategy: String? = null, val completedStrategies: Int? = null, val totalStrategies: Int? = null,
)

/** The scheduling job in plain words, only while it runs; technical results stay in [progressLines]. */
fun friendlyProgress(progress: MobileProgress?): String? {
    if (progress?.phase == null || progress.finishedAt != null) return null
    val what = when (progress.kind) {
        "INITIAL", "INITIAL_COMPARISON" -> "產生健檢排程"; else -> "調整排程"
    }
    val phase = when (progress.phase) {
        "SUBMITTED" -> "排隊中"; "PREPARING" -> "準備中"; "SOLVING" -> "計算中"; "VALIDATING" -> "確認結果中"; else -> "處理中"
    }
    return "系統正在$what（$phase，已經過 ${elapsedText(progress.elapsedMs)}）"
}

/** Display lines for [MobileProgress]: the real phase with the server elapsed time, then the result once known. */
fun progressLines(progress: MobileProgress?): List<String> {
    if (progress?.phase == null) return emptyList()
    val kind = when (progress.kind) {
        "INITIAL" -> "初始排程"; "INITIAL_COMPARISON" -> "初始排程比較"; "REPLAN" -> "自動重排"; "CANDIDATE" -> "重排候選（P5）"; else -> "排程工作"
    }
    val phase = when (progress.phase) {
        "SUBMITTED" -> "已送出"; "PREPARING" -> "準備中"; "SOLVING" -> "求解中"; "VALIDATING" -> "Java 驗算中"; "DONE" -> "完成"; "FAILED" -> "失敗"
        else -> progress.phase
    }
    val running = progress.finishedAt == null
    val lines = mutableListOf("$kind：$phase · ${if (running) "已經過" else "共"} ${elapsedText(progress.elapsedMs)}（伺服器計時）")
    if (progress.solverStatus != null || progress.javaValidation != null || !running) {
        val outcome = if (!running && progress.outcome != null) " · 結果 ${progress.outcome}" else ""
        lines += "求解 ${progress.solverStatus ?: "—"} · Java 驗算 ${progress.javaValidation ?: "—"}$outcome"
    }
    return lines
}

/** Server milliseconds as 秒 (one decimal, half up) or 分秒. */
fun elapsedText(ms: Long): String {
    if (ms < 60_000) {
        val tenths = (ms + 50) / 100
        return "${tenths / 10}.${tenths % 10} 秒"
    }
    val seconds = ms / 1000
    return "${seconds / 60} 分 ${seconds % 60} 秒"
}

data class MobileStation(
    val dataClass: String?, val publicationStatus: String?, val epochAt: String?, val status: String?,
    val errorCode: String?, val planVersion: String?, val guidanceAvailable: Boolean = false,
    val station: MobileStationRef?, val assignments: List<MobileAssignment>?, val completedHere: Int = 0,
    val solverStatus: String?, val javaValidation: String?, val progress: MobileProgress? = null,
) {
    fun synthetic() = dataClass == "SYNTHETIC" && publicationStatus == "NOT_PUBLISHED"
}

data class MobileDirectory(
    val dataClass: String?, val publicationStatus: String?, val patientIds: List<String>?,
    val stations: List<MobileStationRef>?,
    /** V2.1 M1: the synthetic session P1–P6 address; null from servers older than M1. */
    val sessionId: String? = null,
) {
    fun synthetic() = dataClass == "SYNTHETIC" && publicationStatus == "NOT_PUBLISHED"
}

data class CheckReply(
    val allowed: Boolean = false, val message: String?, val examId: String?, val examName: String?,
    val remainingExams: List<MobileExamRef>?, val code1: String?,
)

data class CompleteReply(val success: Boolean = false, val message: String?)

data class CsrfToken(val token: String?)

/** What a screen may show right now. Next-station guidance is only shown for an applied, verified plan. */
data class Guidance(val showSchedule: Boolean, val message: String)

fun guidance(status: String?, available: Boolean, errorCode: String?, done: Boolean = false): Guidance = when {
    done -> Guidance(false, "所有檢查已完成")
    status == "ACTIVE" && available -> Guidance(true, "依目前的健檢排程")
    status == "REPLANNING" -> Guidance(false, "正在調整排程，暫停下一站指引")
    status == "REPLAN_FAILED" -> Guidance(false, "排程調整失敗（${errorCode ?: "未知"}），暫停下一站指引，請等待管理者重試")
    status == "COMPLETE" -> Guidance(false, "今日所有檢查已完成")
    status == "INITIAL_RUNNING" || status == "INITIAL_READY" -> Guidance(false, "管理者正在產生或選擇健檢排程")
    else -> Guidance(false, "健檢排程尚未套用")
}

/** Solver labels never call a FEASIBLE plan optimal. */
fun solverLabel(status: String?): String = when (status) {
    "OPTIMAL" -> "OPTIMAL（已證明最佳）"
    "FEASIBLE" -> "FEASIBLE（可行解，未證明最佳）"
    null -> "—"
    else -> status
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss")

fun clock(epochAt: String?, seconds: Int?): String = try {
    if (epochAt == null || seconds == null) "—" else OffsetDateTime.parse(epochAt).plusSeconds(seconds.toLong()).format(CLOCK)
} catch (_: Exception) {
    "—"
}
