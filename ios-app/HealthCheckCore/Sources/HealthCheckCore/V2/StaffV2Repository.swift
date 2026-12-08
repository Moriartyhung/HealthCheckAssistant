import Foundation

/// 工作人員 App 的 V2 資料介面（讀取＋站點操作；對應 Android StaffV2Repository）。
///
/// 實作：
/// - Demo：`InMemoryStaffV2Repository`（只在 Debug Build）。
/// - 正式：`RemoteStaffV2Repository`。目前沒有可信認證與可信站點身分，一律丟出 `V2Error.authUnavailable`；
///   P1–P4（Plan-Store）後端已實作但 iOS 尚未串接；報到 M4、排入 D04、中止 D08 屬 V2.1 待完成（後端尚未實作，未取消）。
///   都丟出 `V2Error.notImplemented`（訊息註明哪一種），不會送出請求，也不會改用 Demo 資料。
/// - 開始／完成的實際契約以 taskId 為鍵（P2／P3，見 `V2PlanStoreEndpoints`）；`startExecution`／`completeExecution`
///   只供 Demo 站點流程使用，iOS 串接階段改用 `startTask`／`completeTask`。
public protocol StaffV2Repository: Sendable {
    func listSessions() async throws -> [V2Session]
    func listCheckpoints(sessionId: String) async throws -> [V2Checkpoint]
    func listOfferings(sessionId: String) async throws -> [V2Offering]
    func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition]
    /// 【未核定】顯示用受檢者名冊；正式資料來源待確認。
    func listPatients() async throws -> [DemoPatient]
    /// 02F-2 已實作 GET /api/v2/sessions/{sessionId}/visits（仍需可信身分與資料範圍）。
    /// One page with the complete backend envelope.
    func listVisitPage(sessionId: String, page: Int, size: Int) async throws -> V2VisitList
    /// Aggregates all pages; rejects observable metadata drift and duplicate IDs.
    func listVisits(sessionId: String) async throws -> [V2Visit]
    /// 02F-2 已實作 GET /api/v2/visits/{visitId}/tasks（仍需可信身分與資料範圍）。
    /// One page with the complete backend envelope.
    func listTaskPage(visitId: String, page: Int, size: Int) async throws -> V2TaskList
    /// Aggregates all pages; rejects observable metadata drift and duplicate IDs.
    func listTasks(visitId: String) async throws -> [V2Task]
    /// Demo 站點流程用的執行紀錄（草案格式）。正式 P4 GET /api/v2/tasks/{taskId}/executions 的格式是 `V2TaskExecutions`。
    func listExecutions(taskId: String) async throws -> [V2Execution]

    /// 【草案】POST /api/v2/visits/{visitId}/check-in（未實作）。
    func checkIn(visitId: String) async throws -> V2Visit
    /// D04 排入站點：V2.1 待完成（後端尚未實作）。
    func queueTask(taskId: String, offeringId: String) async throws -> V2Execution
    /// Demo 站點流程的開始（以 executionId 操作）。實際後端契約是 P2（以 taskId 為鍵），見 `startTask`。
    func startExecution(executionId: String) async throws -> V2Execution
    /// Demo 站點流程的完成（以 executionId 操作）。實際後端契約是 P3（以 taskId 為鍵），見 `completeTask`。
    func completeExecution(executionId: String) async throws -> V2Execution
    /// D08 中止檢查：V2.1 待完成（後端尚未實作）。
    func abortExecution(executionId: String, reason: String) async throws -> V2Execution
}

/// 正式 Repository（工作人員 App）。
/// - 沒有可信認證時，所有方法都丟出 `V2Error.authUnavailable`，不建立連線。
/// - main 已實作的唯讀端點（場次、檢查定義、站點、offering、Visit、Task）依實際契約呼叫。
/// - P1–P4 尚未串接、V2.1 待完成的命令丟出 `V2Error.notImplemented`：不送請求、不假裝成功、不改用 Demo 資料。
public struct RemoteStaffV2Repository: StaffV2Repository {
    private let auth: V2AuthProvider
    private let baseURL: URL
    private let makeTransport: @Sendable () -> HTTPTransport

    public init(
        auth: V2AuthProvider,
        baseURL: URL,
        makeTransport: @escaping @Sendable () -> HTTPTransport = { URLSessionTransport() }
    ) {
        self.auth = auth
        self.baseURL = baseURL
        self.makeTransport = makeTransport
    }

    private func authorized() throws -> (header: String, client: V2ReadClient) {
        guard let header = auth.authorizationHeader() else { throw V2Error.authUnavailable }
        return (header, V2ReadClient(baseURL: baseURL, transport: makeTransport()))
    }

    private func planned<T>(_ endpoint: String) throws -> T {
        _ = try authorized()
        throw V2Error.notImplemented(endpoint: endpoint)
    }

    private func versionCode(_ header: String, _ client: V2ReadClient, _ sessionId: String) async throws -> String {
        try await client.getSession(authorization: header, sessionId: sessionId).versionCode
    }

    public func listSessions() async throws -> [V2Session] {
        let (header, client) = try authorized()
        return try await client.listSessions(authorization: header).items
    }

    public func listCheckpoints(sessionId: String) async throws -> [V2Checkpoint] {
        let (header, client) = try authorized()
        let version = try await versionCode(header, client, sessionId)
        return try await client.checkpoints(authorization: header, versionCode: version).items.map { V2Checkpoint($0) }
    }

    public func listOfferings(sessionId: String) async throws -> [V2Offering] {
        let (header, client) = try authorized()
        let version = try await versionCode(header, client, sessionId)
        return try await client.offerings(authorization: header, versionCode: version).items.map { V2Offering($0) }
    }

