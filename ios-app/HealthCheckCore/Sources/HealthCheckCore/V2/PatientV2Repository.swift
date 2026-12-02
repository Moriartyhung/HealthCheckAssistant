import Foundation

/// 受檢者 App 的 V2 讀取介面（對應 Android `PatientV2Repository`）。
///
/// 實作：
/// - Demo：`InMemoryPatientV2Repository`（只在 Debug Build）。
/// - 正式：`RemotePatientV2Repository`。目前沒有經核定的可信認證，一律丟出 `V2Error.authUnavailable`，
///   不會送出請求，也不會改用 Demo 資料。
public protocol PatientV2Repository: Sendable {
    func listSessions() async throws -> [V2Session]
    func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition]
    /// 【未核定】顯示用受檢者名冊；正式資料來源待確認。
    func listPatients() async throws -> [DemoPatient]
    /// 【未核定】依受檢者找登記。main 的 visits API 只支援依場次列出（不接受 patientId query）。
    func findVisits(patientId: String) async throws -> [V2Visit]
    /// 02F-2 已實作 GET /api/v2/visits/{visitId}/tasks（仍需可信身分與資料範圍）。
    /// One page with the complete backend envelope.
    func listTaskPage(visitId: String, page: Int, size: Int) async throws -> V2TaskList
    /// Aggregates all pages; rejects observable metadata drift and duplicate IDs.
    func listTasks(visitId: String) async throws -> [V2Task]
    /// Demo 畫面用的執行紀錄（草案格式）。正式 P4 GET /api/v2/tasks/{taskId}/executions 的格式是 `V2TaskExecutions`，
    /// 後端已實作（Plan-Store profile），iOS 尚未串接。
    func listExecutions(taskId: String) async throws -> [V2Execution]
}

/// 正式 Repository。
/// - 沒有可信認證（`V2AuthProvider` 回 nil）時，所有方法都丟出 `V2Error.authUnavailable`，不建立連線。
/// - main 已實作的端點依實際契約呼叫；尚未實作的端點丟出 `V2Error.notImplemented`，不送請求、不改用 Demo 資料。
/// - transport 延遲建立：沒有認證時永遠不會建立 URLSession。
public struct RemotePatientV2Repository: PatientV2Repository {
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

    public func listSessions() async throws -> [V2Session] {
        let (header, client) = try authorized()
        return try await client.listSessions(authorization: header).items
    }

    public func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition] {
        let (header, client) = try authorized()
        let session = try await client.getSession(authorization: header, sessionId: sessionId)
        return try await client.examDefinitions(authorization: header, versionCode: session.versionCode).items
    }

    public func listPatients() async throws -> [DemoPatient] {
        _ = try authorized()
        throw V2Error.notImplemented(endpoint: "#11 受檢者名冊（V2.1 待完成）")
    }

    public func findVisits(patientId: String) async throws -> [V2Visit] {
        _ = try authorized()
        throw V2Error.notImplemented(endpoint: "依受檢者查詢登記（契約只支援 GET /api/v2/sessions/{sessionId}/visits）")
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
        _ = try authorized()
        throw V2Error.notImplemented(endpoint: "P4 \(V2PlanStoreEndpoints.taskExecutions)（後端已實作；iOS 尚未串接）")
    }
}

public extension PatientV2Repository {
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
