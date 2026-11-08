import Foundation
import XCTest
@testable import HealthCheckCore

final class V2DecodingTests: XCTestCase {
    func testVisitListKeepsLargeIdsAsStrings() throws {
        let list = try Fixture.decode(V2VisitList.self, "phase02f2-visit-list")
        XCTAssertEqual(list.sessionId, "9007199254740993")
        XCTAssertEqual(list.total, 1)
        let visit = try XCTUnwrap(list.items.first)
        XCTAssertEqual(visit.visitId, "9007199254740995")
        XCTAssertEqual(visit.occurrenceNo, "9999999999")
        XCTAssertEqual(visit.rowVersion, "9999999999999999998")
        XCTAssertEqual(visit.status, VisitStatus.planned)
        XCTAssertNil(visit.arrivalSeq)
        XCTAssertNil(visit.checkedInAt)
        XCTAssertNil(visit.releaseAt)
        XCTAssertNil(visit.dueAt)
        XCTAssertNil(visit.mobilityProfile)
    }

    func testTaskListDecodes() throws {
        let list = try Fixture.decode(V2TaskList.self, "phase02f2-task-list")
        XCTAssertEqual(list.visitId, "9007199254740995")
        let task = try XCTUnwrap(list.items.first)
        XCTAssertEqual(task.taskId, "9999999999999999999")
        XCTAssertTrue(task.required)
        XCTAssertEqual(task.variantCode, "UNKNOWN")
        XCTAssertNil(task.completedAt)
        XCTAssertEqual(task.examName, "合成櫃檯")
    }

    func testEmptyLists() throws {
        let visits = try Fixture.decode(V2VisitList.self, "phase02f2-empty-visit-list")
        XCTAssertTrue(visits.items.isEmpty)
        XCTAssertEqual(visits.total, 0)
        let tasks = try Fixture.decode(V2TaskList.self, "phase02f2-empty-task-list")
        XCTAssertTrue(tasks.items.isEmpty)
        XCTAssertEqual(tasks.total, 0)
    }

    func testRequiredMustBeBoolean() throws {
        let data = try Fixture.data("phase02f2-task-list")
        let text = try XCTUnwrap(String(data: data, encoding: .utf8))
        let broken = text.replacingOccurrences(of: "\"required\": true", with: "\"required\": \"Y\"")
        XCTAssertNotEqual(text, broken, "Fixture 格式改變，請更新測試")
        XCTAssertThrowsError(try JSONDecoder().decode(V2TaskList.self, from: Data(broken.utf8)))
    }

    func testSessionPageAndConservativeSwitches() throws {
        let page = try Fixture.decode(V2SessionPage.self, "v2-session-list")
        let session = try XCTUnwrap(page.items.first)
        XCTAssertEqual(session.stateRev, "9999999999999999997")
        XCTAssertNil(session.startsAt)
        XCTAssertNil(session.localDate)
        XCTAssertEqual(session.readiness.blockers.first?.code, "RULESET_NOT_APPROVED")
        // 旗標矛盾（DRAFT 卻 canRegisterVisit=true）時仍一律不可登記、不可執行。
        XCTAssertTrue(session.readiness.canRegisterVisit)
        XCTAssertFalse(session.canRegisterVisit)
        XCTAssertFalse(session.canExecute)
    }

