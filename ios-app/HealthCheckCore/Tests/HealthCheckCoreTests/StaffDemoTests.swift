import Foundation
import XCTest
@testable import HealthCheckCore

final class StaffRemoteV2Tests: XCTestCase {
    func testWithoutTrustedAuthEveryReadAndCommandIsRefused() async {
        let spy = SpyTransport(status: 200, data: Data("{}".utf8))
        let counter = CallCounter()
        let repo = RemoteStaffV2Repository(auth: NoTrustedV2Auth(), baseURL: testBaseURL) {
            counter.increment()
            return spy
        }
        let calls: [() async throws -> Void] = [
            { _ = try await repo.listSessions() },
            { _ = try await repo.listCheckpoints(sessionId: "1") },
            { _ = try await repo.listOfferings(sessionId: "1") },
            { _ = try await repo.listExamDefinitions(sessionId: "1") },
            { _ = try await repo.listPatients() },
            { _ = try await repo.listVisits(sessionId: "1") },
            { _ = try await repo.listTasks(visitId: "1") },
            { _ = try await repo.listExecutions(taskId: "1") },
            { _ = try await repo.checkIn(visitId: "1") },
            { _ = try await repo.queueTask(taskId: "1", offeringId: "1") },
            { _ = try await repo.startExecution(executionId: "1") },
            { _ = try await repo.completeExecution(executionId: "1") },
            { _ = try await repo.abortExecution(executionId: "1", reason: "x") },
        ]
        for call in calls {
            do {
                try await call()
                XCTFail("沒有可信認證時不應成功")
            } catch {
                XCTAssertEqual(error as? V2Error, .authUnavailable)
            }
        }
        XCTAssertTrue(spy.requests.isEmpty)
        XCTAssertEqual(counter.value, 0)
    }

    func testWriteCommandsAreNotImplementedEvenWithAuth() async {
        let spy = SpyTransport(status: 200, data: Data("{}".utf8))
        let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        do {
            _ = try await repo.checkIn(visitId: "1")
            XCTFail("寫入尚未開放")
        } catch {
            guard case .notImplemented = error as? V2Error else { return XCTFail("應為 notImplemented") }
        }
        XCTAssertTrue(spy.requests.isEmpty, "寫入命令不可送出任何請求")
    }

