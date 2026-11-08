#if DEBUG && canImport(SwiftUI)
import SwiftUI

/// Demo 模式提示（Patient／Staff 共用，Debug 限定）。
public struct HCDemoBanner: View {
    public static let patientLines = [
        "非 Oracle 真實資料，也不會呼叫正式 V2 API；資料只存在 App 記憶體。",
        "標示「暫定」的規則與欄位尚未獲後端核定，不是最終 API 契約。",
    ]
    public static let staffLines = [
        "非 Oracle 真實資料，也不會呼叫正式 V2 API；操作只改變 App 記憶體中的資料，重新開啟即重設。",
        "標示「暫定」的規則與欄位尚未獲後端核定，不是最終 API 契約。V1 的 QR 掃描與 WS1／WS2 流程不受影響。",
    ]

    private let lines: [String]

    public init(lines: [String] = HCDemoBanner.patientLines) {
        self.lines = lines
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Label("Demo／模擬資料", systemImage: "testtube.2")
                .font(.headline)
            ForEach(lines, id: \.self) { Text($0) }
        }
        .font(.footnote)
        .foregroundStyle(HCTheme.demoText)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("demoBanner")
    }
}
#endif
