import SwiftUI
import HealthCheckCore

/// 工作人員首頁：受檢者／檢查站輸入或掃描 → WS1 檢查資格 → WS2 確認完成（對應 Android StaffHomeScreen＋CheckResultScreen）。
struct StaffHomeView: View {
    @Environment(HCServerSettings.self) private var settings
    let controller: StaffV1Controller
    let demoAvailable: Bool

    @State private var showSettings = false
    @FocusState private var focusedField: ScanTarget?

    var body: some View {
        Form {
            Section {
                HStack(spacing: 14) {
                    Image(systemName: "cross.case.circle.fill")
                        .font(.system(size: 40))
                        .foregroundStyle(HCTheme.secondary)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("健檢站點（工作人員）")
                            .font(.headline)
                        Text("掃描或輸入受檢者與檢查站，確認檢查資格並回報完成。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 4)
            }

            Section {
                IDInputRow(
                    target: .patient,
                    placeholder: "Patient ID，例如 P001",
                    text: Binding(get: { controller.patientId }, set: { controller.setPatientId($0) }),
                    error: controller.patientIdError,
                    disabled: controller.busy,
                    focusedField: $focusedField,
                    onScan: { controller.startScan(.patient) }
                )
                IDInputRow(
                    target: .station,
                    placeholder: "Station ID，例如 S002",
                    text: Binding(get: { controller.stationId }, set: { controller.setStationId($0) }),
                    error: controller.stationIdError,
                    disabled: controller.busy,
                    focusedField: $focusedField,
                    onScan: { controller.startScan(.station) }
                )
                Button {
                    focusedField = nil
                    controller.checkEligibility()
                } label: {
                    Label("檢查資格", systemImage: "checkmark.shield")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .disabled(controller.busy)
                .accessibilityIdentifier("checkEligibilityButton")
            } header: {
                Label("正式功能（V1）", systemImage: "checkmark.seal")
            } footer: {
                Text("連線伺服器：\(settings.baseURL)")
            }

            StaffResultSections(controller: controller)

            if controller.hasResult {
                Section {
                    Button(role: .destructive) {
                        controller.resetAll()
                    } label: {
                        Label("下一位受檢者（清除）", systemImage: "arrow.counterclockwise")
                            .frame(maxWidth: .infinity)
                    }
                    .disabled(controller.busy)
                    .accessibilityIdentifier("resetButton")
                }
            }

            #if DEBUG
            if demoAvailable {
                Section {
                    NavigationLink(value: StaffRoute.demo) {
                        Label("V2 站點 Demo（模擬資料）", systemImage: "testtube.2")
                    }
                    .disabled(controller.busy)
                    .accessibilityIdentifier("openDemoButton")
                } header: {
                    Text("V2 Demo（Debug 限定）")
                } footer: {
                    Text("Demo 使用虛構資料，不會呼叫正式 V2 API；Release 版不包含此功能。")
                }
            }
            #endif

            Section("V2 正式功能") {
                Label {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(V2Error.authUnavailable.title)
                            .font(.subheadline.weight(.semibold))
                        Text(V2Error.authUnavailable.userMessage)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                } icon: {
                    Image(systemName: "lock.fill")
                        .foregroundStyle(.secondary)
                }
                HStack {
                    Text("報到、排入站點、開始／完成／中止等 V2 寫入")
                        .font(.footnote)
                    Spacer()
                    Text("尚未開放")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.secondary.opacity(0.12), in: Capsule())
                }
                .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("健檢站點")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    showSettings = true
                } label: {
                    Label("伺服器設定", systemImage: "server.rack")
                }
                .disabled(controller.busy)
            }
        }
        .sheet(isPresented: $showSettings) {
            HCServerSettingsView()
        }
        .sheet(item: Binding(get: { controller.scanTarget }, set: { if $0 == nil { controller.cancelScan() } })) { target in
            ScannerSheet(
                target: target,
                message: controller.scanMessage,
                onScanned: { controller.acceptScan($0) },
                onMessage: { controller.reportScanMessage($0) },
                onCancel: { controller.cancelScan() }
            )
        }
    }
}

private struct IDInputRow: View {
    let target: ScanTarget
    let placeholder: String
    @Binding var text: String
    let error: String?
    let disabled: Bool
    var focusedField: FocusState<ScanTarget?>.Binding
    let onScan: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                TextField(placeholder, text: $text)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .submitLabel(.next)
                    .focused(focusedField, equals: target)
                    .disabled(disabled)
                    .accessibilityIdentifier(target == .patient ? "patientIdField" : "stationIdField")
                Button(action: onScan) {
                    Image(systemName: "qrcode.viewfinder")
                        .font(.title3)
                }
                .buttonStyle(.bordered)
                .disabled(disabled)
                .accessibilityLabel(target == .patient ? "掃描受檢者" : "掃描檢查站")
                .accessibilityIdentifier(target == .patient ? "scanPatientButton" : "scanStationButton")
            }
            if let error {
                Label(error, systemImage: "exclamationmark.circle")
                    .font(.footnote)
                    .foregroundStyle(.red)
            }
        }
    }
}