    func testCheckpointAndOfferingDecoding() async throws {
        let session = try XCTUnwrap(
            ((try JSONSerialization.jsonObject(with: try Fixture.data("v2-session-list")) as? [String: Any])?["items"] as? [[String: Any]])?.first
        )
        let sessionData = try JSONSerialization.data(withJSONObject: session)
        let checkpoints = Data(#"{"items":[{"rulesetId":"2","checkpointId":"10","checkpointCode":"CP01","checkpointName":"合成櫃檯","locationId":"20","legacyStationId":null,"sourceLine":3,"sourceRef":null,"location":{"rulesetId":"2","locationId":"20","locationCode":"L1","locationName":"合成大樓 1F","buildingName":null,"floorLabel":"1F"}}],"total":1,"versionCode":"fixture-rules","rulesetStatus":"DRAFT","previewOnly":true}"#.utf8)
        let offerings = Data(#"{"items":[{"rulesetId":"2","offeringId":"30","examDefId":"3","checkpointId":"10","examCode":"REG","checkpointCode":"CP01","sourceMinutes":null,"durationSec":300,"resourceDemand":1,"sourceLine":null,"sourceRef":null}],"total":1,"versionCode":"fixture-rules","rulesetStatus":"DRAFT","previewOnly":true}"#.utf8)
        let spy = SpyTransport { request in
            let path = request.url?.path ?? ""
            if path.hasSuffix("/checkpoints") { return HTTPResponse(status: 200, data: checkpoints) }
            if path.hasSuffix("/offerings") { return HTTPResponse(status: 200, data: offerings) }
            return HTTPResponse(status: 200, data: sessionData)
        }
        let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let cps = try await repo.listCheckpoints(sessionId: "9007199254740993")
        XCTAssertEqual(cps, [V2Checkpoint(checkpointId: "10", checkpointCode: "CP01", checkpointName: "合成櫃檯", locationName: "合成大樓 1F")])
        let offs = try await repo.listOfferings(sessionId: "9007199254740993")
        XCTAssertEqual(offs.first?.offeringId, "30")
        XCTAssertTrue(spy.requests.allSatisfy { $0.httpMethod == "GET" })
    }
}

#if DEBUG
final class InMemoryStaffRepositoryTests: XCTestCase {
    private let fixedNow: @Sendable () -> String = { "2026-11-02T09:00:00+08:00" }

    private func offering(_ examDefId: String, _ checkpointId: String) -> String {
        DemoV2Data.offerings.first { $0.examDefId == examDefId && $0.checkpointId == checkpointId }!.offeringId
    }

    func testFullStateTransitionForPlannedPatient() async throws {
        let repo = InMemoryStaffV2Repository(now: fixedNow)
        // DEMO-V2 示範甲：已登記（PLANNED）
        let visit = try await repo.checkIn(visitId: "DEMO-V2")
        XCTAssertEqual(visit.status, VisitStatus.checkedIn)
        XCTAssertEqual(visit.arrivalSeq, "3")
        XCTAssertEqual(visit.checkedInAt, "2026-11-02T09:00:00+08:00")

        let queued = try await repo.queueTask(taskId: "DEMO-T6", offeringId: offering("DEMO-E1", "DEMO-C1"))
        XCTAssertEqual(queued.status, ExecutionStatus.queued)
        XCTAssertEqual(queued.attemptNo, "1")
        let started = try await repo.startExecution(executionId: queued.executionId)
        XCTAssertEqual(started.status, ExecutionStatus.inProgress)
        let done = try await repo.completeExecution(executionId: queued.executionId)
        XCTAssertEqual(done.status, ExecutionStatus.completed)
        let task = try await repo.listTasks(visitId: "DEMO-V2").first { $0.taskId == "DEMO-T6" }
        XCTAssertEqual(task?.status, TaskStatus.completed)
        XCTAssertEqual(task?.completedAt, "2026-11-02T09:00:00+08:00")
        XCTAssertEqual(task?.rowVersion, "3")
    }

    func testRuleRejections() async throws {
        let repo = InMemoryStaffV2Repository(now: fixedNow)
        // 尚未報到不能排入
        await assertRule("VISIT_NOT_CHECKED_IN") { _ = try await repo.queueTask(taskId: "DEMO-T6", offeringId: self.offering("DEMO-E1", "DEMO-C1")) }
        // 重複報到
        _ = try await repo.checkIn(visitId: "DEMO-V2")
        await assertRule("VISIT_NOT_PLANNED") { _ = try await repo.checkIn(visitId: "DEMO-V2") }
        // 暫定規則：首站服務完成前不能做其他項目
        await assertRule("FLOW_ORDER") { _ = try await repo.queueTask(taskId: "DEMO-T7", offeringId: self.offering("DEMO-E2", "DEMO-C2")) }
        // 站點不提供此項目
        await assertRule("OFFERING_MISMATCH") { _ = try await repo.queueTask(taskId: "DEMO-T6", offeringId: self.offering("DEMO-E2", "DEMO-C2")) }
        // 示範乙（DEMO-V1）胸部X光檢查中：同一人同時只能在一站
        await assertRule("VISIT_BUSY") { _ = try await repo.queueTask(taskId: "DEMO-T3", offeringId: self.offering("DEMO-E3", "DEMO-C3")) }
        // 只有排隊中可以開始
        await assertRule("EXECUTION_NOT_QUEUED") { _ = try await repo.startExecution(executionId: "DEMO-X3") }
    }

    func testLastStationWaitsForOtherRequiredTasks() async throws {
        let repo = InMemoryStaffV2Repository(now: fixedNow)
        // 示範乙：完成胸部X光後，抽血仍未完成，不能做離場服務
        _ = try await repo.completeExecution(executionId: "DEMO-X3")
        await assertRule("FLOW_ORDER") { _ = try await repo.queueTask(taskId: "DEMO-T5", offeringId: self.offering("DEMO-E7", "DEMO-C5")) }
    }

    func testAbortRequiresReasonAndReturnsTaskToPending() async throws {
        let repo = InMemoryStaffV2Repository(now: fixedNow)
        await assertRule("ABORT_REASON_REQUIRED") { _ = try await repo.abortExecution(executionId: "DEMO-X3", reason: "   ") }
        let aborted = try await repo.abortExecution(executionId: "DEMO-X3", reason: "受檢者不適")
        XCTAssertEqual(aborted.status, ExecutionStatus.aborted)
        let task = try await repo.listTasks(visitId: "DEMO-V1").first { $0.taskId == "DEMO-T4" }
        XCTAssertEqual(task?.status, TaskStatus.pending)
        await assertRule("EXECUTION_NOT_ACTIVE") { _ = try await repo.abortExecution(executionId: "DEMO-X3", reason: "again") }
        // 重新排入時 attemptNo 遞增
        let requeued = try await repo.queueTask(taskId: "DEMO-T4", offeringId: offering("DEMO-E4", "DEMO-C4"))
        XCTAssertEqual(requeued.attemptNo, "2")
    }

    func testDraftSessionIsNotExecutable() async throws {
        let draft = try XCTUnwrap(DemoV2Data.sessions.first { $0.status == SessionStatus.draft })
        XCTAssertFalse(draft.canExecute)
        let repo = InMemoryStaffV2Repository()
        let visits = try await repo.listVisits(sessionId: draft.sessionId)
        XCTAssertTrue(visits.isEmpty)
    }

    func testStationBoardForRegistration() async throws {
        let repo = InMemoryStaffV2Repository()
        let visits = try await repo.listVisits(sessionId: "DEMO-S2")
        var tasks: [String: [V2Task]] = [:]
        for v in visits { tasks[v.visitId] = try await repo.listTasks(visitId: v.visitId) }
        var executions: [String: [V2Execution]] = [:]
        for t in tasks.values.flatMap({ $0 }) { executions[t.taskId] = try await repo.listExecutions(taskId: t.taskId) }
        let items = StationBoard.items(
            checkpointId: "DEMO-C4", visits: visits, tasksByVisit: tasks,
            offerings: DemoV2Data.offerings, executionsByTask: executions, patients: DemoV2Data.patients
        )
        // 影像站：示範乙 X光（檢查中）、示範甲 磁振造影（待檢查）、示範丙 X光（已完成）
        XCTAssertEqual(items.map(\.task.taskId), ["DEMO-T4", "DEMO-T8", "DEMO-T12"])
        XCTAssertEqual(items.first?.activeExecution?.executionId, "DEMO-X3")
        XCTAssertEqual(items.first?.displayName, "示範乙")
        XCTAssertEqual(StationBoard.summarize(items), StationSummary(total: 3, completed: 1, pending: 2))
    }

    private func assertRule(_ code: String, file: StaticString = #filePath, line: UInt = #line, _ block: () async throws -> Void) async {
        do {
            try await block()
            XCTFail("應被規則 \(code) 拒絕", file: file, line: line)
        } catch let error as V2RuleError {
            XCTAssertEqual(error.code, code, file: file, line: line)
        } catch {
            XCTFail("非預期錯誤 \(error)", file: file, line: line)
        }
    }
}

@MainActor
final class StaffDemoControllerTests: XCTestCase {
    private func makeController(_ scenario: DemoScenario = .normal) async -> StaffDemoController {
        let controller = StaffDemoController(scenario: scenario) { $0.makeStaffRepository(baseURL: testBaseURL) }
        await controller.waitUntilIdle()
        return controller
    }

    private func item(_ controller: StaffDemoController, _ taskId: String) throws -> StationItem {
        try XCTUnwrap(controller.items.first { $0.task.taskId == taskId })
    }

    func testInitialLoadSelectsDraftSessionWithOperationsDisabled() async {
        let controller = await makeController()
        XCTAssertFalse(controller.loading)
        XCTAssertEqual(controller.sessions.count, 2)
        XCTAssertEqual(controller.session?.sessionCode, "DEMO-DRAFT")
        XCTAssertFalse(controller.executable)
        XCTAssertEqual(controller.checkpoint?.checkpointId, "DEMO-C1")
        XCTAssertTrue(controller.items.isEmpty)
    }

    func testCheckInQueueStartCompleteFlow() async throws {
        let controller = await makeController()
        controller.selectSession("DEMO-S2")
        await controller.waitUntilIdle()
        XCTAssertTrue(controller.executable)
        XCTAssertEqual(controller.summary, StationSummary(total: 3, completed: 2, pending: 1))

        controller.checkIn(try item(controller, "DEMO-T6"))
        await controller.waitUntilIdle()
        XCTAssertEqual(controller.message, "示範甲 已報到（模擬）")
        XCTAssertEqual(try item(controller, "DEMO-T6").visit.status, VisitStatus.checkedIn)

        controller.queue(try item(controller, "DEMO-T6"))
        await controller.waitUntilIdle()
        XCTAssertEqual(try item(controller, "DEMO-T6").task.status, TaskStatus.queued)

        controller.start(try item(controller, "DEMO-T6"))
        await controller.waitUntilIdle()
        XCTAssertEqual(try item(controller, "DEMO-T6").activeExecution?.status, ExecutionStatus.inProgress)

        controller.complete(try item(controller, "DEMO-T6"))
        await controller.waitUntilIdle()
        XCTAssertEqual(controller.message, "報到服務（示範） 已完成（模擬）")
        XCTAssertEqual(try item(controller, "DEMO-T6").task.status, TaskStatus.completed)
        XCTAssertEqual(controller.summary, StationSummary(total: 3, completed: 3, pending: 0))
        XCTAssertFalse(controller.busy)
    }

    func testDuplicateOperationIsIgnoredWhileBusy() async throws {
        let controller = await makeController()
        controller.selectSession("DEMO-S2")
        await controller.waitUntilIdle()
        let row = try item(controller, "DEMO-T6")
        controller.checkIn(row)
        XCTAssertTrue(controller.busy)
        controller.checkIn(row)
        controller.setScenario(.forbidden)
        await controller.waitUntilIdle()
        XCTAssertNil(controller.errorMessage, "第二次報到被忽略，不會出現「只有已登記可以報到」")
        XCTAssertEqual(controller.scenario, .normal, "送出中不可切換情境")
    }

    func testAbortReasonRequiredAndMaxLength() async throws {
        let controller = await makeController()
        controller.selectSession("DEMO-S2")
        await controller.waitUntilIdle()
        controller.selectCheckpoint("DEMO-C4")
        await controller.waitUntilIdle()
        controller.setAbortReason("   ")
        controller.abort(try item(controller, "DEMO-T4"))
        await controller.waitUntilIdle()
        XCTAssertEqual(controller.errorTitle, "操作被拒絕")
        XCTAssertEqual(controller.errorMessage, "請填寫中止原因。")
        XCTAssertEqual(try item(controller, "DEMO-T4").task.status, TaskStatus.inProgress)

        controller.setAbortReason(String(repeating: "因", count: 150))
        XCTAssertEqual(controller.abortReason.count, StaffDemoController.abortReasonMaxLength)
        controller.setAbortReason("受檢者不適（模擬）")
        controller.abort(try item(controller, "DEMO-T4"))
        await controller.waitUntilIdle()
        XCTAssertNil(controller.errorMessage)
        XCTAssertEqual(controller.message, "胸部X光（示範） 已中止（模擬），項目回到待檢查")
        let row = try item(controller, "DEMO-T4")
        XCTAssertEqual(row.task.status, TaskStatus.pending)
        XCTAssertEqual(row.attempts, 1)
        XCTAssertNil(row.activeExecution)
    }

    func testFlowOrderRejectionIsShownAsProvisional() async throws {
        let controller = await makeController()
        controller.selectSession("DEMO-S2")
        await controller.waitUntilIdle()
        controller.checkIn(try item(controller, "DEMO-T6"))
        await controller.waitUntilIdle()
        controller.selectCheckpoint("DEMO-C2")
        await controller.waitUntilIdle()
        controller.queue(try item(controller, "DEMO-T7"))
        await controller.waitUntilIdle()
        XCTAssertEqual(controller.errorTitle, "操作被拒絕")
        XCTAssertEqual(controller.errorMessage, "請先完成首站服務（暫定規則）。")
    }

    func testForbiddenAndConflictScenariosAffectOnlyCommands() async throws {
        for (scenario, expected) in [(DemoScenario.forbidden, V2Error.forbidden), (.conflict, .conflict(code: "STALE_ROW_VERSION"))] {
            let controller = await makeController(scenario)
            controller.selectSession("DEMO-S2")
            await controller.waitUntilIdle()
            XCTAssertFalse(controller.items.isEmpty, "\(scenario) 讀取正常")
            controller.checkIn(try item(controller, "DEMO-T6"))
            await controller.waitUntilIdle()
            XCTAssertEqual(controller.errorTitle, expected.title)
            XCTAssertEqual(controller.errorMessage, expected.userMessage)
            XCTAssertEqual(try item(controller, "DEMO-T6").visit.status, VisitStatus.planned, "被拒絕的操作不改資料")
            XCTAssertFalse(controller.busy)
        }
    }

    func testOfflineServerAndOfficialScenarios() async {
        for (scenario, expected) in [(DemoScenario.offline, V2Error.offline), (.server, .server(status: 500)), (.official, .authUnavailable)] {
            let controller = await makeController(scenario)
            XCTAssertEqual(controller.errorTitle, expected.title, "\(scenario)")
            XCTAssertTrue(controller.items.isEmpty)
            XCTAssertTrue(controller.sessions.isEmpty, "\(scenario) 不可改用 Demo 資料")
        }
    }

    func testStaffScenarioList() {
        XCTAssertEqual(DemoScenario.staffCases.count, 6)
        XCTAssertTrue(DemoScenario.staffCases.contains(.conflict))
        XCTAssertTrue(DemoScenario.official.makeStaffRepository(baseURL: testBaseURL) is RemoteStaffV2Repository)
    }
}
#endif
