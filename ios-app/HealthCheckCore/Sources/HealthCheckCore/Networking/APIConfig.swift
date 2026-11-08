import Foundation

/// Backend Base URL 的唯一管理點（對應 Android `ApiConfig`）。
///
/// - 預設值來自 App Info.plist 的 `HCDefaultBaseURL`（ios-app/Config/*-Info.plist）。
/// - App 內「伺服器設定」可在執行期覆寫，存於 UserDefaults，不必重新 Build。
/// - 不要在其他檔案寫死任何 IP / localhost。
public final class APIConfig: @unchecked Sendable {
    public static let defaultsKey = "api_config.base_url"
    public static let infoPlistKey = "HCDefaultBaseURL"
    public static let fallbackBaseURL = "http://192.168.0.100:8080/"

    private let defaults: UserDefaults
    public let defaultBaseURL: String

    public init(defaults: UserDefaults = .standard, bundle: Bundle = .main) {
        self.defaults = defaults
        let raw = bundle.object(forInfoDictionaryKey: Self.infoPlistKey) as? String
        self.defaultBaseURL = raw.flatMap(Self.normalize) ?? Self.fallbackBaseURL
    }

    public init(defaults: UserDefaults, defaultBaseURL: String) {
        self.defaults = defaults
        self.defaultBaseURL = Self.normalize(defaultBaseURL) ?? Self.fallbackBaseURL
    }

    /// 目前使用的 Base URL（一定以 "/" 結尾）。
    public var baseURLString: String {
        defaults.string(forKey: Self.defaultsKey).flatMap(Self.normalize) ?? defaultBaseURL
    }

    public var baseURL: URL {
        URL(string: baseURLString) ?? URL(string: Self.fallbackBaseURL)!
    }

    /// 儲存新的 Base URL；格式不合法回傳 nil 且不變更設定。
    @discardableResult
    public func setBaseURL(_ raw: String) -> String? {
        guard let normalized = Self.normalize(raw) else { return nil }
        defaults.set(normalized, forKey: Self.defaultsKey)
        return normalized
    }

    public func resetBaseURL() {
        defaults.removeObject(forKey: Self.defaultsKey)
    }

    /// 回傳 nil 表示格式不合法。只接受 http/https、必須有主機；不接受登入資訊、query 或 fragment。
    public static func normalize(_ raw: String) -> String? {
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard value.range(of: "^https?://", options: [.regularExpression, .caseInsensitive]) != nil,
              var components = URLComponents(string: value),
              let host = components.host, !host.isEmpty,
              components.user == nil, components.password == nil,
              components.query == nil, components.fragment == nil
        else { return nil }
        components.scheme = components.scheme?.lowercased()
        if !components.path.hasSuffix("/") {
            components.path += "/"
        }
        return components.string
    }
}
