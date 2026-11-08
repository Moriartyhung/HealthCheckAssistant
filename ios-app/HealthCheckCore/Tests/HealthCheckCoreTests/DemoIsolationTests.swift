import Foundation
import XCTest
@testable import HealthCheckCore

/// Debug／Release Demo 隔離。
/// - Debug：Demo 型別存在，且行為與 Android Patient 相同。
/// - Release：`HealthCheckBuild.demoAvailable == false`，Demo 型別不存在（此檔的 Demo 測試整段不編譯）。
///   Release App 的二進位檔另由 scripts/verify.sh 以字串掃描確認不含 Demo 資料。
final class DemoIsolationTests: XCTestCase {
    func testBuildFlagMatchesConfiguration() {
        #if DEBUG
        XCTAssertTrue(HealthCheckBuild.demoAvailable)
        #else
        XCTAssertFalse(HealthCheckBuild.demoAvailable)
        #endif
    }
}

#if DEBUG
final class PatientDemoTests: XCTestCase {
    private func load(_ scenario: DemoScenario, patient: String? = nil) async throws -> PatientV2Snapshot {
        try await PatientV2Loader.load(repository: scenario.makePatientRepository(baseURL: testBaseURL), preferredPatientId: patient)
    }

    func testPatientScenarioListMatchesAndroid() {
        XCTAssertEqual(DemoScenario.patientCases.map(\.patientLabel), ["Demo 資料", "無資料", "網路離線", "權限不足 403", "伺服器錯誤 500", "正式 API"])
        XCTAssertEqual(DemoScenario.staffCases.map(\.staffLabel), ["Demo 資料", "操作未授權 403", "資料衝突 409", "網路離線", "伺服器錯誤 500", "正式 API"])
    }

    func testNormalSelectsFirstPatientWithPlannedVisit() async throws {
        let snapshot = try await load(.normal)
        XCTAssertEqual(snapshot.patients.count, 4)
        XCTAssertEqual(snapshot.sessions.count, 2)
        XCTAssertEqual(snapshot.selectedPatientId, "DEMO-P01")
        let card = try XCTUnwrap(snapshot.cards.first)
        XCTAssertEqual(card.visit.status, VisitStatus.planned)
        XCTAssertEqual(card.session.sessionCode, "DEMO-OPEN")
        XCTAssertEqual(card.requiredRows.count, 3)
        XCTAssertEqual(card.optionalRows.map(\.task.examName), ["磁振造影（示範）"])
        XCTAssertEqual(card.pendingRequired.count, 3)
        XCTAssertEqual(card.progress.percent, 0)
        XCTAssertEqual(card.rows.first?.flowRole, "FIRST")
    }

    func testInProgressPatientShowsLatestExecution() async throws {
        let snapshot = try await load(.normal, patient: "DEMO-P02")
        let card = try XCTUnwrap(snapshot.cards.first)
        XCTAssertEqual(card.progress.requiredCompleted, 2)
        XCTAssertEqual(card.progress.requiredTotal, 5)
        let xray = try XCTUnwrap(card.rows.first { $0.task.taskId == "DEMO-T4" })
        XCTAssertEqual(xray.latestExecution?.startedAt, "2026-11-02T08:22:00+08:00")
        XCTAssertNil(xray.task.completedAt)
    }

    func testFinishedAndUnregisteredPatients() async throws {
        let finishedSnapshot = try await load(.normal, patient: "DEMO-P03")
        let finished = try XCTUnwrap(finishedSnapshot.cards.first)
        XCTAssertEqual(finished.progress.percent, 100)
        XCTAssertTrue(finished.pendingRequired.isEmpty)

        let none = try await load(.normal, patient: "DEMO-P04")
        XCTAssertEqual(none.selectedPatient?.displayName, "示範丁")
        XCTAssertTrue(none.cards.isEmpty)
    }

    func testDraftSessionIsBlocked() async throws {
        let snapshot = try await load(.normal)
        let draft = try XCTUnwrap(snapshot.sessions.first { $0.status == SessionStatus.draft })
        XCTAssertFalse(draft.canRegisterVisit)
        XCTAssertFalse(draft.canExecute)
        XCTAssertEqual(draft.readiness.blockers.count, 4)
    }

    func testEmptyScenario() async throws {
        let snapshot = try await load(.empty)
        XCTAssertEqual(snapshot.patients.count, 4)
        XCTAssertTrue(snapshot.sessions.isEmpty)
        XCTAssertTrue(snapshot.cards.isEmpty)
    }

    func testErrorScenarios() async {
        let expected: [(DemoScenario, V2Error)] = [(.offline, .offline), (.forbidden, .forbidden), (.server, .server(status: 500))]
        for (scenario, expectedError) in expected {
            do {
                _ = try await load(scenario)
                XCTFail("\(scenario) 應失敗")
            } catch {
                XCTAssertEqual(error as? V2Error, expectedError, "\(scenario)")
            }
        }
    }

    func testOfficialScenarioRefusesWithoutFallingBackToDemo() async {
        do {
            _ = try await load(.official)
            XCTFail("正式 API 情境不可成功")
        } catch {
            XCTAssertEqual(error as? V2Error, .authUnavailable)
        }
        XCTAssertTrue(DemoScenario.official.makePatientRepository(baseURL: testBaseURL) is RemotePatientV2Repository)
    }

    func testDemoIdentifiersAreClearlyFictional() {
        XCTAssertTrue(DemoV2Data.patients.allSatisfy { $0.patientId.hasPrefix("DEMO-") })
        XCTAssertTrue(DemoV2Data.sessions.allSatisfy { $0.sessionId.hasPrefix("DEMO-") })
        XCTAssertTrue(DemoV2Data.visits.allSatisfy { $0.visitId.hasPrefix("DEMO-") })
        XCTAssertTrue(DemoV2Data.tasks.allSatisfy { $0.taskId.hasPrefix("DEMO-") })
    }
}
#endif
