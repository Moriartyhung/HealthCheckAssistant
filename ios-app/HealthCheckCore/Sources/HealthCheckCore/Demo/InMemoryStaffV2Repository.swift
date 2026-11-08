#if DEBUG
import Foundation

/// Demo 業務規則拒絕（對應未來 API 的 409／422）；message 為可直接顯示的繁中說明。Debug 限定。
public struct V2RuleError: Error, Equatable, Sendable {
    public let code: String
    public let message: String

    public init(_ code: String, _ message: String) {
        self.code = code
        self.message = message
    }
}

/// `StaffV2Repository` 的 Demo 實作（對應 Android InMemoryStaffV2Repository）。
/// 資料只存在這個 actor 的記憶體中，重新建立即重設；不發出網路請求、不呼叫任何正式 V2 API、不寫入持久儲存或檔案。
///
/// 標示「暫定（PROVISIONAL）」的流程規則只供展示，尚未獲後端核定，不是正式業務規格。
public actor InMemoryStaffV2Repository: StaffV2Repository {
    private var sessions = DemoV2Data.sessions
    private var visits = DemoV2Data.visits
    private var tasks = DemoV2Data.tasks
    private var executions = DemoV2Data.executions
    private var seq = 100
    private let now: @Sendable () -> String

    public init(now: @escaping @Sendable () -> String = InMemoryStaffV2Repository.taipeiNow) {
        self.now = now
    }

    /// 目前時間（+08:00），格式同後端 ISO-offset。
    public static let taipeiNow: @Sendable () -> String = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 8 * 3600)
        formatter.dateFormat = "yyyy-MM-dd'T'HH:mm:ssXXX"
        return formatter.string(from: Date())
    }

    // MARK: 內部工具

    private func nextId(_ prefix: String) -> String {
        seq += 1
        return "\(prefix)\(seq)"
    }

    private func bump(_ rev: String) -> String {
        // Demo 的 revision 都很小，以 Int 遞增即可；正式資料不在此計算。
        String((Int(rev) ?? 0) + 1)
    }

    private func session(_ id: String) throws -> V2Session {
        guard let s = sessions.first(where: { $0.sessionId == id }) else { throw V2RuleError("SESSION_NOT_FOUND", "找不到此 Demo 場次。") }
        return s
    }

    private func visit(_ id: String) throws -> V2Visit {
        guard let v = visits.first(where: { $0.visitId == id }) else { throw V2RuleError("VISIT_NOT_FOUND", "找不到此受檢者登記。") }
        return v
    }

    private func task(_ id: String) throws -> V2Task {
        guard let t = tasks.first(where: { $0.taskId == id }) else { throw V2RuleError("TASK_NOT_FOUND", "找不到此檢查項目。") }
        return t
    }

    private func execution(_ id: String) throws -> V2Execution {
        guard let e = executions.first(where: { $0.executionId == id }) else { throw V2RuleError("EXECUTION_NOT_FOUND", "找不到此執行紀錄。") }
        return e
    }

    private func flowRole(_ t: V2Task) -> String {
        DemoV2Data.examDefinitions.first { $0.examDefId == t.examDefId }?.flowRole ?? "NORMAL"
    }

    private func requireExecutable(_ sessionId: String) throws {
        guard try session(sessionId).canExecute else {
            throw V2RuleError("SESSION_NOT_EXECUTABLE", "此場次不可執行檢查（DRAFT、未核可或未開場）。")
        }
    }

    private func replace(_ v: V2Visit) {
        if let i = visits.firstIndex(where: { $0.visitId == v.visitId }) { visits[i] = v }
    }

    private func replace(_ e: V2Execution) {
        if let i = executions.firstIndex(where: { $0.executionId == e.executionId }) { executions[i] = e }
    }

    private func setTask(_ t: V2Task, status: String, completedAt: String?? = nil) {
        guard let i = tasks.firstIndex(where: { $0.taskId == t.taskId }) else { return }
        var updated = t
        updated.status = status
        if let completedAt { updated.completedAt = completedAt }
        updated.rowVersion = bump(t.rowVersion)
        tasks[i] = updated
    }

    // MARK: 讀取

    public func listSessions() async throws -> [V2Session] { sessions }

    public func listCheckpoints(sessionId: String) async throws -> [V2Checkpoint] {
        _ = try session(sessionId)
        return DemoV2Data.checkpoints
    }

    public func listOfferings(sessionId: String) async throws -> [V2Offering] {
        _ = try session(sessionId)
        return DemoV2Data.offerings
    }

    public func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition] {
        _ = try session(sessionId)
        return DemoV2Data.examDefinitions
    }

    public func listPatients() async throws -> [DemoPatient] { DemoV2Data.patients }

    public func listVisitPage(sessionId: String, page: Int, size: Int) async throws -> V2VisitList {
        try DemoV2Pages.visits(session: session(sessionId),
                               items: visits.filter { $0.sessionId == sessionId }, page: page, size: size)
    }

    public func listTaskPage(visitId: String, page: Int, size: Int) async throws -> V2TaskList {
        let parent = try visit(visitId)
        return try DemoV2Pages.tasks(visit: parent, session: session(parent.sessionId),
                                     items: tasks.filter { $0.visitId == visitId }, page: page, size: size)
    }

    public func listVisits(sessionId: String) async throws -> [V2Visit] {
        _ = try session(sessionId)
        return visits.filter { $0.sessionId == sessionId }
    }

    public func listTasks(visitId: String) async throws -> [V2Task] {
        _ = try visit(visitId)
        return tasks.filter { $0.visitId == visitId }
    }

    public func listExecutions(taskId: String) async throws -> [V2Execution] {
        executions.filter { $0.taskId == taskId }.sorted { V2ID.numericLess($0.attemptNo, $1.attemptNo) }
    }

    // MARK: 模擬命令（只改記憶體）

    public func checkIn(visitId: String) async throws -> V2Visit {
        var v = try visit(visitId)
        try requireExecutable(v.sessionId)
        guard v.status == VisitStatus.planned else { throw V2RuleError("VISIT_NOT_PLANNED", "只有「已登記」的受檢者可以報到。") }
        let arrived = visits.filter { $0.sessionId == v.sessionId && $0.arrivalSeq != nil }.count
        v.status = VisitStatus.checkedIn
        v.arrivalSeq = String(arrived + 1)
        v.checkedInAt = now()
        v.rowVersion = bump(v.rowVersion)
        replace(v)
        return v
    }

    public func queueTask(taskId: String, offeringId: String) async throws -> V2Execution {
        let t = try task(taskId)
        let v = try visit(t.visitId)
        try requireExecutable(v.sessionId)
        guard v.status == VisitStatus.checkedIn else { throw V2RuleError("VISIT_NOT_CHECKED_IN", "受檢者尚未報到，不能排入站點。") }
        guard t.status == TaskStatus.pending else { throw V2RuleError("TASK_NOT_PENDING", "此項目目前不是「待檢查」。") }
        guard let offering = DemoV2Data.offerings.first(where: { $0.offeringId == offeringId }), offering.examDefId == t.examDefId else {
            throw V2RuleError("OFFERING_MISMATCH", "此站點不提供這個檢查項目。")
        }
        let siblings = tasks.filter { $0.visitId == v.visitId }
        // 暫定規則：同一位受檢者同時只能在一個站點排隊或檢查。
        if siblings.contains(where: { $0.status == TaskStatus.queued || $0.status == TaskStatus.inProgress }) {
            throw V2RuleError("VISIT_BUSY", "此受檢者已在其他站點排隊或檢查中。")
        }
        // 暫定規則：首站服務完成前不可做其他項目；末站服務要等其他必做項目都完成。
        let role = flowRole(t)
        if role != "FIRST" && siblings.contains(where: { flowRole($0) == "FIRST" && $0.status != TaskStatus.completed }) {
            throw V2RuleError("FLOW_ORDER", "請先完成首站服務（暫定規則）。")
        }
        if role == "LAST" && V2Progress.pendingRequired(siblings).contains(where: { $0.taskId != t.taskId }) {
            throw V2RuleError("FLOW_ORDER", "其他必做項目完成後才能進行末站服務（暫定規則）。")
        }
        let attemptNo = String(executions.filter { $0.taskId == taskId }.count + 1)
        let created = V2Execution(
            executionId: nextId("DEMO-X"), taskId: taskId, visitId: v.visitId, sessionId: v.sessionId, rulesetId: v.rulesetId,
            examDefId: t.examDefId, offeringId: offeringId, attemptNo: attemptNo, status: ExecutionStatus.queued,
            queuedAt: now(), startedAt: nil, endedAt: nil, sourceKind: "LIVE", rowVersion: "0"
        )
        executions.append(created)
        setTask(t, status: TaskStatus.queued) // 暫定：Task 狀態與 Execution 同步。
        return created
    }

    public func startExecution(executionId: String) async throws -> V2Execution {
        var e = try execution(executionId)
        try requireExecutable(e.sessionId)
        guard e.status == ExecutionStatus.queued else { throw V2RuleError("EXECUTION_NOT_QUEUED", "只有「排隊中」可以開始。") }
        e.status = ExecutionStatus.inProgress
        e.startedAt = now()
        e.rowVersion = bump(e.rowVersion)
        replace(e)
        setTask(try task(e.taskId), status: TaskStatus.inProgress)
        return e
    }

    public func completeExecution(executionId: String) async throws -> V2Execution {
        var e = try execution(executionId)
        try requireExecutable(e.sessionId)
        guard e.status == ExecutionStatus.inProgress else { throw V2RuleError("EXECUTION_NOT_IN_PROGRESS", "只有「檢查中」可以完成。") }
        e.status = ExecutionStatus.completed
        e.endedAt = now()
        e.rowVersion = bump(e.rowVersion)
        replace(e)
        setTask(try task(e.taskId), status: TaskStatus.completed, completedAt: .some(e.endedAt))
        return e
    }

    public func abortExecution(executionId: String, reason: String) async throws -> V2Execution {
        var e = try execution(executionId)
        try requireExecutable(e.sessionId)
        guard e.status == ExecutionStatus.queued || e.status == ExecutionStatus.inProgress else {
            throw V2RuleError("EXECUTION_NOT_ACTIVE", "只有排隊中或檢查中可以中止。")
        }
        guard !reason.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw V2RuleError("ABORT_REASON_REQUIRED", "請填寫中止原因。")
        }
        e.status = ExecutionStatus.aborted
        e.endedAt = now()
        e.rowVersion = bump(e.rowVersion)
        replace(e)
        setTask(try task(e.taskId), status: TaskStatus.pending) // 暫定：中止後項目回到待檢查，可重新排入（attemptNo 遞增）。
        return e
    }
}

