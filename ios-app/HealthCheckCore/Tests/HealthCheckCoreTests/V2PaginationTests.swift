import Foundation
import XCTest
@testable import HealthCheckCore

final class V2PaginationTests: XCTestCase {
    // Synthetic mutations exercise pagination without changing the authoritative fixtures.
    private func visits(page: Int = 0, size: Int = 20, total: Int64 = 1,
                        id: String = "9007199254740995") throws -> V2VisitList {
        var value = try Fixture.decode(V2VisitList.self, "phase02f2-visit-list")
        value.page = page; value.size = size; value.total = total
        value.items[0].visitId = id
        return value
    }

    private func tasks(page: Int = 0, size: Int = 20, total: Int64 = 1,
                       id: String = "9999999999999999999") throws -> V2TaskList {
        var value = try Fixture.decode(V2TaskList.self, "phase02f2-task-list")
        value.page = page; value.size = size; value.total = total
        value.items[0].taskId = id
        return value
    }

    private func assertFailure(_ expected: V2Error,
                               _ operation: () async throws -> Void,
                               file: StaticString = #filePath, line: UInt = #line) async {
        do {
            try await operation()
            XCTFail("Expected failure", file: file, line: line)
        } catch {
            XCTAssertEqual(error as? V2Error, expected, file: file, line: line)
        }
    }

    func testVisitPagePreservesMetadataAndExplicitQuery() async throws {
        let data = try JSONEncoder().encode(visits(page: 2, size: 1, total: 3))
        let spy = SpyTransport(status: 200, data: data)
        let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let page = try await repo.listVisitPage(sessionId: "9007199254740993", page: 2, size: 1)
        XCTAssertEqual(page.page, 2)
        XCTAssertEqual(page.size, 1)
        XCTAssertEqual(page.total, 3)
        XCTAssertEqual(page.rulesetId, "9007199254740994")
        XCTAssertEqual(page.versionCode, "fixture-rules")
        XCTAssertEqual(spy.requests.first?.url?.query, "page=2&size=1")
    }

    func testArrayConveniencesReadEveryVisitAndTaskPage() async throws {
        var v1 = try visits(page: 1, total: 21, id: "8")
        var first = try visits(total: 21)
        first.items = (1...20).map { index in
            var visit = first.items[0]; visit.visitId = String(index + 100); return visit
        }
        let firstVisits = try JSONEncoder().encode(first)
        v1.items[0].visitId = "200"
        let lastVisits = try JSONEncoder().encode(v1)
        var t0 = try tasks(total: 21)
        t0.items = (1...20).map { index in
            var task = t0.items[0]; task.taskId = String(index + 300); return task
        }
        let firstTasks = try JSONEncoder().encode(t0)
        let lastTasks = try JSONEncoder().encode(tasks(page: 1, total: 21, id: "400"))
        let spy = SpyTransport { request in
            let second = request.url?.query?.contains("page=1&") == true
            let isTasks = request.url?.path.hasSuffix("/tasks") == true
            return HTTPResponse(status: 200, data: isTasks
                ? (second ? lastTasks : firstTasks) : (second ? lastVisits : firstVisits))
        }
        let staff = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let patient = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let allVisits = try await staff.listVisits(sessionId: "9007199254740993")
        let staffTasks = try await staff.listTasks(visitId: "9007199254740995")
        let patientTasks = try await patient.listTasks(visitId: "9007199254740995")
        XCTAssertEqual(allVisits.count, 21)
        XCTAssertEqual(allVisits.last?.visitId, "200")
        XCTAssertEqual(staffTasks.count, 21)
        XCTAssertEqual(patientTasks.last?.taskId, "400")
        XCTAssertEqual(spy.requests.count, 6)
    }

