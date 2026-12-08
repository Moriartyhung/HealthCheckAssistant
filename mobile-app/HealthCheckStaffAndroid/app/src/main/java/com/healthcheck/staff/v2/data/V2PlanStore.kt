package com.healthcheck.staff.v2.data

/**
 * V2 Plan-Store API（P1–P4）的實際契約，對齊後端 OraclePlanStoreApiService 的回應型別。
 * 時間一律是相對場次 epoch 的秒數；revision 是整數（JSON number），送回時放在 X-HC-State-Rev 標頭。
 *
 * - P1 GET  api/v2/sessions/{sessionId}/plan-state              → [V2PlanState]
 * - P4 GET  api/v2/tasks/{taskId}/executions                    → [V2TaskExecutions]
 * - P2 POST api/v2/sessions/{sessionId}/tasks/{taskId}/start     → [V2TaskCommandResult]（無本文）
 * - P3 POST api/v2/sessions/{sessionId}/tasks/{taskId}/complete  → [V2TaskCommandResult]（無本文）
 *
 * 後端只在 Plan-Store profile 提供這些路徑；A2 起本機展示 profile 也提供。
 */
data class V2PlanSlot(val taskId: String, val offeringId: String, val startSec: Int, val endSec: Int)

data class V2PlanView(
    val version: String,
    val parentVersion: String?,
    val runId: String?,
    val solverStatus: String?,
    val javaValidation: String?,
    val slots: List<V2PlanSlot>,
)

/** 一筆執行：所在的計畫時段與實際時間。 */
data class V2ExecutionView(
    val taskId: String,
    val status: String,
    val planVersion: String?,
    val plannedSlot: V2PlanSlot?,
    val startedSec: Int,
    val completedSec: Int?,
)

data class V2PlanState(
    val sessionId: String,
    val revision: Long,
    /** 場次開始時間；場次沒有開始時間時為 null。 */
    val epochAt: String?,
    val active: V2PlanView?,
    val planBasis: Int,
    val replanPending: Boolean,
    val completed: List<V2ExecutionView>,
    val inProgress: List<V2ExecutionView>,
)

data class V2TaskExecutions(
    val taskId: String,
    val sessionId: String,
    val revision: Long,
    val status: String,
    val executions: List<V2ExecutionView>,
)

/** outcome 只有 APPLIED 或 REPLAYED；其他結果一律是錯誤回應（409／422）。 */
data class V2TaskCommandResult(val sessionId: String, val taskId: String, val outcome: String, val revision: Long, val actualSec: Int)

/** P2／P3 的樂觀鎖：stateRev 取自最近一次 P1／P4 的 revision；planVersion 為目前計畫版本（可省略）。 */
data class V2TaskGuard(val stateRev: Long, val planVersion: String?)

object V2PlanStoreHeaders {
    const val STATE_REV = "X-HC-State-Rev"
    const val PLAN_VERSION = "X-HC-Plan-Version"
    const val IDEMPOTENCY_KEY = "Idempotency-Key"
    const val CSRF = "X-HC-V2-CSRF"
    const val CSRF_COOKIE = "HC_V2_PLANSTORE_CSRF"
}

/** V2.1 A3 P5：伺服器求解並經 Java 驗算的重排候選（未套用、未發布）。 */
data class V2ReplanCandidate(
    val dataClass: String,
    val publicationStatus: String,
    val sessionId: String,
    val outcome: String,
    val baseRevision: Long,
    val baseVersion: String?,
    val candidateVersion: String,
    val solverStatus: String?,
    val javaValidation: String,
    val slots: List<V2PlanSlot>,
)

/** V2.1 A3 P6：套用候選後的新版本與 revision。 */
data class V2PlanActivation(
    val dataClass: String,
    val sessionId: String,
    val outcome: String,
    val version: String,
    val parentVersion: String?,
    val revision: Long,
)
