import Foundation
import XCTest
@testable import HealthCheckCore

/// 單元測試用的假 Staff 服務：回傳預先指定的結果（模擬回應，不代表真實後端驗收）。
final class FakeStaffService: StaffV1Service, @unchecked Sendable {
    private let lock = NSLock()
    private var ws1Calls: [(String, String)] = []
    private var ws2Calls: [String] = []
    var ws1Result: APIResult<Ws1CheckResponse>
    var ws2Result: APIResult<Ws2CompleteResponse>
    let delayNanoseconds: UInt64

    init(ws1: APIResult<Ws1CheckResponse>, ws2: APIResult<Ws2CompleteResponse> = .networkError("未設定"), delayNanoseconds: UInt64 = 30_000_000) {
        self.ws1Result = ws1
        self.ws2Result = ws2
        self.delayNanoseconds = delayNanoseconds
    }

    func ws1Check(patientId: String, stationId: String) async -> APIResult<Ws1CheckResponse> {
        lock.withLock { ws1Calls.append((patientId, stationId)) }
        try? await Task.sleep(nanoseconds: delayNanoseconds)
        return lock.withLock { ws1Result }
    }

    func ws2Complete(code1: String) async -> APIResult<Ws2CompleteResponse> {
        lock.withLock { ws2Calls.append(code1) }
        try? await Task.sleep(nanoseconds: delayNanoseconds)
        return lock.withLock { ws2Result }
    }

    var ws1Count: Int { lock.withLock { ws1Calls.count } }
    var ws2Codes: [String] { lock.withLock { ws2Calls } }
    var lastWs1: (String, String)? { lock.withLock { ws1Calls.last } }
}

private func decode<T: Decodable>(_ json: String) throws -> T {
    try JSONDecoder().decode(T.self, from: Data(json.utf8))
}

final class StaffInputTests: XCTestCase {
    func testQRValidationMatchesAndroid() {
        XCTAssertNil(StaffInputValidator.validateQR(" P001 ", target: .patient))
        XCTAssertNil(StaffInputValidator.validateQR("S002", target: .station))
        XCTAssertEqual(StaffInputValidator.validateQR("   ", target: .patient), "QR 內容為空")
        XCTAssertEqual(StaffInputValidator.validateQR("S002", target: .patient), "請掃描受檢者 QR（P 開頭加數字，例如 P001）")
        XCTAssertEqual(StaffInputValidator.validateQR("P001", target: .station), "請掃描檢查站 QR（S 開頭加數字，例如 S002）")
        XCTAssertEqual(StaffInputValidator.validateQR("S12345678901", target: .station), "QR 內容過長（上限 10 字元）：S12345678901")
        XCTAssertNotNil(StaffInputValidator.validateQR("https://example.test/P001", target: .patient))
        XCTAssertNotNil(StaffInputValidator.validateQR("P00A", target: .patient))
    }

    func testManualInputValidation() {
        XCTAssertEqual(StaffInputValidator.patientIdError(""), "請輸入或掃描 Patient ID")
        XCTAssertEqual(StaffInputValidator.stationIdError(" "), "請輸入或掃描 Station ID")
        XCTAssertEqual(StaffInputValidator.patientIdError(String(repeating: "P", count: 21)), "Patient ID 最多 20 字元")
        XCTAssertEqual(StaffInputValidator.stationIdError("S1234567890"), "Station ID 最多 10 字元")
        // 手動輸入只檢查長度（與 Android 相同），格式由後端判斷。
        XCTAssertNil(StaffInputValidator.patientIdError("p001"))
    }

    func testScanDebouncer() {
        var debouncer = ScanDebouncer(interval: 1.5)
        let t0 = Date(timeIntervalSince1970: 1_000)
        XCTAssertTrue(debouncer.shouldHandle("S99X", at: t0))
        XCTAssertFalse(debouncer.shouldHandle("S99X", at: t0.addingTimeInterval(0.5)))
        XCTAssertTrue(debouncer.shouldHandle("P001", at: t0.addingTimeInterval(0.6)))
        XCTAssertTrue(debouncer.shouldHandle("S99X", at: t0.addingTimeInterval(2.5)))
        debouncer.lock()
        XCTAssertFalse(debouncer.shouldHandle("P002", at: t0.addingTimeInterval(10)))
    }
}

