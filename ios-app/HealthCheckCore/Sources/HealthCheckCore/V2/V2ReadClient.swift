import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// main 已實作的 V2 唯讀端點。只負責組請求與轉換錯誤；是否允許連線由 Repository 依可信認證決定。
struct V2ReadClient: Sendable {
    let baseURL: URL
    let transport: HTTPTransport

    /// 已實作 S01：GET /api/v2/sessions
    func listSessions(authorization: String, page: Int = 0, size: Int = 20) async throws -> V2SessionPage {
        try await get("api/v2/sessions", query: try pageQuery(page, size), authorization: authorization)
    }

    /// 已實作 S02：GET /api/v2/sessions/{sessionId}
    func getSession(authorization: String, sessionId: String) async throws -> V2Session {
        try requireID(sessionId)
        return try await get("api/v2/sessions/\(sessionId)", authorization: authorization)
    }

    /// 已實作 A03：GET /api/v2/rulesets/{versionCode}/exam-definitions
    func examDefinitions(authorization: String, versionCode: String) async throws -> V2Collection<V2ExamDefinition> {
        try await get("api/v2/rulesets/\(Endpoint.segment(versionCode))/exam-definitions", authorization: authorization)
    }

    /// 已實作：GET /api/v2/rulesets/{versionCode}/checkpoints
    func checkpoints(authorization: String, versionCode: String) async throws -> V2Collection<V2CheckpointResponse> {
        try await get("api/v2/rulesets/\(Endpoint.segment(versionCode))/checkpoints", authorization: authorization)
    }

    /// 已實作：GET /api/v2/rulesets/{versionCode}/offerings
    func offerings(authorization: String, versionCode: String) async throws -> V2Collection<V2OfferingResponse> {
        try await get("api/v2/rulesets/\(Endpoint.segment(versionCode))/offerings", authorization: authorization)
    }

    /// 已實作 02F-2：GET /api/v2/sessions/{sessionId}/visits（只接受 page、size）
    func listVisits(authorization: String, sessionId: String, page: Int = 0, size: Int = 20) async throws -> V2VisitList {
        try requireID(sessionId)
        let result: V2VisitList = try await get("api/v2/sessions/\(sessionId)/visits", query: try pageQuery(page, size), authorization: authorization)
        try V2Pagination.visits(result, sessionId: sessionId, page: page, size: size)
        return result
    }

    /// 已實作 02F-2：GET /api/v2/visits/{visitId}/tasks（只接受 page、size）
    func listTasks(authorization: String, visitId: String, page: Int = 0, size: Int = 20) async throws -> V2TaskList {
        try requireID(visitId)
        let result: V2TaskList = try await get("api/v2/visits/\(visitId)/tasks", query: try pageQuery(page, size), authorization: authorization)
        try V2Pagination.tasks(result, visitId: visitId, page: page, size: size)
        return result
    }

    private func pageQuery(_ page: Int, _ size: Int) throws -> [URLQueryItem] {
        try V2Pagination.requireRequest(page: page, size: size)
        return [URLQueryItem(name: "page", value: String(page)), URLQueryItem(name: "size", value: String(size))]
    }

    /// 契約：ID 必須是 1～19 位正十進位字串，否則不送請求。
    private func requireID(_ id: String) throws {
        guard V2ID.isValid(id) else { throw V2Error.invalid }
    }

    private func get<T: Decodable>(_ path: String, query: [URLQueryItem] = [], authorization: String) async throws -> T {
        guard let url = Endpoint.url(base: baseURL, path: path, query: query) else { throw V2Error.invalid }
        let response: HTTPResponse
        do {
            response = try await transport.send(Endpoint.get(url, authorization: authorization))
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as URLError where error.code == .cancelled {
            throw CancellationError()
        } catch {
            throw V2Error.offline
        }
        guard (200..<300).contains(response.status) else {
            throw V2Error.fromStatus(response.status, code: V2Error.parseCode(response.data))
        }
        do {
            return try JSONDecoder().decode(T.self, from: response.data)
        } catch {
            throw V2Error.server(status: response.status)
        }
    }
}