    public func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition] {
        let (header, client) = try authorized()
        let version = try await versionCode(header, client, sessionId)
        return try await client.examDefinitions(authorization: header, versionCode: version).items
    }

    public func listPatients() async throws -> [DemoPatient] {
        try planned("受檢者名冊（未規劃）")
    }

    public func listVisitPage(sessionId: String, page: Int = 0, size: Int = 20) async throws -> V2VisitList {
        let (header, client) = try authorized()
        return try await client.listVisits(authorization: header, sessionId: sessionId, page: page, size: size)
    }

    public func listVisits(sessionId: String) async throws -> [V2Visit] {
        let (header, client) = try authorized()
        return try await V2Pagination.collect { page, size in
            try await client.listVisits(authorization: header, sessionId: sessionId, page: page, size: size)
        }
    }

    public func listTaskPage(visitId: String, page: Int = 0, size: Int = 20) async throws -> V2TaskList {
        let (header, client) = try authorized()
        return try await client.listTasks(authorization: header, visitId: visitId, page: page, size: size)
    }

    public func listTasks(visitId: String) async throws -> [V2Task] {
        let (header, client) = try authorized()
        return try await V2Pagination.collect { page, size in
            try await client.listTasks(authorization: header, visitId: visitId, page: page, size: size)
        }
    }

    public func listExecutions(taskId: String) async throws -> [V2Execution] {
        try planned("P4 \(V2PlanStoreEndpoints.taskExecutions)（後端已實作；iOS 尚未串接）")
    }

    public func checkIn(visitId: String) async throws -> V2Visit {
        try planned("M4 POST /api/v2/visits/{visitId}/check-in（V2.1 待完成）")
    }

    public func queueTask(taskId: String, offeringId: String) async throws -> V2Execution {
        try planned("D04 POST /api/v2/tasks/{taskId}/executions（V2.1 待完成）")
    }

    public func startExecution(executionId: String) async throws -> V2Execution {
        try planned("P2 \(V2PlanStoreEndpoints.startTask)（以 taskId 為鍵；iOS 尚未串接）")
    }

    public func completeExecution(executionId: String) async throws -> V2Execution {
        try planned("P3 \(V2PlanStoreEndpoints.completeTask)（以 taskId 為鍵；iOS 尚未串接）")
    }

    public func abortExecution(executionId: String, reason: String) async throws -> V2Execution {
        try planned("D08 POST /api/v2/executions/{executionId}/abort（V2.1 待完成）")
    }
}

/// P1–P4 的 taskId 版本（實際後端契約）。iOS 串接階段才會有 HTTP 實作；目前一律丟出 `notImplemented`，不送請求。
/// 以 extension 提供，不改既有 protocol requirement，避免影響目前無法在 Mac 以外驗證的 Demo 實作。
public extension StaffV2Repository {
    func planState(sessionId: String) async throws -> V2PlanState {
        throw V2Error.notImplemented(endpoint: "P1 \(V2PlanStoreEndpoints.planState)（後端已實作；iOS 尚未串接）")
    }

    func taskExecutions(taskId: String) async throws -> V2TaskExecutions {
        throw V2Error.notImplemented(endpoint: "P4 \(V2PlanStoreEndpoints.taskExecutions)（後端已實作；iOS 尚未串接）")
    }

    func startTask(sessionId: String, taskId: String, stateGuard: V2TaskGuard?) async throws -> V2TaskCommandResult {
        throw V2Error.notImplemented(endpoint: "P2 \(V2PlanStoreEndpoints.startTask)（後端已實作；iOS 尚未串接）")
    }

    func completeTask(sessionId: String, taskId: String, stateGuard: V2TaskGuard?) async throws -> V2TaskCommandResult {
        throw V2Error.notImplemented(endpoint: "P3 \(V2PlanStoreEndpoints.completeTask)（後端已實作；iOS 尚未串接）")
    }
}

public extension StaffV2Repository {
    func listTaskPage(visitId: String) async throws -> V2TaskList {
        try await listTaskPage(visitId: visitId, page: 0, size: 20)
    }

    /// Use known Visit/session context whenever available; Tasks have no patientId.
    func listTaskPage(visit: V2Visit, session: V2Session, page: Int = 0, size: Int = 20) async throws -> V2TaskList {
        try V2Pagination.requireContext(visit: visit, session: session)
        let result = try await listTaskPage(visitId: visit.visitId, page: page, size: size)
        try V2Pagination.requireContext(result, visit: visit, session: session)
        return result
    }

    func listTasks(visit: V2Visit, session: V2Session) async throws -> [V2Task] {
        try await V2Pagination.collect { page, size in
            try await listTaskPage(visit: visit, session: session, page: page, size: size)
        }
    }
}

public extension StaffV2Repository {
    func listVisitPage(sessionId: String) async throws -> V2VisitList {
        try await listVisitPage(sessionId: sessionId, page: 0, size: 20)
    }

    func listVisits(session: V2Session) async throws -> [V2Visit] {
        try await V2Pagination.collect { page, size in
            try await listVisitPage(session: session, page: page, size: size)
        }
    }

    func listVisitPage(session: V2Session, page: Int = 0, size: Int = 20) async throws -> V2VisitList {
        let result = try await listVisitPage(sessionId: session.sessionId, page: page, size: size)
        guard result.rulesetId == session.rulesetId, result.versionCode == session.versionCode else {
            throw V2Error.server(status: 200)
        }
        return result
    }
}
