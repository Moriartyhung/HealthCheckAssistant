#if os(iOS)
import SwiftUI

/// 伺服器設定畫面（對應 Android ServerSettingsDialog）。Patient／Staff 共用。
/// 需要在 environment 提供 `HCServerSettings`。
public struct HCServerSettingsView: View {
    @Environment(HCServerSettings.self) private var settings
    @Environment(\.dismiss) private var dismiss
    @State private var draft = ""
    @State private var error: String?

    public init() {}

    public var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("http://192.168.1.23:8080/", text: $draft)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .textContentType(.URL)
                    if let error {
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                } header: {
                    Text("Backend Base URL")
                } footer: {
                    Text("Backend 在另一台電腦時請輸入該電腦的區網 IP；Simulator 與 Backend 在同一台 Mac 時可用 http://localhost:8080/。")
                }

                Section("目前與預設") {
                    LabeledContent("目前使用", value: settings.baseURL)
                    LabeledContent("預設值", value: settings.defaultBaseURL)
                    Button("還原預設", role: .destructive) {
                        settings.reset()
                        draft = settings.baseURL
                        error = nil
                    }
                }

                Section {
                    Label(HealthCheckBuild.isDebug ? "Debug 版允許 HTTP 連線（僅供開發測試）。" : "此版本只允許 HTTPS 連線。",
                          systemImage: "lock.shield")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("伺服器設定")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") {
                        if let message = settings.update(draft) {
                            error = message
                        } else {
                            dismiss()
                        }
                    }
                }
            }
            .onAppear { draft = settings.baseURL }
        }
    }
}
#endif
