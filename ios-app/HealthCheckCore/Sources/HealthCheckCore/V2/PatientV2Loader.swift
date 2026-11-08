/// 一個檢查項目列：Task＋同版檢查定義的 flowRole＋最近一次執行。
public struct V2TaskRow: Equatable, Sendable, Identifiable {
    public let task: V2Task
    public let flowRole: String?
    public let latestExecution: V2Execution?

    public var id: String { task.taskId }
}

/// 受檢者在一個場次的登記卡片（對應 Android `VisitCard`）。
public struct V2VisitCard: Equatable, Sendable, Identifiable {
    public let session: V2Session
    public let visit: V2Visit
    public let rows: [V2TaskRow]
    public let progress: V2Progress
    public let pendingRequired: [V2Task]

    public var id: String { visit.visitId }
    public var requiredRows: [V2TaskRow] { rows.filter { $0.task.required } }
    public var optionalRows: [V2TaskRow] { rows.filter { !$0.task.required } }

    /// 把讀到的資料組成畫面用的卡片；純函式，方便單元測試。
    public static func build(
        session: V2Session,
        visit: V2Visit,
        tasks: [V2Task],
        definitions: [V2ExamDefinition],
        executionsByTask: [String: [V2Execution]]
    ) -> V2VisitCard {
        V2VisitCard(
            session: session,
            visit: visit,
            rows: tasks.map { task in
                V2TaskRow(
                    task: task,
                    flowRole: definitions.first { $0.examDefId == task.examDefId }?.flowRole,
                    latestExecution: (executionsByTask[task.taskId] ?? []).max { V2ID.numericLess($0.attemptNo, $1.attemptNo) }
                )
            },
            progress: .compute(tasks),
            pendingRequired: V2Progress.pendingRequired(tasks)
        )
    }
}

/// 受檢者 V2 畫面的一次載入結果。
public struct PatientV2Snapshot: Equatable, Sendable {
    public var patients: [DemoPatient]
    public var sessions: [V2Session]
    public var selectedPatientId: String?
    public var cards: [V2VisitCard]

    public init(patients: [DemoPatient] = [], sessions: [V2Session] = [], selectedPatientId: String? = nil, cards: [V2VisitCard] = []) {
        self.patients = patients
        self.sessions = sessions
        self.selectedPatientId = selectedPatientId
        self.cards = cards
    }

    public static let empty = PatientV2Snapshot()

    public var selectedPatient: DemoPatient? {
        patients.first { $0.patientId == selectedPatientId }
    }
}

/// 依 Repository 載入受檢者 V2 資料（流程與 Android `PatientV2DemoViewModel.reload` 相同）。
/// 任何錯誤都直接丟出，不會改用其他資料來源。
public enum PatientV2Loader {
    public static func load(repository: PatientV2Repository, preferredPatientId: String?) async throws -> PatientV2Snapshot {
        let patients = try await repository.listPatients()
        let sessions = try await repository.listSessions()
        let selected = preferredPatientId.flatMap { id in patients.contains { $0.patientId == id } ? id : nil }
            ?? patients.first?.patientId
        guard let patientId = selected else {
            return PatientV2Snapshot(patients: patients, sessions: sessions)
        }
        var cards: [V2VisitCard] = []
        for visit in try await repository.findVisits(patientId: patientId) {
            guard let session = sessions.first(where: { $0.sessionId == visit.sessionId }) else { continue }
            let tasks = try await repository.listTasks(visit: visit, session: session)
            var executions: [String: [V2Execution]] = [:]
            for task in tasks {
                executions[task.taskId] = try await repository.listExecutions(taskId: task.taskId)
            }
            let definitions = try await repository.listExamDefinitions(sessionId: session.sessionId)
            cards.append(.build(session: session, visit: visit, tasks: tasks, definitions: definitions, executionsByTask: executions))
        }
        return PatientV2Snapshot(patients: patients, sessions: sessions, selectedPatientId: patientId, cards: cards)
    }
}