/// 依情境模擬錯誤（工作人員 App，Debug 限定）。
/// 403／409 只影響站點操作（讀取正常），模擬「看得到但不能做」與「別人已更新」。
public struct ScenarioStaffV2Repository: StaffV2Repository {
    private let delegate: StaffV2Repository
    private let scenario: DemoScenario

    public init(delegate: StaffV2Repository, scenario: DemoScenario) {
        self.delegate = delegate
        self.scenario = scenario
    }

    private var readFailure: V2Error? {
        switch scenario {
        case .offline: return .offline
        case .server: return .server(status: 500)
        default: return nil
        }
    }

    private var commandFailure: V2Error? {
        if let readFailure { return readFailure }
        switch scenario {
        case .forbidden: return .forbidden
        case .conflict: return .conflict(code: "STALE_ROW_VERSION")
        default: return nil
        }
    }

    private func read<T>(_ block: () async throws -> T) async throws -> T {
        if let readFailure { throw readFailure }
        return try await block()
    }

    private func command<T>(_ block: () async throws -> T) async throws -> T {
        if let commandFailure { throw commandFailure }
        return try await block()
    }

    public func listSessions() async throws -> [V2Session] { try await read { try await delegate.listSessions() } }
    public func listCheckpoints(sessionId: String) async throws -> [V2Checkpoint] { try await read { try await delegate.listCheckpoints(sessionId: sessionId) } }
    public func listOfferings(sessionId: String) async throws -> [V2Offering] { try await read { try await delegate.listOfferings(sessionId: sessionId) } }
    public func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition] { try await read { try await delegate.listExamDefinitions(sessionId: sessionId) } }
    public func listPatients() async throws -> [DemoPatient] { try await read { try await delegate.listPatients() } }
    public func listVisitPage(sessionId: String, page: Int, size: Int) async throws -> V2VisitList {
        try await read { try await delegate.listVisitPage(sessionId: sessionId, page: page, size: size) }
    }
    public func listTaskPage(visitId: String, page: Int, size: Int) async throws -> V2TaskList {
        try await read { try await delegate.listTaskPage(visitId: visitId, page: page, size: size) }
    }
    public func listVisits(sessionId: String) async throws -> [V2Visit] { try await read { try await delegate.listVisits(sessionId: sessionId) } }
    public func listTasks(visitId: String) async throws -> [V2Task] { try await read { try await delegate.listTasks(visitId: visitId) } }
    public func listExecutions(taskId: String) async throws -> [V2Execution] { try await read { try await delegate.listExecutions(taskId: taskId) } }
    public func checkIn(visitId: String) async throws -> V2Visit { try await command { try await delegate.checkIn(visitId: visitId) } }
    public func queueTask(taskId: String, offeringId: String) async throws -> V2Execution { try await command { try await delegate.queueTask(taskId: taskId, offeringId: offeringId) } }
    public func startExecution(executionId: String) async throws -> V2Execution { try await command { try await delegate.startExecution(executionId: executionId) } }
    public func completeExecution(executionId: String) async throws -> V2Execution { try await command { try await delegate.completeExecution(executionId: executionId) } }
    public func abortExecution(executionId: String, reason: String) async throws -> V2Execution { try await command { try await delegate.abortExecution(executionId: executionId, reason: reason) } }
}

public extension DemoScenario {
    /// 建立工作人員 Repository。`official` 使用正式實作＋`NoTrustedV2Auth`，一律拒絕且不建立連線。
    func makeStaffRepository(baseURL: URL) -> StaffV2Repository {
        switch self {
        case .normal, .empty:
            return InMemoryStaffV2Repository()
        case .official:
            return RemoteStaffV2Repository(auth: NoTrustedV2Auth(), baseURL: baseURL)
        default:
            return ScenarioStaffV2Repository(delegate: InMemoryStaffV2Repository(), scenario: self)
        }
    }
}
#endif