final class StaffV1ServiceTests: XCTestCase {
    func testWs1RequestFormat() async throws {
        let response = #"{"allowed":true,"message":"可進行檢查","examId":"E2","examName":"抽血","remainingExams":[],"code1":"11111111-2222-3333-4444-555555555555"}"#
        let spy = SpyTransport(status: 200, data: Data(response.utf8))
        let result = await RemoteStaffV1Service(baseURL: testBaseURL, transport: spy).ws1Check(patientId: "P001", stationId: "S002")
        let request = try XCTUnwrap(spy.requests.first)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.absoluteString, "http://unit-test.invalid/ctx/api/ws1/check")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/json")
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: try XCTUnwrap(request.httpBody)) as? [String: String])
        XCTAssertEqual(body, ["patientId": "P001", "stationId": "S002"])
        XCTAssertEqual(result.value?.allowed, true)
        XCTAssertEqual(result.value?.code1, "11111111-2222-3333-4444-555555555555")
    }

    func testWs2RequestFormat() async throws {
        let spy = SpyTransport(status: 200, data: Data(#"{"success":true,"message":"檢查完成"}"#.utf8))
        let result = await RemoteStaffV1Service(baseURL: testBaseURL, transport: spy).ws2Complete(code1: "abc")
        let request = try XCTUnwrap(spy.requests.first)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/ctx/api/ws2/complete")
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: try XCTUnwrap(request.httpBody)) as? [String: String])
        XCTAssertEqual(body, ["code1": "abc"])
        XCTAssertEqual(result.value?.success, true)
    }

    func testDefaultErrorMessages() async {
        let ws1 = await RemoteStaffV1Service(baseURL: testBaseURL, transport: SpyTransport(status: 404, data: Data())).ws1Check(patientId: "P9", stationId: "S9")
        XCTAssertEqual(ws1.errorText, "找不到受檢者或站點（HTTP 404）")
        let ws2 = await RemoteStaffV1Service(baseURL: testBaseURL, transport: SpyTransport(status: 409, data: Data())).ws2Complete(code1: "x")
        XCTAssertEqual(ws2.errorText, "確認碼已使用或此檢查已完成（HTTP 409）")
        let server = await RemoteStaffV1Service(baseURL: testBaseURL, transport: SpyTransport(status: 500, data: Data(#"{"message":"Oracle 連線失敗"}"#.utf8))).ws1Check(patientId: "P1", stationId: "S1")
        XCTAssertEqual(server.errorText, "Oracle 連線失敗（HTTP 500）")
        let offline = await RemoteStaffV1Service(baseURL: testBaseURL, transport: SpyTransport { _ in throw URLError(.cannotConnectToHost) }).ws1Check(patientId: "P1", stationId: "S1")
        XCTAssertEqual(offline.errorText, "無法連線到伺服器，請確認 Backend 已啟動且位址正確")
    }
}

@MainActor
final class StaffV1ControllerTests: XCTestCase {
    private func allowed(code: String? = "CODE-1") throws -> Ws1CheckResponse {
        let codeJSON = code.map { "\"\($0)\"" } ?? "null"
        return try decode(#"{"allowed":true,"message":"可進行檢查","examId":"E2","examName":"抽血","remainingExams":[{"examId":"E3","examName":"胸部X光"}],"code1":\#(codeJSON)}"#)
    }

    func testManualFlowWs1ThenWs2() async throws {
        let service = FakeStaffService(ws1: .success(try allowed()), ws2: .success(try decode(#"{"success":true,"message":"檢查完成"}"#)))
        let controller = StaffV1Controller(service: service)
        controller.setPatientId(" P001 ")
        controller.setStationId("S002")
        controller.checkEligibility()
        XCTAssertTrue(controller.busy)
        await controller.waitUntilIdle()
        XCTAssertEqual(service.lastWs1?.0, "P001")
        XCTAssertEqual(controller.patientId, "P001")
        guard case .result(_, _, let response) = controller.ws1 else { return XCTFail("應有 WS1 結果") }
        XCTAssertEqual(response.remainingExams?.first?.examName, "胸部X光")
        XCTAssertEqual(controller.code1, "CODE-1")

        controller.confirmComplete()
        await controller.waitUntilIdle()
        XCTAssertEqual(service.ws2Codes, ["CODE-1"])
        XCTAssertNil(controller.code1, "成功後 code1 已消耗，不可重送")
        controller.confirmComplete()
        await controller.waitUntilIdle()
        XCTAssertEqual(service.ws2Codes.count, 1)
        XCTAssertTrue(controller.hasResult)
        controller.resetAll()
        XCTAssertEqual(controller.patientId, "")
        XCTAssertEqual(controller.ws1, .idle)
    }

    func testDuplicateSubmissionIsIgnoredWhileBusy() async throws {
        let service = FakeStaffService(ws1: .success(try allowed()), delayNanoseconds: 80_000_000)
        let controller = StaffV1Controller(service: service)
        controller.setPatientId("P001")
        controller.setStationId("S002")
        controller.checkEligibility()
        controller.checkEligibility()
        controller.setPatientId("P999")
        controller.startScan(.patient)
        await controller.waitUntilIdle()
        XCTAssertEqual(service.ws1Count, 1)
        XCTAssertEqual(controller.patientId, "P001", "送出中不可修改輸入")
        XCTAssertNil(controller.scanTarget, "送出中不可開啟掃描")
    }

    func testValidationBlocksRequest() async {
        let service = FakeStaffService(ws1: .networkError("不應呼叫"))
        let controller = StaffV1Controller(service: service)
        controller.checkEligibility()
        await controller.waitUntilIdle()
        XCTAssertEqual(controller.patientIdError, "請輸入或掃描 Patient ID")
        XCTAssertEqual(controller.stationIdError, "請輸入或掃描 Station ID")
        XCTAssertEqual(service.ws1Count, 0)
    }

    func testBusinessRejectionHasNoCode() async throws {
        let rejected: Ws1CheckResponse = try decode(#"{"allowed":false,"message":"請先完成報到","examId":null,"examName":null,"remainingExams":[],"code1":"SHOULD-NOT-KEEP"}"#)
        let controller = StaffV1Controller(service: FakeStaffService(ws1: .success(rejected)))
        controller.setPatientId("P001")
        controller.setStationId("S002")
        controller.checkEligibility()
        await controller.waitUntilIdle()
        XCTAssertNil(controller.code1)
        controller.confirmComplete()
        XCTAssertFalse(controller.busy)
    }

    func testAllowedWithoutCodeCannotComplete() async throws {
        let controller = StaffV1Controller(service: FakeStaffService(ws1: .success(try allowed(code: "  "))))
        controller.setPatientId("P001")
        controller.setStationId("S002")
        controller.checkEligibility()
        await controller.waitUntilIdle()
        XCTAssertNil(controller.code1)
    }

    func testWs1NetworkAndServerErrors() async {
        for result in [APIResult<Ws1CheckResponse>.networkError("無法連線到伺服器"), .httpError(code: 500, message: "伺服器處理失敗")] {
            let controller = StaffV1Controller(service: FakeStaffService(ws1: result))
            controller.setPatientId("P001")
            controller.setStationId("S002")
            controller.checkEligibility()
            await controller.waitUntilIdle()
            XCTAssertEqual(controller.ws1, .error(result.errorText))
            XCTAssertNil(controller.code1)
        }
    }

    func testWs2ConflictClearsCodeButNetworkErrorKeepsIt() async throws {
        let conflict = FakeStaffService(ws1: .success(try allowed()), ws2: .httpError(code: 409, message: "確認碼已使用或此檢查已完成"))
        let c1 = StaffV1Controller(service: conflict)
        c1.setPatientId("P001"); c1.setStationId("S002"); c1.checkEligibility(); await c1.waitUntilIdle()
        c1.confirmComplete(); await c1.waitUntilIdle()
        XCTAssertEqual(c1.ws2, .error(code: 409, message: "確認碼已使用或此檢查已完成（HTTP 409）"))
        XCTAssertNil(c1.code1)
        XCTAssertEqual(StaffLabels.ws2ErrorTitle(409), "確認碼已使用或此檢查已完成")

        let offline = FakeStaffService(ws1: .success(try allowed()), ws2: .networkError("連線逾時"))
        let c2 = StaffV1Controller(service: offline)
        c2.setPatientId("P001"); c2.setStationId("S002"); c2.checkEligibility(); await c2.waitUntilIdle()
        c2.confirmComplete(); await c2.waitUntilIdle()
        XCTAssertEqual(c2.code1, "CODE-1", "網路失敗可重試，保留 code1")
        c2.confirmComplete(); await c2.waitUntilIdle()
        XCTAssertEqual(offline.ws2Codes.count, 2)
    }

    func testScanAcceptanceAndInvalidQR() {
        let controller = StaffV1Controller(service: FakeStaffService(ws1: .networkError("x")))
        XCTAssertFalse(controller.acceptScan("P001"), "沒有開啟掃描時不接受")
        controller.startScan(.station)
        XCTAssertFalse(controller.acceptScan("P001"))
        XCTAssertEqual(controller.scanMessage, "請掃描檢查站 QR（S 開頭加數字，例如 S002）")
        XCTAssertEqual(controller.scanTarget, .station, "無效 QR 繼續掃描")
        XCTAssertTrue(controller.acceptScan(" S002 "))
        XCTAssertEqual(controller.stationId, "S002")
        XCTAssertNil(controller.scanTarget)
        XCTAssertFalse(controller.acceptScan("S003"), "已關閉掃描，重複回報不再接受")
        XCTAssertEqual(controller.stationId, "S002")
    }

    func testChangingInputClearsOldResult() async throws {
        let controller = StaffV1Controller(service: FakeStaffService(ws1: .success(try allowed())))
        controller.setPatientId("P001"); controller.setStationId("S002"); controller.checkEligibility()
        await controller.waitUntilIdle()
        XCTAssertNotNil(controller.code1)
        controller.setStationId("S003")
        XCTAssertNil(controller.code1)
        XCTAssertEqual(controller.ws1, .idle)
        controller.replaceService(FakeStaffService(ws1: .networkError("x")))
        XCTAssertEqual(controller.ws1, .idle)
    }
}