    func testEmptyEnvelopesRemainSuccessfulAndKeepContext() async throws {
        for name in ["phase02f2-empty-visit-list", "phase02f2-empty-task-list"] {
            let spy = SpyTransport(status: 200, data: try Fixture.data(name))
            let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            if name.contains("empty-visit") {
                let result = try await repo.listVisitPage(sessionId: "9007199254740993")
                XCTAssertEqual(result.total, 0)
                XCTAssertEqual(result.sessionId, "9007199254740993")
                XCTAssertTrue(result.items.isEmpty)
            } else {
                let result = try await repo.listTaskPage(visitId: "9007199254740995")
                XCTAssertEqual(result.total, 0)
                XCTAssertEqual(result.visitId, "9007199254740995")
                XCTAssertTrue(result.items.isEmpty)
            }
        }
    }

    func testInvalidPagingNeverSendsEitherEndpoint() async {
        let spy = SpyTransport(status: 200, data: Data())
        let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        for (page, size) in [(-1, 20), (2147483648, 20), (0, 0), (0, 101)] {
            await assertFailure(.invalid) { _ = try await repo.listVisitPage(sessionId: "1", page: page, size: size) }
            await assertFailure(.invalid) { _ = try await repo.listTaskPage(visitId: "1", page: page, size: size) }
        }
        XCTAssertTrue(spy.requests.isEmpty)
    }

    func testMaximumPageAndSizeAreAccepted() async throws {
        var page = try tasks(page: 2147483647, size: 100, total: 0)
        page.items = []
        let spy = SpyTransport(status: 200, data: try JSONEncoder().encode(page))
        let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let result = try await repo.listTaskPage(visitId: page.visitId, page: 2147483647, size: 100)
        XCTAssertTrue(result.items.isEmpty)
        XCTAssertEqual(spy.requests.first?.url?.query, "page=2147483647&size=100")
    }

    func testEnvelopeAndItemParentMismatchesAreRejected() async throws {
        var visitPages = [V2VisitList]()
        var v = try visits(); v.sessionId = "7"; visitPages.append(v)
        v = try visits(); v.items[0].sessionId = "7"; visitPages.append(v)
        v = try visits(); v.items[0].rulesetId = "7"; visitPages.append(v)
        for page in visitPages {
            let spy = SpyTransport(status: 200, data: try JSONEncoder().encode(page))
            let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            await assertFailure(.server(status: 200)) {
                _ = try await repo.listVisitPage(sessionId: "9007199254740993")
            }
        }
        var taskPages = [V2TaskList]()
        var t = try tasks(); t.visitId = "7"; taskPages.append(t)
        t = try tasks(); t.items[0].visitId = "7"; taskPages.append(t)
        t = try tasks(); t.items[0].sessionId = "7"; taskPages.append(t)
        t = try tasks(); t.items[0].rulesetId = "7"; taskPages.append(t)
        for page in taskPages {
            let spy = SpyTransport(status: 200, data: try JSONEncoder().encode(page))
            let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            await assertFailure(.server(status: 200)) {
                _ = try await repo.listTaskPage(visitId: "9007199254740995")
            }
        }
    }

    func testExpectedVisitAndSessionContextRejectsWrongVersionOrRuleset() async throws {
        let visit = try XCTUnwrap(visits().items.first)
        var session = try XCTUnwrap(Fixture.decode(V2SessionPage.self, "v2-session-list").items.first)
        session.sessionId = visit.sessionId; session.rulesetId = visit.rulesetId
        let page = try tasks()
        for version in [page.versionCode, "wrong-version"] {
            session.versionCode = version
            let expectedSession = session
            var response = page
            if version == page.versionCode {
                response.rulesetId = "7"
                response.items[0].rulesetId = "7"
            }
            let spy = SpyTransport(status: 200, data: try JSONEncoder().encode(response))
            let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            await assertFailure(.server(status: 200)) {
                _ = try await repo.listTasks(visit: visit, session: expectedSession)
            }
        }
    }

