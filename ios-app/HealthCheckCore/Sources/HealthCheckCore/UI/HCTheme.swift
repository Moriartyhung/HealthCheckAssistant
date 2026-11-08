#if canImport(SwiftUI)
import SwiftUI

/// 與 Android Theme.kt 相同的配色。
public enum HCTheme {
    /// primary #1565C0
    public static let primary = Color(red: 0x15 / 255, green: 0x65 / 255, blue: 0xC0 / 255)
    /// secondary #00897B
    public static let secondary = Color(red: 0x00 / 255, green: 0x89 / 255, blue: 0x7B / 255)
    /// SuccessGreen #2E7D32
    public static let success = Color(red: 0x2E / 255, green: 0x7D / 255, blue: 0x32 / 255)
    /// WarningOrange #E65100
    public static let warning = Color(red: 0xE6 / 255, green: 0x51 / 255, blue: 0x00 / 255)
    /// Demo 提示底色與文字色
    public static let demoBackground = Color(red: 1.0, green: 0.93, blue: 0.80)
    public static let demoText = Color(red: 0.48, green: 0.27, blue: 0.0)

    public static func taskColor(_ status: String) -> Color {
        switch status {
        case "COMPLETED": return success
        case "IN_PROGRESS", "QUEUED": return primary
        default: return .primary
        }
    }
}
#endif
