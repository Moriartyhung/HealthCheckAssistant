import Foundation

/// 工作人員 App 的 V2 資料介面（讀取＋站點操作；對應 Android StaffV2Repository）。
///
/// 實作：
/// - Demo：`InMemoryStaffV2Repository`（只在 Debug Build）。
/// - 正式：`RemoteStaffV2Repository`。目前沒有可信認證與可信站點身分，一律丟出 `V2Error.authUnavailable`；
///   Execution 讀取與所有寫入命令後端尚未開放，丟出 `V2Error.notImplemented`。都不會送出請求，也不會改用 Demo 資料。
public protocol StaffV2Repository: Sendable {
    func listSessions() async throws -> [V2Session]
    func listCheckpoints(sessionId: String) async throws -> [V2Checkpoint]
    func listOfferings(sessionId: String) async throws -> [V2Offering]
    func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition]
    /// 【未核定】顯示用受檢者名冊；正式資料來源待確認。
    func listPatients() async throws -> [DemoPatient]
    /// 02F-2 已實作 GET /api/v2/sessions/{sessionId}/visits（仍需可信身分與資料範圍）。
    func listVisits(sessionId: String) async throws -> [V2Visit]
    /// 02F-2 已實作 GET /api/v2/visits/{visitId}/tasks（仍需可信身分與資料範圍）。
    func listTasks(visitId: String) async throws -> [V2Task]
    /// 【草案】D01 GET /api/v2/tasks/{taskId}/executions（未實作）。
    func listExecutions(taskId: String) async throws -> [V2Execution]

    /// 【草案】POST /api/v2/visits/{visitId}/check-in（未實作）。
    func checkIn(visitId: String) async throws -> V2Visit
    /// 【草案】D04 POST /api/v2/tasks/{taskId}/executions（未實作）。
    func queueTask(taskId: String, offeringId: String) async throws -> V2Execution
    /// 【草案】D05 POST /api/v2/executions/{executionId}/start（未實作）。
    func startExecution(executionId: String) async throws -> V2Execution
    /// 【草案】D07 POST /api/v2/executions/{executionId}/complete（未實作）。
    func completeExecution(executionId: String) async throws -> V2Execution
    /// 【草案】D08 POST /api/v2/executions/{executionId}/abort（未實作）。
    func abortExecution(executionId: String, reason: String) async throws -> V2Execution
}

/// 正式 Repository（工作人員 App）。
/// - 沒有可信認證時，所有方法都丟出 `V2Error.authUnavailable`，不建立連線。
/// - main 已實作的唯讀端點（場次、檢查定義、站點、offering、Visit、Task）依實際契約呼叫。
/// - 尚未實作的讀取與所有寫入命令丟出 `V2Error.notImplemented`：不送請求、不假裝成功、不改用 Demo 資料。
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

    public func listVisits(sessionId: String) async throws -> [V2Visit] {
        let (header, client) = try authorized()
        return try await client.listVisits(authorization: header, sessionId: sessionId).items
    }

    public func listTasks(visitId: String) async throws -> [V2Task] {
        let (header, client) = try authorized()
        return try await client.listTasks(authorization: header, visitId: visitId).items
    }

    public func listExecutions(taskId: String) async throws -> [V2Execution] {
        try planned("D01 GET /api/v2/tasks/{taskId}/executions")
    }

    public func checkIn(visitId: String) async throws -> V2Visit {
        try planned("POST /api/v2/visits/{visitId}/check-in")
    }

    public func queueTask(taskId: String, offeringId: String) async throws -> V2Execution {
        try planned("D04 POST /api/v2/tasks/{taskId}/executions")
    }

    public func startExecution(executionId: String) async throws -> V2Execution {
        try planned("D05 POST /api/v2/executions/{executionId}/start")
    }

    public func completeExecution(executionId: String) async throws -> V2Execution {
        try planned("D07 POST /api/v2/executions/{executionId}/complete")
    }

    public func abortExecution(executionId: String, reason: String) async throws -> V2Execution {
        try planned("D08 POST /api/v2/executions/{executionId}/abort")
    }
}
