import Foundation
import Observation

/// 伺服器設定（包裝 APIConfig，讓畫面能觀察 Base URL 變更）。Patient／Staff 共用。
@MainActor
@Observable
public final class HCServerSettings {
    @ObservationIgnored private let config: APIConfig
    public private(set) var baseURL: String

    public init(config: APIConfig = APIConfig()) {
        self.config = config
        self.baseURL = config.baseURLString
    }

    public var defaultBaseURL: String { config.defaultBaseURL }
    public var url: URL { config.baseURL }

    /// 回傳錯誤訊息；nil 表示已儲存。
    public func update(_ raw: String) -> String? {
        guard let normalized = config.setBaseURL(raw) else {
            return "網址格式錯誤，請輸入包含有效主機的 http:// 或 https:// 網址"
        }
        baseURL = normalized
        return nil
    }

    public func reset() {
        config.resetBaseURL()
        baseURL = config.baseURLString
    }
}
