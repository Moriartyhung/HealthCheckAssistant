package com.healthcheck.patient.v2.ui

/** 狀態代碼的繁中說明；未知代碼原樣顯示，不猜測翻譯。 */
object V2Labels {
    fun session(status: String) = mapOf(
        "DRAFT" to "DRAFT — 準備中，尚未開場", "OPEN" to "OPEN — 模擬開場（Demo）",
        "CLOSED" to "CLOSED — 已結束", "ARCHIVED" to "ARCHIVED — 已封存",
    )[status] ?: status

    fun visit(status: String) = mapOf(
        "PLANNED" to "已登記（尚未報到）", "CHECKED_IN" to "已報到", "FINISHED" to "已完成受檢",
        "CANCELLED" to "已取消", "ARCHIVED" to "封存",
    )[status] ?: status

    fun task(status: String) = mapOf(
        "PENDING" to "待檢查", "QUEUED" to "排隊中", "IN_PROGRESS" to "檢查中",
        "COMPLETED" to "已完成", "CANCELLED" to "已取消", "SKIPPED" to "已略過",
    )[status] ?: status

    fun flowRole(role: String?) = when (role) {
        "FIRST" -> "首站服務"; "LAST" -> "末站服務"; "NORMAL" -> "一般檢查"; null -> "—"; else -> role
    }

    fun variant(code: String) = mapOf("UNKNOWN" to "未確定", "GENERAL" to "一般", "ABDOMEN" to "腹部")[code] ?: code

    fun blocker(code: String) = mapOf(
        "RULESET_NOT_APPROVED" to "規則版本尚未核可", "SESSION_DATE_MISSING" to "開始日期與時間未提供",
        "SESSION_END_MISSING" to "結束時間未提供", "CALENDAR_UNPUBLISHED" to "營運日曆尚未發布",
        "CAPACITY_UNCONFIRMED" to "站點容量尚未確認", "SOLVER_NOT_IMPLEMENTED" to "排程求解尚未實作（V2.1）",
    )[code] ?: "未識別條件：$code"

    fun feature(code: String) = mapOf(
        "OPEN" to "開場", "REGISTER_VISIT" to "受檢者登記", "EXECUTE" to "檢查執行", "SCHEDULE" to "排程", "SAVE_DRAFT" to "準備容器寫入",
    )[code] ?: code

    /** ISO-offset 只顯示「日期 時:分」；null 顯示破折號，不補值。 */
    fun time(value: String?) = value?.replace('T', ' ')?.take(16) ?: "—"
}
