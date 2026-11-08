/// 本站的一個待處理（或已處理）檢查項目（對應 Android StationItem）。
public struct StationItem: Equatable, Sendable, Identifiable {
    public let visit: V2Visit
    public let patientName: String?
    public let task: V2Task
    public let offeringId: String
    public let activeExecution: V2Execution?
    public let attempts: Int

    public var id: String { task.taskId }
    /// 顯示用名稱：名冊沒有姓名時顯示病歷號。
    public var displayName: String { patientName ?? visit.patientId }
}

public struct StationSummary: Equatable, Sendable {
    public let total: Int
    public let completed: Int
    public let pending: Int
}

public enum StationBoard {
    private static let statusOrder = [
        TaskStatus.inProgress, TaskStatus.queued, TaskStatus.pending,
        TaskStatus.completed, TaskStatus.skipped, TaskStatus.cancelled,
    ]

    /// 找出在指定站點可做（有 offering）的所有項目；純函式，方便單元測試。
    /// 排序：檢查中 → 排隊中 → 待檢查 → 已完成…；同狀態依報到序號（未報到在前）、再依登記編號。
    public static func items(
        checkpointId: String,
        visits: [V2Visit],
        tasksByVisit: [String: [V2Task]],
        offerings: [V2Offering],
        executionsByTask: [String: [V2Execution]],
        patients: [DemoPatient]
    ) -> [StationItem] {
        let items: [StationItem] = visits.flatMap { visit in
            (tasksByVisit[visit.visitId] ?? []).compactMap { task -> StationItem? in
                guard let offering = offerings.first(where: { $0.checkpointId == checkpointId && $0.examDefId == task.examDefId }) else {
                    return nil
                }
                let executions = executionsByTask[task.taskId] ?? []
                return StationItem(
                    visit: visit,
                    patientName: patients.first { $0.patientId == visit.patientId }?.displayName,
                    task: task,
                    offeringId: offering.offeringId,
                    activeExecution: executions.last { $0.status == ExecutionStatus.queued || $0.status == ExecutionStatus.inProgress },
                    attempts: executions.count
                )
            }
        }
        return items.sorted { a, b in
            let ra = rank(a.task.status), rb = rank(b.task.status)
            if ra != rb { return ra < rb }
            switch (a.visit.arrivalSeq, b.visit.arrivalSeq) {
            case (nil, .some): return true
            case (.some, nil): return false
            case let (.some(x), .some(y)) where x != y: return V2ID.numericLess(x, y)
            default: return a.visit.visitId < b.visit.visitId
            }
        }
    }

    private static func rank(_ status: String) -> Int {
        statusOrder.firstIndex(of: status) ?? 99
    }

    /// 已完成 = COMPLETED；待處理 = 尚未完成且未取消／略過（含排隊中、檢查中）。
    public static func summarize(_ items: [StationItem]) -> StationSummary {
        let closed: Set<String> = [TaskStatus.completed, TaskStatus.cancelled, TaskStatus.skipped]
        return StationSummary(
            total: items.count,
            completed: items.filter { $0.task.status == TaskStatus.completed }.count,
            pending: items.filter { !closed.contains($0.task.status) }.count
        )
    }
}