    func testErrorCodeParsing() throws {
        XCTAssertEqual(V2Error.parseCode(try Fixture.data("v2-error")), "VISIT_NOT_FOUND")
        XCTAssertNil(V2Error.parseCode(Data(#"{"code":"bad code <script>"}"#.utf8)))
        XCTAssertNil(V2Error.parseCode(Data("not json".utf8)))
    }

    func testStatusMapping() {
        XCTAssertEqual(V2Error.fromStatus(400), .invalid)
        XCTAssertEqual(V2Error.fromStatus(401), .unauthenticated)
        XCTAssertEqual(V2Error.fromStatus(403), .forbidden)
        XCTAssertEqual(V2Error.fromStatus(404), .notFound)
        XCTAssertEqual(V2Error.fromStatus(409, code: "STALE_ROW_VERSION"), .conflict(code: "STALE_ROW_VERSION"))
        XCTAssertEqual(V2Error.fromStatus(422), .unprocessable(code: nil))
        XCTAssertEqual(V2Error.fromStatus(500), .server(status: 500))
        XCTAssertEqual(V2Error.from(URLError(.notConnectedToInternet)), .offline)
    }

    func testIdRules() {
        XCTAssertTrue(V2ID.isValid("1"))
        XCTAssertTrue(V2ID.isValid("9999999999999999999"))
        XCTAssertFalse(V2ID.isValid("0"))
        XCTAssertFalse(V2ID.isValid("01"))
        XCTAssertFalse(V2ID.isValid("12345678901234567890"))
        XCTAssertFalse(V2ID.isValid("DEMO-V1"))
        XCTAssertTrue(V2ID.numericLess("9", "10"))
        XCTAssertFalse(V2ID.numericLess("10", "9"))
    }
}

/// 與 React／Android 共用的 docs/v2/contracts/v2-enums.json 比對。
final class V2ContractTests: XCTestCase {
    private struct Contract: Decodable {
        let enums: [String: [String]]
        let fields: [String: [String]]
    }

    private func contract() throws -> Contract {
        try Fixture.decode(Contract.self, "v2-enums")
    }

    func testEnumsMatchSharedContract() throws {
        let enums = try contract().enums
        XCTAssertEqual(enums["sessionStatus"], SessionStatus.all)
        XCTAssertEqual(enums["rulesetStatus"], V2Enums.rulesetStatus)
        XCTAssertEqual(enums["visitStatus"], VisitStatus.all)
        XCTAssertEqual(enums["flowMode"], V2Enums.flowMode)
        XCTAssertEqual(enums["taskStatus"], TaskStatus.all)
        XCTAssertEqual(enums["variantCode"], V2Enums.variantCode)
        XCTAssertEqual(enums["sourceKind"], V2Enums.sourceKind)
        XCTAssertEqual(enums["executionStatus"], ExecutionStatus.all)
        XCTAssertEqual(enums["flowRole"], V2Enums.flowRole)
        XCTAssertEqual(enums["examKind"], V2Enums.examKind)
        XCTAssertEqual(enums["fastingMode"], V2Enums.fastingMode)
    }

    private func propertyNames(_ value: Any) -> [String] {
        Mirror(reflecting: value).children.compactMap(\.label)
    }

    func testDtoFieldsMatchSharedContract() throws {
        let fields = try contract().fields
        let visit = try XCTUnwrap(try Fixture.decode(V2VisitList.self, "phase02f2-visit-list").items.first)
        let task = try XCTUnwrap(try Fixture.decode(V2TaskList.self, "phase02f2-task-list").items.first)
        XCTAssertEqual(propertyNames(visit), fields["visit"])
        XCTAssertEqual(propertyNames(task), fields["task"])
        #if DEBUG
        XCTAssertEqual(propertyNames(DemoV2Data.executions[0]), fields["execution"])
        #endif
    }

    func testVisitAndTaskFixturesHaveEveryKey() throws {
        let fields = try contract().fields
        for (fixture, key) in [("phase02f2-visit-list", "visit"), ("phase02f2-task-list", "task")] {
            let root = try XCTUnwrap(JSONSerialization.jsonObject(with: try Fixture.data(fixture)) as? [String: Any])
            let first = try XCTUnwrap((root["items"] as? [[String: Any]])?.first)
            XCTAssertEqual(Set(first.keys), Set(try XCTUnwrap(fields[key])), fixture)
        }
    }
}

final class RemotePatientV2RepositoryTests: XCTestCase {
    func testWithoutTrustedAuthEveryCallIsRefusedAndNothingIsSent() async {
        let spy = SpyTransport(status: 200, data: Data("{}".utf8))
        let counter = CallCounter()
        let repo = RemotePatientV2Repository(auth: NoTrustedV2Auth(), baseURL: testBaseURL) {
            counter.increment()
            return spy
        }
        let calls: [() async throws -> Void] = [
            { _ = try await repo.listSessions() },
            { _ = try await repo.listExamDefinitions(sessionId: "1") },
            { _ = try await repo.listPatients() },
            { _ = try await repo.findVisits(patientId: "P001") },
            { _ = try await repo.listTasks(visitId: "1") },
            { _ = try await repo.listExecutions(taskId: "1") },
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

    func testImplementedTaskEndpointWithInjectedAuth() async throws {
        let spy = SpyTransport(status: 200, data: try Fixture.data("phase02f2-task-list"))
        let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let tasks = try await repo.listTasks(visitId: "9007199254740995")
        XCTAssertEqual(tasks.count, 1)
        let request = try XCTUnwrap(spy.requests.first)
        XCTAssertEqual(request.url?.absoluteString, "http://unit-test.invalid/ctx/api/v2/visits/9007199254740995/tasks?page=0&size=20")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "UnitTestOnly not-a-real-credential")
    }

    func testInvalidIdIsRejectedBeforeSending() async {
        let spy = SpyTransport(status: 200, data: Data())
        let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        do {
            _ = try await repo.listTasks(visitId: "DEMO-V1")
            XCTFail("非法 ID 不應送出")
        } catch {
            XCTAssertEqual(error as? V2Error, .invalid)
        }
        XCTAssertTrue(spy.requests.isEmpty)
    }

    func testForbiddenIsNotTurnedIntoEmptyList() async throws {
        let spy = SpyTransport(status: 403, data: Data(#"{"code":"VISIT_SCOPE_DENIED"}"#.utf8))
        let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        do {
            _ = try await repo.listTasks(visitId: "1")
            XCTFail("403 不應變成空集合")
        } catch {
            XCTAssertEqual(error as? V2Error, .forbidden)
        }
    }

    func testOfflineAndUnimplemented() async throws {
        let offline = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) {
            SpyTransport { _ in throw URLError(.notConnectedToInternet) }
        }
        do {
            _ = try await offline.listSessions()
            XCTFail("應為離線")
        } catch {
            XCTAssertEqual(error as? V2Error, .offline)
        }

        let spy = SpyTransport(status: 200, data: Data())
        let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        do {
            _ = try await repo.listExecutions(taskId: "1")
            XCTFail("Execution API 尚未實作")
        } catch {
            guard case .notImplemented = error as? V2Error else { return XCTFail("應為 notImplemented") }
        }
        XCTAssertTrue(spy.requests.isEmpty)
    }

    func testSessionsAndDefinitionsDecode() async throws {
        let sessionList = try Fixture.data("v2-session-list")
        let sessionObject = try XCTUnwrap(
            (try JSONSerialization.jsonObject(with: sessionList) as? [String: Any])?["items"] as? [[String: Any]]
        ).first
        let sessionData = try JSONSerialization.data(withJSONObject: try XCTUnwrap(sessionObject))
        let definitions = Data(#"{"items":[{"rulesetId":"2","examDefId":"3","examCode":"REG","examName":"合成櫃檯","kind":"SERVICE","flowRole":"FIRST","fastingMode":"NONE","minFastSec":null}],"total":1,"versionCode":"fixture-rules","rulesetStatus":"DRAFT","previewOnly":true}"#.utf8)
        let spy = SpyTransport { request in
            let path = request.url?.path ?? ""
            if path.hasSuffix("/exam-definitions") { return HTTPResponse(status: 200, data: definitions) }
            if path.hasSuffix("/sessions") { return HTTPResponse(status: 200, data: sessionList) }
            return HTTPResponse(status: 200, data: sessionData)
        }
        let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let sessions = try await repo.listSessions()
        XCTAssertEqual(sessions.first?.sessionCode, "SYNTHETIC-DRAFT")
        let defs = try await repo.listExamDefinitions(sessionId: "9007199254740993")
        XCTAssertEqual(defs.first?.flowRole, "FIRST")
        XCTAssertNil(defs.first?.minFastSec)
        XCTAssertEqual(spy.requests.last?.url?.path, "/ctx/api/v2/rulesets/fixture-rules/exam-definitions")
    }
}

final class V2ProgressAndLabelTests: XCTestCase {
    private func task(_ id: String, required: Bool, status: String) throws -> V2Task {
        let json = #"{"taskId":"\#(id)","visitId":"1","sessionId":"1","rulesetId":"1","examDefId":"1","examCode":"C","examName":"N","occurrenceNo":"1","variantCode":"UNKNOWN","required":\#(required),"status":"\#(status)","earliestStartAt":null,"latestEndAt":null,"completedAt":null,"sourceKind":"LIVE","rowVersion":"0"}"#
        return try JSONDecoder().decode(V2Task.self, from: Data(json.utf8))
    }

    func testProgressCountsRequiredNotCancelled() throws {
        let tasks = [
            try task("1", required: true, status: TaskStatus.completed),
            try task("2", required: true, status: TaskStatus.pending),
            try task("3", required: true, status: TaskStatus.cancelled),
            try task("4", required: false, status: TaskStatus.completed),
            try task("5", required: true, status: TaskStatus.skipped),
        ]
        let progress = V2Progress.compute(tasks)
        XCTAssertEqual(progress.requiredCompleted, 1)
        XCTAssertEqual(progress.requiredTotal, 3)
        XCTAssertEqual(progress.percent, 33)
        XCTAssertEqual(V2Progress.pendingRequired(tasks).map(\.taskId), ["2"])
        XCTAssertEqual(V2Progress.compute([]).percent, 0)
    }

    func testLabels() {
        XCTAssertEqual(V2Labels.task("IN_PROGRESS"), "檢查中")
        XCTAssertEqual(V2Labels.task("SOMETHING_NEW"), "SOMETHING_NEW")
        XCTAssertEqual(V2Labels.visit("PLANNED"), "已登記（尚未報到）")
        XCTAssertEqual(V2Labels.session("OPEN", demo: true), "OPEN — 模擬開場（Demo）")
        XCTAssertEqual(V2Labels.session("OPEN"), "OPEN — 開場中")
        XCTAssertEqual(V2Labels.blocker("X_Y"), "未識別條件：X_Y")
        XCTAssertEqual(V2Labels.flowRole(nil), "—")
        XCTAssertEqual(V2Labels.time("2026-11-02T08:04:00+08:00"), "2026-11-02 08:04")
        XCTAssertEqual(V2Labels.time(nil), "—")
        XCTAssertEqual(V1Labels.examStatus("COMPLETED"), "已完成")
    }
}
