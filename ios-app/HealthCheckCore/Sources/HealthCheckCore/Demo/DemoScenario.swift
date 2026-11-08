#if DEBUG
import Foundation

/// Debug 版的資料情境，用來在 Simulator 上檢查各種畫面狀態（Debug 限定，Release 沒有此型別）。
/// `official` 會使用正式 Repository；因為沒有可信認證，它會顯示「正式 API 未啟用」，不會連線也不會改用 Demo 資料。
public enum DemoScenario: String, CaseIterable, Identifiable, Sendable {
    case normal
    case empty
    case offline
    case forbidden
    case conflict
    case server
    case official

    public var id: String { rawValue }

    /// Patient App 使用的六種情境（與 Android Patient 相同）。
    public static let patientCases: [DemoScenario] = [.normal, .empty, .offline, .forbidden, .server, .official]
    /// Staff App 使用的六種情境（與 Android Staff 相同，下一階段使用）。
    public static let staffCases: [DemoScenario] = [.normal, .forbidden, .conflict, .offline, .server, .official]

    public var patientLabel: String {
        switch self {
        case .normal: return "Demo 資料"
        case .empty: return "無資料"
        case .offline: return "網路離線"
        case .forbidden: return "權限不足 403"
        case .conflict: return "資料衝突 409"
        case .server: return "伺服器錯誤 500"
        case .official: return "正式 API"
        }
    }

    public var staffLabel: String {
        switch self {
        case .forbidden: return "操作未授權 403"
        default: return patientLabel
        }
    }

    /// 建立受檢者 Repository。`official` 使用正式實作＋`NoTrustedV2Auth`，一律拒絕且不建立連線。
    public func makePatientRepository(baseURL: URL) -> PatientV2Repository {
        switch self {
        case .normal:
            return InMemoryPatientV2Repository()
        case .official:
            return RemotePatientV2Repository(auth: NoTrustedV2Auth(), baseURL: baseURL)
        default:
            return ScenarioPatientV2Repository(delegate: InMemoryPatientV2Repository(), scenario: self)
        }
    }
}

/// 依情境模擬空資料或錯誤（只在 Debug 版）。
public struct ScenarioPatientV2Repository: PatientV2Repository {
    private let delegate: PatientV2Repository
    private let scenario: DemoScenario

    public init(delegate: PatientV2Repository, scenario: DemoScenario) {
        self.delegate = delegate
        self.scenario = scenario
    }

    private var isEmpty: Bool { scenario == .empty }

    private func failure() -> V2Error {
        switch scenario {
        case .offline: return .offline
        case .forbidden: return .forbidden
        case .conflict: return .conflict(code: "STALE_ROW_VERSION")
        case .server: return .server(status: 500)
        case .normal, .empty, .official: return .server(status: -1)
        }
    }

    public func listSessions() async throws -> [V2Session] {
        if isEmpty { return [] }
        throw failure()
    }

    public func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition] {
        if isEmpty { return [] }
        throw failure()
    }

    public func listPatients() async throws -> [DemoPatient] {
        if isEmpty { return try await delegate.listPatients() }
        throw failure()
    }

    public func findVisits(patientId: String) async throws -> [V2Visit] {
        if isEmpty { return [] }
        throw failure()
    }

    public func listTaskPage(visitId: String, page: Int, size: Int) async throws -> V2TaskList {
        if isEmpty {
            var result = try await delegate.listTaskPage(visitId: visitId, page: page, size: size)
            result.items = []
            result.total = 0
            return result
        }
        throw failure()
    }

    public func listTasks(visitId: String) async throws -> [V2Task] {
        if isEmpty { return [] }
        throw failure()
    }

    public func listExecutions(taskId: String) async throws -> [V2Execution] {
        if isEmpty { return [] }
        throw failure()
    }
}
#endif