    func testAggregationRejectsMetadataDriftDuplicatesAndNoProgress() async throws {
        var first = try visits(total: 21)
        first.items = (1...20).map { index in
            var item = first.items[0]; item.visitId = String(index + 100); return item
        }
        let firstData = try JSONEncoder().encode(first)
        var secondPages = [V2VisitList]()
        var next = try visits(page: 1, total: 22, id: "200"); secondPages.append(next)
        next = try visits(page: 1, total: 21, id: "200"); next.versionCode = "changed"; secondPages.append(next)
        next = try visits(page: 1, total: 21, id: "101"); secondPages.append(next)
        next = try visits(page: 1, total: 21); next.items = []; secondPages.append(next)
        for page in secondPages {
            let secondData = try JSONEncoder().encode(page)
            let spy = SpyTransport { request in
                HTTPResponse(status: 200, data: request.url?.query?.contains("page=1&") == true ? secondData : firstData)
            }
            let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            await assertFailure(.server(status: 200)) { _ = try await repo.listVisits(sessionId: "9007199254740993") }
            XCTAssertEqual(spy.requests.count, 2)
        }
    }

    func testBothEndpointsPreserveHttpFailures() async {
        for (status, expected) in [(401, V2Error.unauthenticated), (403, .forbidden),
                                    (404, .notFound), (409, .conflict(code: "RULESET_NOT_APPROVED"))] {
            let spy = SpyTransport(status: status, data: Data(#"{"code":"RULESET_NOT_APPROVED"}"#.utf8))
            let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            await assertFailure(expected) { _ = try await repo.listVisitPage(sessionId: "1") }
            await assertFailure(expected) { _ = try await repo.listTaskPage(visitId: "1") }
        }
    }

    func testPageMethodsWithoutAuthNeverCreateTransportAndPatientLookupStaysUnimplemented() async {
        let counter = CallCounter()
        let spy = SpyTransport(status: 200, data: Data())
        let staff = RemoteStaffV2Repository(auth: NoTrustedV2Auth(), baseURL: testBaseURL) { counter.increment(); return spy }
        let patient = RemotePatientV2Repository(auth: NoTrustedV2Auth(), baseURL: testBaseURL) { counter.increment(); return spy }
        await assertFailure(.authUnavailable) { _ = try await staff.listVisitPage(sessionId: "1") }
        await assertFailure(.authUnavailable) { _ = try await staff.listTaskPage(visitId: "1") }
        await assertFailure(.authUnavailable) { _ = try await patient.listTaskPage(visitId: "1") }
        XCTAssertEqual(counter.value, 0)
        XCTAssertTrue(spy.requests.isEmpty)
        let authenticated = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        do {
            _ = try await authenticated.findVisits(patientId: "opaque")
            XCTFail("No patient-scoped endpoint exists")
        } catch {
            guard case .notImplemented = error as? V2Error else { return XCTFail("Expected notImplemented") }
        }
        XCTAssertTrue(spy.requests.isEmpty)
    }
    func testKnownContextSuccessDoesNotInventPatientOnTasks() async throws {
        let visit = try XCTUnwrap(visits().items.first)
        var session = try XCTUnwrap(Fixture.decode(V2SessionPage.self, "v2-session-list").items.first)
        session.sessionId = visit.sessionId
        session.rulesetId = visit.rulesetId
        session.versionCode = "fixture-rules"
        let spy = SpyTransport(status: 200, data: try Fixture.data("phase02f2-task-list"))
        let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        let result = try await repo.listTasks(visit: visit, session: session)
        XCTAssertEqual(result.first?.taskId, "9999999999999999999")
        XCTAssertEqual(spy.requests.count, 1)
        XCTAssertEqual(spy.requests.first?.url?.query, "page=0&size=20")
    }

    func testVisitEnvelopeIsCheckedAgainstKnownSessionVersion() async throws {
        let page = try visits()
        var session = try XCTUnwrap(Fixture.decode(V2SessionPage.self, "v2-session-list").items.first)
        session.sessionId = page.sessionId
        session.rulesetId = page.rulesetId
        session.versionCode = "different-version"
        let spy = SpyTransport(status: 200, data: try JSONEncoder().encode(page))
        let repo = RemoteStaffV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
        await assertFailure(.server(status: 200)) { _ = try await repo.listVisits(session: session) }
    }

    func testTaskAggregationRejectsContextDriftAndDuplicateIds() async throws {
        var first = try tasks(total: 21)
        let template = first.items[0]
        first.items = (1...20).map { index in
            var item = template; item.taskId = String(index + 100); return item
        }
        let firstData = try JSONEncoder().encode(first)
        var secondPages = [V2TaskList]()
        var next = try tasks(page: 1, total: 21, id: "200")
        next.sessionId = "7"; next.items[0].sessionId = "7"; secondPages.append(next)
        next = try tasks(page: 1, total: 21, id: "200")
        next.rulesetId = "7"; next.items[0].rulesetId = "7"; secondPages.append(next)
        next = try tasks(page: 1, total: 21, id: "101"); secondPages.append(next)
        for page in secondPages {
            let secondData = try JSONEncoder().encode(page)
            let spy = SpyTransport { request in
                HTTPResponse(status: 200, data: request.url?.query?.contains("page=1&") == true ? secondData : firstData)
            }
            let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            await assertFailure(.server(status: 200)) { _ = try await repo.listTasks(visitId: "9007199254740995") }
            XCTAssertEqual(spy.requests.count, 2)
        }
    }

    func testMalformedPaginationResponsesAreRejected() async throws {
        var pages = [V2TaskList]()
        var page = try tasks(); page.page = 1; pages.append(page)
        page = try tasks(); page.size = 19; pages.append(page)
        page = try tasks(); page.total = -1; pages.append(page)
        page = try tasks(); page.total = 2; pages.append(page)
        page = try tasks(); page.total = 2; page.items.append(page.items[0]); pages.append(page)
        for response in pages {
            let spy = SpyTransport(status: 200, data: try JSONEncoder().encode(response))
            let repo = RemotePatientV2Repository(auth: UnitTestOnlyAuth(), baseURL: testBaseURL) { spy }
            await assertFailure(.server(status: 200)) { _ = try await repo.listTaskPage(visitId: "9007199254740995") }
        }
    }

    #if DEBUG
    func testDemoPageMetadataAndScenarioFailuresStayLocal() async throws {
        let staff: StaffV2Repository = InMemoryStaffV2Repository()
        let first = try await staff.listVisitPage(sessionId: "DEMO-S2", page: 0, size: 1)
        let second = try await staff.listVisitPage(sessionId: "DEMO-S2", page: 1, size: 1)
        XCTAssertEqual(first.items.first?.visitId, "DEMO-V1")
        XCTAssertEqual(second.items.first?.visitId, "DEMO-V2")
        XCTAssertEqual(first.total, 3)
        XCTAssertEqual(first.versionCode, "DEMO-RULESET-SIMULATED")
        let patient: PatientV2Repository = InMemoryPatientV2Repository()
        let tasks = try await patient.listTaskPage(visitId: "DEMO-V1", page: 1, size: 2)
        XCTAssertEqual(tasks.items.map(\.taskId), ["DEMO-T3", "DEMO-T4"])
        XCTAssertEqual(tasks.total, 5)
        let forbidden = ScenarioPatientV2Repository(delegate: patient, scenario: .forbidden)
        await assertFailure(.forbidden) { _ = try await forbidden.listTaskPage(visitId: "DEMO-V1") }
        let offline = ScenarioStaffV2Repository(delegate: staff, scenario: .offline)
        await assertFailure(.offline) { _ = try await offline.listVisitPage(sessionId: "DEMO-S2") }
        let official = DemoScenario.official.makePatientRepository(baseURL: testBaseURL)
        await assertFailure(.authUnavailable) { _ = try await official.listTaskPage(visitId: "1") }
    }
    #endif

}
