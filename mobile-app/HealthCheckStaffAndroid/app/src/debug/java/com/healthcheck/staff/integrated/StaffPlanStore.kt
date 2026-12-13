package com.healthcheck.staff.integrated

import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2TaskGuard
import com.healthcheck.staff.v2.data.remote.RemoteStaffV2Repository
import com.healthcheck.staff.v2.data.remote.StaffV2Api
import com.healthcheck.staff.v2.data.remote.V2ApiFactory
import com.healthcheck.staff.v2.data.remote.V2AuthProvider

/**
 * V2.2: the plan-store connection of the station screen. P1／P4 reads and P2／P3 start／complete all use the staff's
 * one-click Bearer token through the formal [RemoteStaffV2Repository]; the token lives only in memory.
 */
class StaffPlanStore(
    val sessionId: String,
    val reader: RemoteStaffV2Repository,
    val writer: RemoteStaffV2Repository,
) {
    companion object {
        private val SESSION = Regex("[1-9][0-9]{0,18}")

        fun validSession(value: String?): Boolean = value != null && SESSION.matches(value)

        fun create(baseUrl: String, sessionId: String, auth: V2AuthProvider): StaffPlanStore {
            val url = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            val api = { V2ApiFactory.create(url, StaffV2Api::class.java, readTimeoutSeconds = 180) }
            val repository = RemoteStaffV2Repository(auth, planStoreEnabled = true, api = api)
            return StaffPlanStore(sessionId, repository, repository)
        }
    }
}

/** A P2／P3 command, kept after a network failure so it can be resent with the same idempotency key. */
data class PlanCommand(val row: MobileAssignment, val action: String, val guard: V2TaskGuard, val key: String)

private val planStoreText = mapOf(
    "STALE_PLAN" to "排程狀態已更新（可能剛調整、有人操作過，或這不是受檢者的下一項），已重新讀取，請再確認一次。",
    "PLAN_NOT_ACTIVE" to "排程調整中或尚未套用，暫停開始／完成。",
    "PREREQUISITES_NOT_MET" to "這項檢查的前置檢查尚未完成，暫時不能開始。",
    "ALREADY_STARTED" to "這項檢查已經開始，不會重複記錄。",
    "ALREADY_COMPLETED" to "這項檢查已經完成，不會重複記錄。",
    "NOT_STARTED" to "這項檢查尚未開始，不能直接完成。",
    "NOT_IN_PLAN" to "這項檢查不在目前的排程中，請重新讀取排程。",
    "IDEMPOTENCY_KEY_REUSED" to "這個操作識別已用於不同的操作，請重新操作一次。",
    "INVALID_TIME" to "伺服器記錄的實際時間不合法，這次操作沒有寫入。",
    "NOTHING_TO_REPLAN" to "還沒有任何完成紀錄，沒有可以重排的依據。",
    "WORK_IN_PROGRESS" to "還有檢查進行中，請等進行中的檢查完成後再重排。",
    "CANDIDATE_NOT_FOUND" to "這個重排候選已失效（可能有新的完成紀錄或已被取代），請重新產生。",
    "SESSION_NOT_FOUND" to "找不到今日健檢場次，請重新登入。",
)

/** Plain-language text for a P1–P6 failure; the code stays in parentheses for testing. Never claims success. */
fun planStoreMessage(e: V2Error): String = when (e) {
    is V2Error.Offline -> "網路中斷，無法確認是否送達。可以按「重送」，系統會用同一個操作識別，不會重複記錄。"
    is V2Error.Conflict -> planStoreText[e.code]?.let { "$it（${e.code}）" } ?: "排程狀態已變更，請重新讀取後再試。（${e.code ?: "CONFLICT"}）"
    is V2Error.Unprocessable -> planStoreText[e.code]?.let { "$it（${e.code}）" }
        ?: "求解或 Java 驗算沒有產生可用的候選，原有排程維持不變。（${e.code ?: "UNPROCESSABLE"}）"
    is V2Error.Server -> if (e.status == 429) "求解器正在處理另一個排程工作，請稍後再試。（SCHEDULER_BUSY）" else e.userMessage
    is V2Error.Forbidden -> "目前的登入身分無法執行此操作。（FORBIDDEN）"
    is V2Error.Unauthenticated -> "登入已逾時，請重新登入。（UNAUTHENTICATED）"
    is V2Error.NotFound -> "找不到這個場次或檢查項目。（NOT_FOUND）"
    else -> e.userMessage
}
