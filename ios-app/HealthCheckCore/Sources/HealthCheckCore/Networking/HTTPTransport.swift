import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// 一次 HTTP 回應（狀態碼＋原始內容）。
public struct HTTPResponse: Sendable {
    public let status: Int
    public let data: Data

    public init(status: Int, data: Data) {
        self.status = status
        self.data = data
    }
}

/// HTTP 傳輸層抽象，方便單元測試替換。
public protocol HTTPTransport: Sendable {
    func send(_ request: URLRequest) async throws -> HTTPResponse
}

/// URLSession 實作。使用 ephemeral 設定、不使用快取（V2 契約要求 no-store，個資不留在裝置快取）。
/// 不記錄任何 request／response log，避免把 Authorization 或個資寫進系統 log。
public struct URLSessionTransport: HTTPTransport {
    private let session: URLSession

    public init(timeout: TimeInterval = 15) {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = timeout
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.urlCache = nil
        session = URLSession(configuration: configuration)
    }

    public func send(_ request: URLRequest) async throws -> HTTPResponse {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw URLError(.badServerResponse)
        }
        return HTTPResponse(status: http.statusCode, data: data)
    }
}

/// 組合 API 網址。路徑不加前導 "/"，讓 Base URL 可以含 context path（與 Android Retrofit 相同）。
enum Endpoint {
    private static let segmentAllowed: CharacterSet = {
        var set = CharacterSet.urlPathAllowed
        set.remove(charactersIn: "/;?#")
        return set
    }()

    /// 把單一路徑片段做百分比編碼，避免使用者輸入改變 API 路徑。
    static func segment(_ value: String) -> String {
        value.addingPercentEncoding(withAllowedCharacters: segmentAllowed) ?? value
    }

    static func url(base: URL, path: String, query: [URLQueryItem] = []) -> URL? {
        guard let resolved = URL(string: path, relativeTo: base)?.absoluteURL else { return nil }
        guard !query.isEmpty else { return resolved }
        var components = URLComponents(url: resolved, resolvingAgainstBaseURL: false)
        components?.queryItems = query
        return components?.url
    }

    static func get(_ url: URL, authorization: String? = nil) -> URLRequest {
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let authorization {
            request.setValue(authorization, forHTTPHeaderField: "Authorization")
        }
        return request
    }

    /// JSON POST（V1 WS1／WS2）。
    static func postJSON(_ url: URL, body: Data) -> URLRequest {
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.httpBody = body
        return request
    }
}
