package com.healthcheck.patient.integrated

/**
 * V2.1 M2: what the patient reads on the main screen. Plain words only; error codes, HTTP status, solver and
 * Java-validation results go to [diagnostics]. Whether the next station may be shown still comes from [guidance],
 * so a station is only shown for an applied, verified plan.
 */
enum class Tone { OK, WAIT, PROBLEM }

data class PatientStatus(val showSchedule: Boolean, val tone: Tone, val headline: String, val detail: String?)

fun patientStatus(view: MobilePatient): PatientStatus {
    val done = view.totalCount > 0 && view.completedCount == view.totalCount
    val show = guidance(view.status, view.guidanceAvailable, view.errorCode, done).showSchedule
    return when {
        done -> PatientStatus(false, Tone.OK, "您的檢查都完成了", "請依現場人員的指示離場。")
        show && view.next != null -> PatientStatus(true, Tone.OK, "請前往下一站", null)
        show -> PatientStatus(true, Tone.WAIT, "目前沒有需要前往的站點", "請在原地稍候，有新的安排會自動顯示。")
        view.status == "REPLANNING" ->
            PatientStatus(false, Tone.WAIT, "正在重新安排檢查順序", "調整完成後會自動更新您的下一站，請在原地稍候。")
        view.nextStationStatus == "FAILED_PLAN_RETAINED" || view.status == "REPLAN_FAILED" ->
            PatientStatus(false, Tone.PROBLEM, "檢查順序暫時無法更新", "現場人員正在處理，請在原地稍候或洽詢服務台。")
        view.status == "INITIAL_RUNNING" || view.status == "INITIAL_READY" ->
            PatientStatus(false, Tone.WAIT, "正在準備今天的檢查順序", "排好後會自動顯示您的第一站。")
        view.status == "INITIAL_FAILED" ->
            PatientStatus(false, Tone.PROBLEM, "今天的檢查順序還沒準備好", "現場人員正在處理，請稍候。")
        view.status == "COMPLETE" -> PatientStatus(false, Tone.OK, "本場次的檢查已全部結束", null)
        else -> notActiveStatus() // NEW or an unknown status: no applied plan yet
    }
}

/** No applied plan (status NEW, or a PLAN_NOT_ACTIVE reply): wait, the screen updates by itself. */
fun notActiveStatus() =
    PatientStatus(false, Tone.WAIT, "檢查順序尚未開始安排", "排好後會自動顯示您的第一站，不需要重新登入。")

/**
 * V2.2: the next-station update after an exam is completed, from the server's nextStationStatus and job phase.
 * Null when no update is in progress. This is not the overall exam progress.
 */
fun nextStationUpdate(view: MobilePatient): String? {
    if (view.totalCount > 0 && view.completedCount == view.totalCount) return null
    return when (view.nextStationStatus) {
        "WAITING_FOR_REPLAN" -> "檢查已完成，等待排程調整"
        "REPLANNING" -> {
            val phase = view.progress?.takeIf { it.finishedAt == null }?.phase
            if (phase == "SUBMITTED" || phase == "PREPARING") "正在確認剩餘檢查項目" else "正在重新安排下一站"
        }
        else -> null
    }
}

/** The scheduling job in plain words: the real server phase and the server elapsed time, only while it runs. */
fun friendlyProgress(progress: MobileProgress?): String? {
    if (progress?.phase == null || progress.finishedAt != null) return null
    val what = when (progress.kind) { "INITIAL" -> "安排今天的檢查順序"; else -> "重新安排檢查順序" }
    val phase = when (progress.phase) {
        "SUBMITTED" -> "排隊中"; "PREPARING" -> "準備中"; "SOLVING" -> "計算中"; "VALIDATING" -> "確認結果中"; else -> "處理中"
    }
    return "系統正在$what（$phase，已經過 ${elapsedText(progress.elapsedMs)}）"
}

/** Development and test details, shown only when the diagnostics section is opened. */
fun diagnostics(state: PatientIntegratedState): List<String> {
    val lines = mutableListOf<String>()
    state.view?.let { view ->
        lines += "status ${view.status ?: "—"} · errorCode ${view.errorCode ?: "—"} · guidanceAvailable ${view.guidanceAvailable}"
        lines += "planVersion ${view.planVersion ?: "—"} · previous ${view.previousPlanVersion ?: "—"} · nextStationStatus ${view.nextStationStatus ?: "—"}"
        lines += "Solver ${solverLabel(view.solverStatus)} · Java 驗算 ${view.javaValidation ?: "—"}"
        lines += progressLines(view.progress)
    }
    state.lastVersion?.let { if (state.view == null) lines += "最後已知 planVersion $it" }
    if (state.planNotActive) lines += "最近一次讀取：409 PLAN_NOT_ACTIVE"
    state.failure?.let { lines += "最近一次失敗：$it" }
    if (state.link != Link.LIVE) lines += "連線 ${state.link} · 連續失敗 ${state.failures} 次"
    return lines
}

/** V2.2: pending exams in planned order (earliest start first); exams without a planned time keep their order last. */
fun pendingInPlanOrder(exams: List<MobileExam>?): List<MobileExam> =
    exams.orEmpty().filter { it.state != "COMPLETED" }.sortedWith(compareBy(nullsLast()) { it.startSec })

/** V2.2: completed exams in the order they were finished. */
fun completedInOrder(exams: List<MobileExam>?): List<MobileExam> =
    exams.orEmpty().filter { it.state == "COMPLETED" }.sortedWith(compareBy(nullsLast()) { it.completedSec })
