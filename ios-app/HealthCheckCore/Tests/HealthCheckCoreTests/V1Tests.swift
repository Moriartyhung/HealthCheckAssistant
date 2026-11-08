import Foundation
import XCTest
@testable import HealthCheckCore

final class V1DecodingTests: XCTestCase {
    func testDecodesPatientProgress() throws {
        let progress = try Fixture.decode(PatientProgressResponse.self, "v1-exams")
        XCTAssertEqual(progress.patientId, "SYN-P001")
        XCTAssertEqual(progress.completedCount, 1)
        XCTAssertEqual(progress.totalCount, 2)
        XCTAssertEqual(progress.exams?.count, 2)
        XCTAssertEqual(progress.exams?[0].isCompleted, true)
        XCTAssertEqual(progress.exams?[0].completedAt, "2026-10-01T10:30:00")
        XCTAssertNil(progress.exams?[1].completedAt)
        XCTAssertEqual(progress.exams?[1].isCompleted, false)
    }

    func testDecodesNextExamAndNullNext() throws {
        let next = try Fixture.decode(NextExamResponse.self, "v1-next")
        XCTAssertEqual(next.nextExam?.stationName, "合成二號站")
        XCTAssertNil(next.message)

        let none = try Fixture.decode(NextExamResponse.self, "v1-next-none")
        XCTAssertNil(none.nextExam)
        XCTAssertEqual(none.message, "所有檢查已完成")
    }

    func testMissingKeysAreNil() throws {
        let progress = try JSONDecoder().decode(PatientProgressResponse.self, from: Data("{}".utf8))
        XCTAssertNil(progress.patientId)
        XCTAssertNil(progress.exams)
    }

    func testStaffV1Payloads() throws {
        let request = try JSONEncoder().encode(Ws1CheckRequest(patientId: "P001", stationId: "S002"))
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: request) as? [String: String])
        XCTAssertEqual(object, ["patientId": "P001", "stationId": "S002"])

        let json = #"{"allowed":false,"message":"尚未完成前置項目","examId":null,"examName":null,"remainingExams":[{"examId":"E1","examName":"抽血"}],"code1":null}"#
        let response = try JSONDecoder().decode(Ws1CheckResponse.self, from: Data(json.utf8))
        XCTAssertEqual(response.allowed, false)
        XCTAssertNil(response.code1)
        XCTAssertEqual(response.remainingExams?.first?.examName, "抽血")

        let complete = try JSONDecoder().decode(Ws2CompleteResponse.self, from: Data(#"{"success":true,"message":"ok"}"#.utf8))
        XCTAssertEqual(complete.success, true)
    }
}

final class PatientV1ServiceTests: XCTestCase {
    func testBuildsPathUnderContextPathAndEncodesPatientId() async throws {
        let spy = SpyTransport(status: 200, data: try Fixture.data("v1-exams"))
        let service = RemotePatientV1Service(baseURL: testBaseURL, transport: spy)
        let result = await service.exams(patientId: "P 0/1")
        XCTAssertNotNil(result.value)
        XCTAssertEqual(spy.requests.first?.url?.absoluteString, "http://unit-test.invalid/ctx/api/patients/P%200%2F1/exams")
        XCTAssertEqual(spy.requests.first?.httpMethod, "GET")
        XCTAssertNil(spy.requests.first?.value(forHTTPHeaderField: "Authorization"))
    }

