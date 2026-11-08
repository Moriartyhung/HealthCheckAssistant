#if DEBUG
import Foundation
import Observation

/// Staff V2 站點 Demo 的狀態（對應 Android StaffV2DemoViewModel）。Debug 限定。
/// - 所有操作只呼叫 Demo Repository（記憶體中的合成資料）；`official` 情境使用正式 Repository，但沒有可信認證，一律被拒絕。
/// - 操作進行中（busy）時忽略其他操作，防止重複提交。
@MainActor
@Observable
public final class StaffDemoController {
    public static let defaultAbortReason = "現場中止（模擬）"
    public static let abortReasonMaxLength = 100

    public private(set) var scenario: DemoScenario
    public private(set) var loading = true
    public private(set) var sessions: [V2Session] = []
    public private(set) var selectedSessionId: String?
    public private(set) var checkpoints: [V2Checkpoint] = []
    public private(set) var selectedCheckpointId: String?
    public private(set) var items: [StationItem] = []
    public private(set) var abortReason = StaffDemoController.defaultAbortReason
    public private(set) var busy = false
    public private(set) var message: String?
    public private(set) var errorTitle: String?
    public private(set) var errorMessage: String?

    @ObservationIgnored private let factory: (DemoScenario) -> StaffV2Repository
    @ObservationIgnored private var repository: StaffV2Repository
    @ObservationIgnored private var currentTask: Task<Void, Never>?

    public init(scenario: DemoScenario = .normal, factory: @escaping (DemoScenario) -> StaffV2Repository) {
        self.scenario = scenario
        self.factory = factory
        self.repository = factory(scenario)
        start()
    }

    public var session: V2Session? { sessions.first { $0.sessionId == selectedSessionId } }
    public var checkpoint: V2Checkpoint? { checkpoints.first { $0.checkpointId == selectedCheckpointId } }
    /// DRAFT、規則未核可或未開場時所有站點操作停用。
    public var executable: Bool { session?.canExecute == true }
    public var summary: StationSummary { StationBoard.summarize(items) }

    // MARK: 選擇

    /// 切換 Debug 資料情境（重新建立 Repository，清除畫面狀態）。
    public func setScenario(_ newValue: DemoScenario) {
        guard !busy, newValue != scenario else { return }
        currentTask?.cancel()
        scenario = newValue
        repository = factory(newValue)
        sessions = []
        selectedSessionId = nil
        checkpoints = []
        selectedCheckpointId = nil
        items = []
        abortReason = Self.defaultAbortReason
        message = nil
        start()
    }

    /// 重新載入（錯誤畫面的「重新整理」）。
    public func retry() {
        guard !busy else { return }
        start()
    }

    public func selectSession(_ sessionId: String) {
        guard !busy else { return }
        run { try await $0.selectSessionNow(sessionId) }
    }

    public func selectCheckpoint(_ checkpointId: String) {
        guard !busy else { return }
        selectedCheckpointId = checkpointId
        message = nil
        clearError()
        run { try await $0.reload() }
    }

    public func setAbortReason(_ value: String) {
        abortReason = String(value.prefix(Self.abortReasonMaxLength))
    }

    // MARK: 模擬操作

    public func checkIn(_ item: StationItem) {
        act("\(item.displayName) 已報到（模擬）") { try await $0.checkIn(visitId: item.visit.visitId) }
    }

    public func queue(_ item: StationItem) {
        act("\(item.task.examName) 已排入本站（模擬）") { try await $0.queueTask(taskId: item.task.taskId, offeringId: item.offeringId) }
    }

    public func start(_ item: StationItem) {
        guard let execution = item.activeExecution else { return }
        act("\(item.task.examName) 開始檢查（模擬）") { try await $0.startExecution(executionId: execution.executionId) }
    }

    public func complete(_ item: StationItem) {
        guard let execution = item.activeExecution else { return }
        act("\(item.task.examName) 已完成（模擬）") { try await $0.completeExecution(executionId: execution.executionId) }
    }

    public func abort(_ item: StationItem) {
        guard let execution = item.activeExecution else { return }
        let reason = abortReason
        act("\(item.task.examName) 已中止（模擬），項目回到待檢查") { try await $0.abortExecution(executionId: execution.executionId, reason: reason) }
    }

    /// 等待目前的載入或操作結束（測試用）。
    public func waitUntilIdle() async {
        await currentTask?.value
    }

    // MARK: 內部

    private func start() {
        loading = true
        clearError()
        run { controller in
            let sessions = try await controller.repository.listSessions()
            let keep = controller.selectedSessionId.flatMap { id in sessions.contains { $0.sessionId == id } ? id : nil }
            controller.sessions = sessions
            try await controller.selectSessionNow(keep ?? sessions.first?.sessionId)
        }
    }

    private func selectSessionNow(_ sessionId: String?) async throws {
        guard let sessionId else {
            loading = false
            return
        }
        let checkpoints = try await repository.listCheckpoints(sessionId: sessionId)
        selectedSessionId = sessionId
        self.checkpoints = checkpoints
        if !(selectedCheckpointId.map { id in checkpoints.contains { $0.checkpointId == id } } ?? false) {
            selectedCheckpointId = checkpoints.first?.checkpointId
        }
        message = nil
        try await reload()
    }

    private func reload() async throws {
        guard let sessionId = selectedSessionId, let checkpointId = selectedCheckpointId else {
            loading = false
            items = []
            return
        }
        let repository = self.repository
        guard let session = sessions.first(where: { $0.sessionId == sessionId }) else { throw V2Error.notFound }
        let visits = try await repository.listVisits(session: session)
        var tasksByVisit: [String: [V2Task]] = [:]
        for visit in visits {
            tasksByVisit[visit.visitId] = try await repository.listTasks(visit: visit, session: session)
        }
        var executionsByTask: [String: [V2Execution]] = [:]
        for task in tasksByVisit.values.flatMap({ $0 }) {
            executionsByTask[task.taskId] = try await repository.listExecutions(taskId: task.taskId)
        }
        let offerings = try await repository.listOfferings(sessionId: sessionId)
        let patients = try await repository.listPatients()
        items = StationBoard.items(
            checkpointId: checkpointId, visits: visits, tasksByVisit: tasksByVisit,
            offerings: offerings, executionsByTask: executionsByTask, patients: patients
        )
        loading = false
    }

    private func act<T>(_ success: String, _ operation: @escaping @MainActor (StaffV2Repository) async throws -> T) {
        guard !busy else { return }
        busy = true
        message = nil
        clearError()
        let repository = self.repository
        currentTask = Task { [weak self] in
            var failure: Error?
            do {
                _ = try await operation(repository)
            } catch {
                failure = error
            }
            guard let self else { return }
            if failure == nil { self.message = success }
            do {
                try await self.reload()
            } catch {
                if failure == nil { failure = error }
            }
            if let failure { self.handle(failure) }
            self.busy = false
        }
    }

    private func run(_ block: @escaping @MainActor (StaffDemoController) async throws -> Void) {
        currentTask = Task { [weak self] in
            guard let self else { return }
            do {
                try await block(self)
            } catch is CancellationError {
                return
            } catch {
                self.handle(error)
            }
        }
    }

    private func handle(_ error: Error) {
        loading = false
        busy = false
        if let rule = error as? V2RuleError {
            errorTitle = "操作被拒絕"
            errorMessage = rule.message
        } else {
            let v2 = V2Error.from(error)
            errorTitle = v2.title
            errorMessage = v2.userMessage
        }
    }

    private func clearError() {
        errorTitle = nil
        errorMessage = nil
    }
}
#endif
