import Foundation
import XCTest
@testable import HealthCheckCore
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

enum Fixture {
    static func data(_ name: String) throws -> Data {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json", subdirectory: "Fixtures"),
            "找不到 Fixture \(name).json"
        )
        return try Data(contentsOf: url)
    }

    static func decode<T: Decodable>(_ type: T.Type, _ name: String) throws -> T {
        try JSONDecoder().decode(T.self, from: data(name))
    }
}

/// 記錄所有請求的假傳輸層；用來證明「沒有可信認證時完全不送請求」。
final class SpyTransport: HTTPTransport, @unchecked Sendable {
    private let lock = NSLock()
    private var recorded: [URLRequest] = []
    private let handler: @Sendable (URLRequest) throws -> HTTPResponse

    init(handler: @escaping @Sendable (URLRequest) throws -> HTTPResponse) {
        self.handler = handler
    }

    convenience init(status: Int, data: Data) {
        self.init { _ in HTTPResponse(status: status, data: data) }
    }

    func send(_ request: URLRequest) async throws -> HTTPResponse {
        lock.withLock { recorded.append(request) }
        return try handler(request)
    }

    var requests: [URLRequest] { lock.withLock { recorded } }
}

final class CallCounter: @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0

    func increment() { lock.withLock { count += 1 } }
    var value: Int { lock.withLock { count } }
}

/// 單元測試專用的假授權；只存在於測試 Target，不是正式帳密或 Token。
struct UnitTestOnlyAuth: V2AuthProvider {
    func authorizationHeader() -> String? { "UnitTestOnly not-a-real-credential" }
}

let testBaseURL = URL(string: "http://unit-test.invalid/ctx/")!