    func testHTTPErrorUsesServerMessage() async {
        let spy = SpyTransport(status: 404, data: Data(#"{"message":"查無此受檢者"}"#.utf8))
        let result = await RemotePatientV1Service(baseURL: testBaseURL, transport: spy).exams(patientId: "P999")
        XCTAssertEqual(result.errorText, "查無此受檢者（HTTP 404）")
    }

    func testHTTPErrorFallsBackToEndpointMessage() async {
        let spy = SpyTransport(status: 404, data: Data())
        let result = await RemotePatientV1Service(baseURL: testBaseURL, transport: spy).next(patientId: "P999")
        XCTAssertEqual(result.errorText, "找不到受檢者（HTTP 404）")

        let other = await RemotePatientV1Service(baseURL: testBaseURL, transport: SpyTransport(status: 503, data: Data())).next(patientId: "P1")
        XCTAssertEqual(other.errorText, "服務暫時無法使用（HTTP 503）")
    }

    func testNetworkErrorsMapToMessages() async {
        let spy = SpyTransport { _ in throw URLError(.cannotFindHost) }
        let result = await RemotePatientV1Service(baseURL: testBaseURL, transport: spy).exams(patientId: "P001")
        guard case .networkError(let message) = result else { return XCTFail("應為網路錯誤") }
        XCTAssertTrue(message.contains("找不到主機"))

        let timeout = await RemotePatientV1Service(baseURL: testBaseURL, transport: SpyTransport { _ in throw URLError(.timedOut) }).exams(patientId: "P001")
        XCTAssertTrue(timeout.errorText.contains("逾時"))
    }

    func testMalformedJSONIsParseError() async {
        let spy = SpyTransport(status: 200, data: Data(#"{"completedCount":"many"}"#.utf8))
        let result = await RemotePatientV1Service(baseURL: testBaseURL, transport: spy).exams(patientId: "P001")
        guard case .parseError = result else { return XCTFail("應為解析錯誤") }
    }

    func testEmptyBodyIsParseError() async {
        let result = await RemotePatientV1Service(baseURL: testBaseURL, transport: SpyTransport(status: 200, data: Data())).exams(patientId: "P001")
        XCTAssertEqual(result.errorText, "伺服器回應內容為空")
    }

    func testPatientIdValidation() {
        XCTAssertEqual(PatientIDValidator.validate("   "), "請輸入 Patient ID")
        XCTAssertEqual(PatientIDValidator.validate(String(repeating: "A", count: 21)), "Patient ID 最多 20 字元")
        XCTAssertNil(PatientIDValidator.validate(" P001 "))
        XCTAssertNil(PatientIDValidator.validate(String(repeating: "A", count: 20)))
    }
}

final class APIConfigTests: XCTestCase {
    private func makeDefaults() -> UserDefaults {
        let name = "HealthCheckCoreTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        defaults.removePersistentDomain(forName: name)
        return defaults
    }

    func testNormalize() {
        XCTAssertEqual(APIConfig.normalize("http://192.168.1.23:8080"), "http://192.168.1.23:8080/")
        XCTAssertEqual(APIConfig.normalize("  HTTPS://example.test/ctx  "), "https://example.test/ctx/")
        XCTAssertEqual(APIConfig.normalize("http://host/ctx/"), "http://host/ctx/")
        XCTAssertNil(APIConfig.normalize("192.168.1.23:8080"))
        XCTAssertNil(APIConfig.normalize("ftp://host/"))
        XCTAssertNil(APIConfig.normalize("http://"))
        XCTAssertNil(APIConfig.normalize("http://user:pass@host/"))
        XCTAssertNil(APIConfig.normalize("http://host/?a=1"))
        XCTAssertNil(APIConfig.normalize("http://host/#x"))
        XCTAssertNil(APIConfig.normalize(""))
    }

    func testSetAndReset() {
        let config = APIConfig(defaults: makeDefaults(), defaultBaseURL: "http://default.test:8080")
        XCTAssertEqual(config.baseURLString, "http://default.test:8080/")
        XCTAssertNil(config.setBaseURL("not a url"))
        XCTAssertEqual(config.baseURLString, "http://default.test:8080/")
        XCTAssertEqual(config.setBaseURL("http://10.0.0.5:8080"), "http://10.0.0.5:8080/")
        XCTAssertEqual(config.baseURLString, "http://10.0.0.5:8080/")
        config.resetBaseURL()
        XCTAssertEqual(config.baseURLString, "http://default.test:8080/")
    }

    func testInvalidDefaultFallsBack() {
        let config = APIConfig(defaults: makeDefaults(), defaultBaseURL: "nonsense")
        XCTAssertEqual(config.baseURLString, APIConfig.fallbackBaseURL)
    }
}
