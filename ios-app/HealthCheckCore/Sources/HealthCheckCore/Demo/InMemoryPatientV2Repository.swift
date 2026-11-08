#if DEBUG
/// `PatientV2Repository` 的 Demo 實作：資料只存在記憶體。
/// 不發出網路請求、不呼叫任何正式 V2 API、不寫入裝置上的任何持久儲存或檔案。
public struct InMemoryPatientV2Repository: PatientV2Repository {
    public init() {}

    public func listSessions() async throws -> [V2Session] { DemoV2Data.sessions }

    public func listExamDefinitions(sessionId: String) async throws -> [V2ExamDefinition] {
        guard DemoV2Data.sessions.contains(where: { $0.sessionId == sessionId }) else { throw V2Error.notFound }
        return DemoV2Data.examDefinitions
    }

    public func listPatients() async throws -> [DemoPatient] { DemoV2Data.patients }

    public func findVisits(patientId: String) async throws -> [V2Visit] {
        DemoV2Data.visits.filter { $0.patientId == patientId }
    }

    public func listTaskPage(visitId: String, page: Int, size: Int) async throws -> V2TaskList {
        guard let visit = DemoV2Data.visits.first(where: { $0.visitId == visitId }),
              let session = DemoV2Data.sessions.first(where: { $0.sessionId == visit.sessionId }) else {
            throw V2Error.notFound
        }
        return try DemoV2Pages.tasks(visit: visit, session: session,
                                     items: DemoV2Data.tasks.filter { $0.visitId == visitId }, page: page, size: size)
    }

    public func listTasks(visitId: String) async throws -> [V2Task] {
        guard DemoV2Data.visits.contains(where: { $0.visitId == visitId }) else { throw V2Error.notFound }
        return DemoV2Data.tasks.filter { $0.visitId == visitId }
    }

    public func listExecutions(taskId: String) async throws -> [V2Execution] {
        DemoV2Data.executions
            .filter { $0.taskId == taskId }
            .sorted { V2ID.numericLess($0.attemptNo, $1.attemptNo) }
    }
}
/// Debug-only envelopes retain Demo identifiers and never call the remote client.
enum DemoV2Pages {
    static func visits(session: V2Session, items: [V2Visit], page: Int, size: Int) throws -> V2VisitList {
        V2VisitList(sessionId: session.sessionId, rulesetId: session.rulesetId, versionCode: session.versionCode,
                    items: try V2Pagination.slice(items, page: page, size: size),
                    total: Int64(items.count), page: page, size: size)
    }

    static func tasks(visit: V2Visit, session: V2Session, items: [V2Task], page: Int, size: Int) throws -> V2TaskList {
        V2TaskList(visitId: visit.visitId, sessionId: session.sessionId,
                   rulesetId: session.rulesetId, versionCode: session.versionCode,
                   items: try V2Pagination.slice(items, page: page, size: size),
                   total: Int64(items.count), page: page, size: size)
    }
}
#endif
