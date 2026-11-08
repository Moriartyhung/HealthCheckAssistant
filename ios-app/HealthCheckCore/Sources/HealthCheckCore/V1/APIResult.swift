import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// V1 API 呼叫結果（對應 Android `ApiResult`）。HTTP 錯誤會解析 ApiErrorResponse { message }。
public enum APIResult<Value: Sendable>: Sendable {
    case success(Value)
    case httpError(code: Int, message: String)
    case networkError(String)
    case parseError(String)

    public var value: Value? {
        if case .success(let value) = self { return value }
        return nil
    }

    /// 畫面顯示用的錯誤文字；成功時為空字串。
    public var errorText: String {
        switch self {
        case .success: return ""
        case .httpError(let code, let message): return "\(message)（HTTP \(code)）"
        case .networkError(let message): return message
        case .parseError(let message): return message
        }
    }
}

enum V1Call {
    static func perform<T: Decodable & Sendable>(
        _ request: URLRequest,
        transport: HTTPTransport,
        defaultMessages: [Int: String]
    ) async -> APIResult<T> {
        let response: HTTPResponse
        do {
            response = try await transport.send(request)
        } catch let error as URLError {
            return .networkError(networkMessage(error))
        } catch is CancellationError {
            return .networkError("已取消查詢")
        } catch {
            return .networkError("網路錯誤：\(error.localizedDescription)")
        }

        guard (200..<300).contains(response.status) else {
            let serverMessage = (try? JSONDecoder().decode(ApiErrorResponse.self, from: response.data))?.message
            let message = serverMessage.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : $0 }
                ?? defaultMessages[response.status]
                ?? defaultHTTPMessage(response.status)
            return .httpError(code: response.status, message: message)
        }
        guard !response.data.isEmpty else {
            return .parseError("伺服器回應內容為空")
        }
        do {
            return .success(try JSONDecoder().decode(T.self, from: response.data))
        } catch {
            return .parseError("伺服器回應格式無法解析")
        }
    }

    static func networkMessage(_ error: URLError) -> String {
        switch error.code {
        case .cannotFindHost, .dnsLookupFailed:
            return "無法連線到伺服器（找不到主機），請確認伺服器設定"
        case .cannotConnectToHost, .networkConnectionLost:
            return "無法連線到伺服器，請確認 Backend 已啟動且位址正確"
        case .timedOut:
            return "連線逾時，請確認手機與 Backend 在同一網路"
        case .notConnectedToInternet:
            return "目前沒有網路連線，請確認網路後重試"
        case .appTransportSecurityRequiresSecureConnection:
            return "此版本只允許 HTTPS 連線（Release 不允許 HTTP），請確認伺服器設定"
        case .cancelled:
            return "已取消查詢"
        default:
            return "網路錯誤：\(error.localizedDescription)"
        }
    }

    static func defaultHTTPMessage(_ code: Int) -> String {
        switch code {
        case 400: return "請求參數不正確"
        case 404: return "找不到資料"
        case 409: return "資料狀態衝突"
        case 500...599: return "服務暫時無法使用"
        default: return "伺服器錯誤"
        }
    }
}
