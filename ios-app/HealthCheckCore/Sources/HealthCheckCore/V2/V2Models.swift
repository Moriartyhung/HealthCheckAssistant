import Foundation

/*
 * V2 資料模型（iOS Patient／Staff 共用；正式 Repository 與 Debug 版 Demo 共用）。
 *
 * - Session／Readiness／ExamDefinition 對齊後端 main 已實作的 DTO（backend/.../v2/session/dto、definition/dto）。
 * - Visit／Task 對齊 docs/v2/phase-02f/08_visit_task_shared_api_contract.md（Phase 02F-2 已實作的兩個 GET）。
 * - Execution 仍是 03_frontend_shared_api_contract.md 的「草案」，後端尚未實作，只供 Demo。
 * - 所有 ID、revision、rowVersion、occurrenceNo、attemptNo 一律用 String（NUMBER(19) 不可轉成數字）。
 * - 時間保留後端回傳的 ISO-offset 字串；null 保持 nil，不以空字串或今天補值。
 * - 欄位名稱與後端 JSON 完全相同，不自行改名。
 */

public struct V2Blocker: Codable, Equatable, Sendable {
    public var code: String
    public var feature: String
    public var field: String
    public var severity: String
}

/// ReadinessResponse
public struct V2Readiness: Codable, Equatable, Sendable {
    public var sessionId: String
    public var rulesetStatus: String
    public var stateRev: String
    public var rowVersion: String
    public var activeCalRev: String?
    public var evaluatedAt: String
    public var canSaveDraft: Bool
    public var canRegisterVisit: Bool
    public var canOpen: Bool
    public var canExecute: Bool
    public var schedulingReady: Bool
    public var blockers: [V2Blocker]
    public var assessmentStatus: String
}

/// SessionResponse
public struct V2Session: Codable, Equatable, Sendable, Identifiable {
    public var sessionId: String
    public var sessionCode: String
    public var rulesetId: String
    public var versionCode: String
    public var mode: String
    public var status: String
    public var startsAt: String?
    public var endsAt: String?
    public var timezoneRegion: String
    public var activeCalRev: String?
    public var stateRev: String
    public var rowVersion: String
    /// LocalDate，例 "2026-11-02"
    public var localDate: String?
    public var readiness: V2Readiness

    public var id: String { sessionId }
}

/// ExamDefinitionResponse
public struct V2ExamDefinition: Codable, Equatable, Sendable, Identifiable {
    public var rulesetId: String
    public var examDefId: String
    public var examCode: String
    public var examName: String
    public var kind: String
    public var flowRole: String
    public var fastingMode: String
    public var minFastSec: Int64?

    public var id: String { examDefId }
}

/// VisitResponse（HC_VISIT）；契約沒有姓名欄位。
public struct V2Visit: Codable, Equatable, Sendable, Identifiable {
    public var visitId: String
    public var sessionId: String
    public var rulesetId: String
    /// opaque 識別，不是數字
    public var patientId: String
    public var occurrenceNo: String
    public var flowMode: String
    public var status: String
    public var arrivalSeq: String?
    public var checkedInAt: String?
    public var releaseAt: String?
    public var dueAt: String?
    public var mobilityProfile: String?
    public var rowVersion: String

    public var id: String { visitId }
}

/// TaskResponse（HC_VISIT_EXAM，附同版 examCode／examName）。
public struct V2Task: Codable, Equatable, Sendable, Identifiable {
    public var taskId: String
    public var visitId: String
    public var sessionId: String
    public var rulesetId: String
    public var examDefId: String
    public var examCode: String
    /// 檢查名稱，不是病人姓名
    public var examName: String
    public var occurrenceNo: String
    public var variantCode: String
    /// 僅 Y/N 映射成 boolean；非 boolean 會解碼失敗（不會當成 false）。
    public var required: Bool
    public var status: String
    public var earliestStartAt: String?
    public var latestEndAt: String?
    public var completedAt: String?
    public var sourceKind: String
    public var rowVersion: String

    public var id: String { taskId }
}

/// 【草案】HC_EXECUTION；後端尚未實作，只供 Demo。
public struct V2Execution: Codable, Equatable, Sendable, Identifiable {
    public var executionId: String
    public var taskId: String
    public var visitId: String
    public var sessionId: String
    public var rulesetId: String
    public var examDefId: String
    public var offeringId: String?
    public var attemptNo: String
    public var status: String
    public var queuedAt: String?
    public var startedAt: String?
    public var endedAt: String?
    public var sourceKind: String
    public var rowVersion: String

    public var id: String { executionId }
}

/// 顯示用受檢者名冊項目；正式資料來源尚未核定（Android DTO 清單 #1、#11），目前只有 Demo 提供。
public struct DemoPatient: Codable, Equatable, Sendable, Identifiable, Hashable {
    public var patientId: String
    public var displayName: String

