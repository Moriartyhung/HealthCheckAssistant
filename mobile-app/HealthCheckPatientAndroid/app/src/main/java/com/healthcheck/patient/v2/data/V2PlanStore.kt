package com.healthcheck.patient.v2.data

/**
 * V2 Plan-Store 執行紀錄（P4 GET api/v2/tasks/{taskId}/executions）的實際契約，
 * 對齊後端 OraclePlanStoreApiService.TaskExecutionsResponse。時間是相對場次 epoch 的秒數。
 * 後端只在 Plan-Store profile 提供；A2 起本機展示 profile 也提供。受檢者 App 只讀取，不送命令。
 */
data class V2PlanSlot(val taskId: String, val offeringId: String, val startSec: Int, val endSec: Int)

data class V2ExecutionView(
    val taskId: String,
    val status: String,
    val planVersion: String?,
    val plannedSlot: V2PlanSlot?,
    val startedSec: Int,
    val completedSec: Int?,
)

data class V2TaskExecutions(
    val taskId: String,
    val sessionId: String,
    val revision: Long,
    val status: String,
    val executions: List<V2ExecutionView>,
)
