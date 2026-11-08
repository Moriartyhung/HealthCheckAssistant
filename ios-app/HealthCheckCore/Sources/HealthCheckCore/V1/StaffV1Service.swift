import Foundation

/// 工作人員 V1：WS1 進站資格（POST /api/ws1/check）與 WS2 完成檢查（POST /api/ws2/complete）。
public protocol StaffV1Service: Sendable {
    func ws1Check(patientId: String, stationId: String) async -> APIResult<Ws1CheckResponse>
    func ws2Complete(code1: String) async -> APIResult<Ws2CompleteResponse>
}

/// 正式 V1 實作（URLSession）。失敗只回傳錯誤，不會改用任何 Demo 資料。
public struct RemoteStaffV1Service: StaffV1Service {
    public let baseURL: URL
    private let transport: HTTPTransport

    /// 預設訊息取自 openapi.json 各 response description（與 Android StaffRepository 相同）。
    static let ws1Messages = [400: "請求格式不正確", 404: "找不到受檢者或站點", 500: "伺服器處理失敗"]
    static let ws2Messages = [400: "請提供 code1", 404: "無效的確認碼", 409: "確認碼已使用或此檢查已完成", 500: "服務暫時無法使用"]

    public init(baseURL: URL, transport: HTTPTransport = URLSessionTransport()) {
        self.baseURL = baseURL
        self.transport = transport
    }

    public func ws1Check(patientId: String, stationId: String) async -> APIResult<Ws1CheckResponse> {
        await post("api/ws1/check", body: Ws1CheckRequest(patientId: patientId, stationId: stationId), messages: Self.ws1Messages)
    }

    public func ws2Complete(code1: String) async -> APIResult<Ws2CompleteResponse> {
        await post("api/ws2/complete", body: Ws2CompleteRequest(code1: code1), messages: Self.ws2Messages)
    }

    private func post<Body: Encodable, T: Decodable & Sendable>(_ path: String, body: Body, messages: [Int: String]) async -> APIResult<T> {
        guard let url = Endpoint.url(base: baseURL, path: path) else {
            return .networkError("伺服器位址無效，請確認伺服器設定")
        }
        guard let data = try? JSONEncoder().encode(body) else {
            return .parseError("無法建立請求內容")
        }
        return await V1Call.perform(Endpoint.postJSON(url, body: data), transport: transport, defaultMessages: messages)
    }
}
