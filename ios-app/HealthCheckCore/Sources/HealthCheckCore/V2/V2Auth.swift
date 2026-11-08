/// 提供呼叫 V2 API 用的 Authorization 標頭值。
///
/// 目前 main 沒有經核定、可在 iOS 實機安全使用的認證方式
/// （後端文件：不可把本機 HTTP Basic 套到實機；不要把測試 resolver 擴張為正式登入），
/// 所以正式版只提供 `NoTrustedV2Auth`，回傳 nil 代表「不要連線」。
/// 日後核定（例如 HTTPS＋使用者權杖）後新增實作即可，不需要改畫面。
/// 憑證不得寫入 UserDefaults 明文、Info.plist、程式碼、log 或 Git。
public protocol V2AuthProvider: Sendable {
    func authorizationHeader() -> String?
}

/// 沒有可信認證：所有受保護的 V2 請求都會在送出前被拒絕。
public struct NoTrustedV2Auth: V2AuthProvider {
    public init() {}

    public func authorizationHeader() -> String? { nil }
}
