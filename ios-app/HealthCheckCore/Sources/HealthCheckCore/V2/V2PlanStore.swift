import Foundation

/// V2 Plan-Store API（P1–P4）的實際契約，對齊後端 OraclePlanStoreApiService（與 Web planStoreApi.ts、Android V2PlanStore.kt 相同）。
/// 時間一律是相對場次 epoch 的秒數；revision 是整數，送回時放在 X-HC-State-Rev 標頭。
///
/// iOS 目前只定義型別與路徑；HTTP 實作留到 iOS 串接階段（低優先，需要 Mac 驗證）。
public enum V2PlanStoreEndpoints {
    /// P1 GET：目前計畫、已完成與進行中的檢查。
    public static let planState = "GET /api/v2/sessions/{sessionId}/plan-state"
    /// P4 GET：以 taskId 查詢執行紀錄（TaskExecutionsResponse）。
    public static let taskExecutions = "GET /api/v2/tasks/{taskId}/executions"
    /// P2 POST：開始檢查。以 taskId 為鍵、沒有本文。
    public static let startTask = "POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start"
    /// P3 POST：完成檢查。以 taskId 為鍵、沒有本文。
    public static let completeTask = "POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete"
    /// P2／P3 的 CSRF token（回應另帶 HC_V2_PLANSTORE_CSRF cookie）。
    public static let csrf = "GET /api/v2/plan-store/csrf"
    public static let stateRevHeader = "X-HC-State-Rev"
    public static let planVersionHeader = "X-HC-Plan-Version"
    public static let idempotencyKeyHeader = "Idempotency-Key"
    public static let csrfHeader = "X-HC-V2-CSRF"
    /// 後端只在 Plan-Store profile 提供；A2 起本機展示 profile 也提供。
    public static let availability = "Plan-Store profile；A2 起本機展示 profile 也提供"
}

public struct V2PlanSlot: Codable, Equatable, Sendable {
    public let taskId: String
    public let offeringId: String
    public let startSec: Int
    public let endSec: Int
}

public struct V2PlanView: Codable, Equatable, Sendable {
    public let version: String
    public let parentVersion: String?
    public let runId: String?
    public let solverStatus: String?
    public let javaValidation: String?
    public let slots: [V2PlanSlot]
}

/// 一筆執行：所在的計畫時段與實際時間。
public struct V2ExecutionView: Codable, Equatable, Sendable {
    public let taskId: String
    public let status: String
    public let planVersion: String?
    public let plannedSlot: V2PlanSlot?
    public let startedSec: Int
    public let completedSec: Int?
}

public struct V2PlanState: Codable, Equatable, Sendable {
    public let sessionId: String
    public let revision: Int64
    /// 場次開始時間；場次沒有開始時間時為 nil。
    public let epochAt: String?
    public let active: V2PlanView?
    public let planBasis: Int
    public let replanPending: Bool
    public let completed: [V2ExecutionView]
    public let inProgress: [V2ExecutionView]
}

public struct V2TaskExecutions: Codable, Equatable, Sendable {
    public let taskId: String
    public let sessionId: String
    public let revision: Int64
    public let status: String
    public let executions: [V2ExecutionView]
}

/// outcome 只有 APPLIED 或 REPLAYED；其他結果一律是錯誤回應（409／422）。
public struct V2TaskCommandResult: Codable, Equatable, Sendable {
    public let sessionId: String
    public let taskId: String
    public let outcome: String
    public let revision: Int64
    public let actualSec: Int
}

/// P2／P3 的樂觀鎖：stateRev 取自最近一次 P1／P4 的 revision；planVersion 為目前計畫版本（可省略）。
public struct V2TaskGuard: Equatable, Sendable {
    public let stateRev: Int64
    public let planVersion: String?

    public init(stateRev: Int64, planVersion: String?) {
        self.stateRev = stateRev
        self.planVersion = planVersion
    }
}
