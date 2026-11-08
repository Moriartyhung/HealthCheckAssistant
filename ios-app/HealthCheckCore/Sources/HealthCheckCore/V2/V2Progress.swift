/// 【前端暫定計算，待後端確認是否由伺服器提供】
/// 分子：required 且 COMPLETED；分母：required 且不是 CANCELLED。
public struct V2Progress: Equatable, Sendable {
    public let requiredCompleted: Int
    public let requiredTotal: Int

    public init(requiredCompleted: Int, requiredTotal: Int) {
        self.requiredCompleted = requiredCompleted
        self.requiredTotal = requiredTotal
    }

    public var percent: Int { requiredTotal == 0 ? 0 : requiredCompleted * 100 / requiredTotal }
    public var fraction: Double { requiredTotal == 0 ? 0 : Double(requiredCompleted) / Double(requiredTotal) }

    public static func compute(_ tasks: [V2Task]) -> V2Progress {
        let counted = tasks.filter { $0.required && $0.status != TaskStatus.cancelled }
        return V2Progress(
            requiredCompleted: counted.filter { $0.status == TaskStatus.completed }.count,
            requiredTotal: counted.count
        )
    }

    /// 尚未完成的必做項目（提醒用）。
    public static func pendingRequired(_ tasks: [V2Task]) -> [V2Task] {
        let done: Set<String> = [TaskStatus.completed, TaskStatus.cancelled, TaskStatus.skipped]
        return tasks.filter { $0.required && !done.contains($0.status) }
    }
}
