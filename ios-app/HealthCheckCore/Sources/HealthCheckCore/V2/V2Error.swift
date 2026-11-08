import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// V2 統一錯誤（與 Web 的 V2ApiError、Android 的 V2Error 對應）。畫面只顯示 title／userMessage，不顯示後端原始內容。
public enum V2Error: Error, Equatable, Sendable {
    /// iOS 尚無經核定的可信認證（不可沿用本機 HTTP Basic），正式 API 不啟用。
    case authUnavailable
    /// 規劃中、後端尚未實作的端點；不送請求、不假裝成功。
    case notImplemented(endpoint: String)
    case invalid
    case unauthenticated
    case forbidden
    case notFound
    case conflict(code: String?)
    case unprocessable(code: String?)
    case server(status: Int)
    case offline

    public var title: String {
        switch self {
        case .authUnavailable: return "正式 API 未啟用"
        case .notImplemented: return "API 尚未提供"
        case .invalid: return "輸入錯誤"
        case .unauthenticated: return "尚未認證"
        case .forbidden: return "權限不足"
        case .notFound: return "找不到資料"
        case .conflict: return "資料衝突"
        case .unprocessable: return "資料不符合條件"
        case .server: return "伺服器錯誤"
        case .offline: return "網路離線"
        }
    }

    public var userMessage: String {
        switch self {
        case .authUnavailable:
            return "iOS 尚無經核定的 V2 認證方式（不可使用本機 HTTP Basic、共用帳密或固定 Token），正式 API 暫不連線。"
        case .notImplemented(let endpoint):
            return "後端尚未提供此 API（\(endpoint)），目前不開放。"
        case .invalid:
            return "輸入格式不正確，請檢查後再試。"
        case .unauthenticated:
            return "尚未登入或認證已失效，請重新登入。"
        case .forbidden:
            return "目前帳號沒有執行此操作的權限。"
        case .notFound:
            return "找不到指定的資料，可能已被刪除或識別碼錯誤。"
        case .conflict:
            return "資料已被其他人更新或目前狀態不允許此操作，請重新整理後再試。"
        case .unprocessable:
            return "資料不完整或不符合目前的業務條件，請檢查後再送出。"
        case .server:
            return "V2 服務暫時無法使用，請稍後再試。"
        case .offline:
            return "無法連線到伺服器，請確認網路連線後重試。"
        }
    }

    /// 是否適合顯示「重試」按鈕（網路或伺服器暫時性錯誤）。
    public var isRetryable: Bool {
        switch self {
        case .offline, .server: return true
        default: return false
        }
    }

    public static func fromStatus(_ status: Int, code: String? = nil) -> V2Error {
        switch status {
        case 400: return .invalid
        case 401: return .unauthenticated
        case 403: return .forbidden
        case 404: return .notFound
        case 409: return .conflict(code: code)
        case 422: return .unprocessable(code: code)
        default: return .server(status: status)
        }
    }

    public static func from(_ error: Error) -> V2Error {
        if let v2 = error as? V2Error { return v2 }
        if error is URLError { return .offline }
        return .server(status: -1)
    }

    /// 只取 V2ErrorResponse.code，且必須符合 [A-Z0-9_]{1,64}；不保留後端原始訊息。
    static func parseCode(_ data: Data) -> String? {
        guard let code = (try? JSONDecoder().decode(V2ErrorResponse.self, from: data))?.code,
              code.range(of: "^[A-Z0-9_]{1,64}$", options: .regularExpression) != nil
        else { return nil }
        return code
    }
}

extension V2Error: LocalizedError {
    public var errorDescription: String? { userMessage }
}
