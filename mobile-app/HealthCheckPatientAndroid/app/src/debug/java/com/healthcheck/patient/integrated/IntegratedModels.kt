package com.healthcheck.patient.integrated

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
    val solverStatus: String?, val javaValidation: String?,
) {
    fun synthetic() = dataClass == "SYNTHETIC" && publicationStatus == "NOT_PUBLISHED"
}

data class MobileStation(
    val dataClass: String?, val publicationStatus: String?, val epochAt: String?, val status: String?,
    val errorCode: String?, val planVersion: String?, val guidanceAvailable: Boolean = false,
    val station: MobileStationRef?, val assignments: List<MobileAssignment>?, val completedHere: Int = 0,
    val solverStatus: String?, val javaValidation: String?,
) {
    fun synthetic() = dataClass == "SYNTHETIC" && publicationStatus == "NOT_PUBLISHED"
}

data class MobileDirectory(
    val dataClass: String?, val publicationStatus: String?, val patientIds: List<String>?,
    val stations: List<MobileStationRef>?,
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
    status == "ACTIVE" && available -> Guidance(true, "依目前已驗算的排程")
    status == "REPLANNING" -> Guidance(false, "正在重新排程，暫停下一站指引")
    status == "REPLAN_FAILED" -> Guidance(false, "重排失敗（${errorCode ?: "未知"}），暫停下一站指引，請等待管理端重試")
    status == "COMPLETE" -> Guidance(false, "本場次所有檢查已完成")
    status == "INITIAL_RUNNING" || status == "INITIAL_READY" -> Guidance(false, "管理端正在產生或確認初始排程")
    else -> Guidance(false, "尚未套用展示排程")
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