    public var id: String { patientId }

    public init(patientId: String, displayName: String) {
        self.patientId = patientId
        self.displayName = displayName
    }
}

// MARK: - 集合回應

/// GET /api/v2/sessions（SessionListResponse）
public struct V2SessionPage: Codable, Equatable, Sendable {
    public var items: [V2Session]
    public var total: Int64
    public var page: Int
    public var size: Int
}

/// GET /api/v2/rulesets/{versionCode}/…（DefinitionListResponse）
public struct V2Collection<Item: Codable & Equatable & Sendable>: Codable, Equatable, Sendable {
    public var items: [Item]
    public var total: Int64
    public var versionCode: String
    public var rulesetStatus: String
    public var previewOnly: Bool
}

/// GET /api/v2/sessions/{sessionId}/visits（VisitListResponse）
public struct V2VisitList: Codable, Equatable, Sendable {
    public var sessionId: String
    public var rulesetId: String
    public var versionCode: String
    public var items: [V2Visit]
    public var total: Int64
    public var page: Int
    public var size: Int
}

/// GET /api/v2/visits/{visitId}/tasks（TaskListResponse）
public struct V2TaskList: Codable, Equatable, Sendable {
    public var visitId: String
    public var sessionId: String
    public var rulesetId: String
    public var versionCode: String
    public var items: [V2Task]
    public var total: Int64
    public var page: Int
    public var size: Int
}

/// V2ErrorResponse；畫面只使用 code，不顯示後端原始 message。
public struct V2ErrorResponse: Codable, Equatable, Sendable {
    public var code: String?
    public var message: String?
    public var requestId: String?
    public var details: [String]?
}

// MARK: - 列舉（值依 V2000_003_checks.sql，與 docs/v2/contracts/v2-enums.json 一致）

public enum SessionStatus {
    public static let draft = "DRAFT"
    public static let open = "OPEN"
    public static let closed = "CLOSED"
    public static let archived = "ARCHIVED"
    public static let all = [draft, open, closed, archived]
}

public enum VisitStatus {
    public static let planned = "PLANNED"
    public static let checkedIn = "CHECKED_IN"
    public static let finished = "FINISHED"
    public static let cancelled = "CANCELLED"
    public static let archived = "ARCHIVED"
    public static let all = [planned, checkedIn, finished, cancelled, archived]
}

public enum TaskStatus {
    public static let pending = "PENDING"
    public static let queued = "QUEUED"
    public static let inProgress = "IN_PROGRESS"
    public static let completed = "COMPLETED"
    public static let cancelled = "CANCELLED"
    public static let skipped = "SKIPPED"
    public static let all = [pending, queued, inProgress, completed, cancelled, skipped]
}

public enum ExecutionStatus {
    public static let queued = "QUEUED"
    public static let inProgress = "IN_PROGRESS"
    public static let completed = "COMPLETED"
    public static let aborted = "ABORTED"
    public static let all = [queued, inProgress, completed, aborted]
}

public enum V2Enums {
    public static let rulesetStatus = ["DRAFT", "APPROVED", "RETIRED", "ARCHIVE"]
    public static let flowMode = ["ADVANCED", "LEGACY_COMPAT", "ARCHIVE"]
    public static let variantCode = ["UNKNOWN", "GENERAL", "ABDOMEN"]
    public static let sourceKind = ["LIVE", "LEGACY_IMPORT"]
    public static let flowRole = ["FIRST", "NORMAL", "LAST"]
    public static let examKind = ["EXAM", "SERVICE"]
    public static let fastingMode = ["UNKNOWN", "NONE", "REQUIRED"]
}

// MARK: - 保守開關

public extension V2Session {
    /// DRAFT、規則未核可或 readiness 未回報可用時一律不可登記（即使旗標矛盾）。最終裁決在伺服器。
    var canRegisterVisit: Bool {
        status == SessionStatus.open && readiness.rulesetStatus == "APPROVED" && readiness.canRegisterVisit
    }

    /// DRAFT、規則未核可或 readiness 未回報可用時一律不可執行。最終裁決在伺服器。
    var canExecute: Bool {
        status == SessionStatus.open && readiness.rulesetStatus == "APPROVED" && readiness.canExecute
    }
}

/// V2 ID 規則：1～19 位正十進位字串，無前導 0（08_visit_task_shared_api_contract.md）。
public enum V2ID {
    public static func isValid(_ value: String) -> Bool {
        value.range(of: "^[1-9][0-9]{0,18}$", options: .regularExpression) != nil
    }

    /// 比較十進位字串大小（不轉成數字，避免溢位）。
    public static func numericLess(_ a: String, _ b: String) -> Bool {
        a.count != b.count ? a.count < b.count : a < b
    }
}
