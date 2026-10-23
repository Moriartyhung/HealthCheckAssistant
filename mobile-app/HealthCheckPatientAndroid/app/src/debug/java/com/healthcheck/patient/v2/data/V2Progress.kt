package com.healthcheck.patient.v2.data

/**
 * 【前端暫定計算，待後端確認是否由伺服器提供】
 * 分子：required 且 COMPLETED；分母：required 且不是 CANCELLED。
 */
data class V2Progress(val requiredCompleted: Int, val requiredTotal: Int) {
    val percent: Int get() = if (requiredTotal == 0) 0 else requiredCompleted * 100 / requiredTotal
    val fraction: Float get() = if (requiredTotal == 0) 0f else requiredCompleted.toFloat() / requiredTotal
}

fun computeProgress(tasks: List<V2Task>): V2Progress {
    val counted = tasks.filter { it.required && it.status != TaskStatus.CANCELLED }
    return V2Progress(counted.count { it.status == TaskStatus.COMPLETED }, counted.size)
}

/** 尚未完成的必做項目（提醒用）。 */
fun pendingRequiredTasks(tasks: List<V2Task>): List<V2Task> =
    tasks.filter { it.required && it.status !in setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED, TaskStatus.SKIPPED) }
