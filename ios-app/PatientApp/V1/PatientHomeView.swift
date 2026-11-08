import SwiftUI
import HealthCheckCore

/// 首頁：輸入 Patient ID 查詢 V1 正式進度；Debug Build 另有 V2 Demo 入口。
struct PatientHomeView: View {
    @Environment(ServerSettings.self) private var settings
    let onQuery: (String) -> Void
    let onOpenDemo: (() -> Void)?

    @State private var patientId = ""
    @State private var validationMessage: String?
    @State private var showSettings = false
    @FocusState private var fieldFocused: Bool

    var body: some View {
        Form {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    Image(systemName: "stethoscope.circle.fill")
                        .font(.system(size: 44))
                        .foregroundStyle(HCTheme.primary)
                        .accessibilityHidden(true)
                    Text("健檢現場流程助手")
                        .font(.title2.bold())
                    Text("查詢我的健檢進度、檢查清單與下一站建議。")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 6)
            }

            Section {
                TextField("Patient ID，例如 P001", text: $patientId)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                    .focused($fieldFocused)
                    .onSubmit(submit)
                    .onChange(of: patientId) { validationMessage = nil }
                    .accessibilityIdentifier("patientIdField")
                if let validationMessage {
                    Label(validationMessage, systemImage: "exclamationmark.circle")
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
                Button(action: submit) {
                    Label("查詢", systemImage: "magnifyingglass")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .disabled(patientId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                .accessibilityIdentifier("queryButton")
            } header: {
                Label("正式查詢（V1）", systemImage: "checkmark.seal")
            } footer: {
                Text("連線伺服器：\(settings.baseURL)")
            }

            if let onOpenDemo {
                Section {
                    Button(action: onOpenDemo) {
                        Label("開啟 V2 Demo（模擬資料）", systemImage: "testtube.2")
                    }
                    .accessibilityIdentifier("openDemoButton")
                } header: {
                    Text("V2 Demo（Debug 限定）")
                } footer: {
                    Text("Demo 使用虛構資料，不會呼叫正式 V2 API；Release 版不包含此功能。")
                }
            }
        }
        .navigationTitle("健檢助手")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    showSettings = true
                } label: {
                    Label("伺服器設定", systemImage: "server.rack")
                }
            }
        }
        .sheet(isPresented: $showSettings) {
            ServerSettingsView()
        }
    }

    private func submit() {
        if let message = PatientIDValidator.validate(patientId) {
            validationMessage = message
            return
        }
        fieldFocused = false
        onQuery(patientId.trimmingCharacters(in: .whitespacesAndNewlines))
    }
}
