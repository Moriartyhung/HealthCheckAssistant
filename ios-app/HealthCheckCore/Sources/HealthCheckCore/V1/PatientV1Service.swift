import Foundation

/// 受檢者 V1 查詢（GET /api/patients/{patientId}/exams、/next）。
public protocol PatientV1Service: Sendable {
    func exams(patientId: String) async -> APIResult<PatientProgressResponse>
    func next(patientId: String) async -> APIResult<NextExamResponse>
}

/// Patient ID 驗證：依 openapi.json，patientId maxLength 20。
public enum PatientIDValidator {
    public static let maxLength = 20

    /// 回傳錯誤訊息；nil 表示通過。
    public static func validate(_ raw: String) -> String? {
        let id = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if id.isEmpty { return "請輸入 Patient ID" }
        if id.count > maxLength { return "Patient ID 最多 \(maxLength) 字元" }
        return nil
    }
}

/// 正式 V1 實作（URLSession）。失敗只回傳錯誤，不會改用任何 Demo 資料。
public struct RemotePatientV1Service: PatientV1Service {
    public let baseURL: URL
    private let transport: HTTPTransport

    /// 依 openapi.json 各 endpoint 的 response description；後端沒有回 message 時使用。
    private static let messages = [400: "參數不正確", 404: "找不到受檢者", 500: "服務暫時無法使用"]

    public init(baseURL: URL, transport: HTTPTransport = URLSessionTransport()) {
        self.baseURL = baseURL
        self.transport = transport
    }

    public func exams(patientId: String) async -> APIResult<PatientProgressResponse> {
        await get("api/patients/\(Endpoint.segment(patientId))/exams")
    }

    public func next(patientId: String) async -> APIResult<NextExamResponse> {
        await get("api/patients/\(Endpoint.segment(patientId))/next")
    }

    private func get<T: Decodable & Sendable>(_ path: String) async -> APIResult<T> {
        guard let url = Endpoint.url(base: baseURL, path: path) else {
            return .networkError("伺服器位址無效，請確認伺服器設定")
        }
        return await V1Call.perform(Endpoint.get(url), transport: transport, defaultMessages: Self.messages)
    }
}
