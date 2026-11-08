import SwiftUI
import HealthCheckCore

/// WS1／WS2 結果區塊（對應 Android CheckResultScreen）。
struct StaffResultSections: View {
    let controller: StaffV1Controller

    var body: some View {
        switch controller.ws1 {
        case .idle:
            EmptyView()
        case .loading:
            Section { LoadingRow(text: "檢查資格中…") }
        case .error(let message):
            Section {
                ResultCard(title: "無法完成資格檢查", detail: message, systemImage: "xmark.octagon.fill", tint: .red)
            }
            .listRowBackground(Color.red.opacity(0.08))
        case .result(let patientId, let stationId, let response):
            Ws1ResultSection(patientId: patientId, stationId: stationId, response: response, controller: controller)
        }

        switch controller.ws2 {
        case .idle:
            EmptyView()
        case .loading:
            Section { LoadingRow(text: "送出完成中…") }
        case .result(let response):
            let ok = response.success == true
            Section {
                ResultCard(
                    title: ok ? "檢查完成" : "未完成",
                    detail: response.message ?? (ok ? "檢查完成狀態已更新" : "Backend 回傳 success=false"),
                    systemImage: ok ? "checkmark.circle.fill" : "exclamationmark.triangle.fill",
                    tint: ok ? HCTheme.success : .red
                )
            }
            .listRowBackground(ok ? HCTheme.success.opacity(0.12) : Color.red.opacity(0.08))
        case .error(let code, let message):
            Section {
                ResultCard(title: StaffLabels.ws2ErrorTitle(code), detail: message, systemImage: "xmark.octagon.fill", tint: .red)
            }
            .listRowBackground(Color.red.opacity(0.08))
        }
    }
}

private struct Ws1ResultSection: View {
    let patientId: String
    let stationId: String
    let response: Ws1CheckResponse
    let controller: StaffV1Controller

    private var allowed: Bool { response.allowed == true }

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: 6) {
                Label(allowed ? "可進行檢查" : "目前不可進行此檢查",
                      systemImage: allowed ? "checkmark.circle.fill" : "xmark.circle.fill")
                    .font(.title3.bold())
                    .foregroundStyle(allowed ? HCTheme.success : HCTheme.warning)
                    .accessibilityIdentifier("ws1ResultTitle")
                Text("Patient：\(patientId)　Station：\(stationId)")
                    .font(.subheadline)
                if let message = response.message {
                    Text(message)
                        .font(.headline)
                }
                if response.examName != nil || response.examId != nil {
                    Text("檢查項目：\(response.examName ?? "-")（\(response.examId ?? "-")）")
                }
            }
            .padding(.vertical, 4)

            let remaining = response.remainingExams ?? []
            if !remaining.isEmpty {
                VStack(alignment: .leading, spacing: 2) {
                    Text("尚未完成的項目：")
                        .font(.subheadline.weight(.semibold))
                    ForEach(Array(remaining.enumerated()), id: \.offset) { _, exam in
                        Text("• \(exam.examName ?? "-")（\(exam.examId ?? "-")）")
                            .font(.subheadline)
                    }
                }
            }

            if allowed {
                if let code = controller.code1 {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("確認碼 code1：\(code)")
                            .font(.caption.monospaced())
                            .textSelection(.enabled)
                        Button {
                            controller.confirmComplete()
                        } label: {
                            Label("確認完成檢查", systemImage: "checkmark.rectangle")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(HCTheme.success)
                        .disabled(controller.busy)
                        .accessibilityIdentifier("confirmCompleteButton")
                    }
                } else if case .idle = controller.ws2 {
                    Label("Backend 回傳 allowed=true 但沒有 code1，無法送出完成", systemImage: "exclamationmark.triangle")
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            }
        } header: {
            Text("資格檢查結果（WS1）")
        }
        .listRowBackground(allowed ? HCTheme.success.opacity(0.10) : HCTheme.warning.opacity(0.10))
    }
}

private struct ResultCard: View {
    let title: String
    let detail: String
    let systemImage: String
    let tint: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Label(title, systemImage: systemImage)
                .font(.headline)
                .foregroundStyle(tint)
            Text(detail)
                .font(.subheadline)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }
}

private struct LoadingRow: View {
    let text: String

    var body: some View {
        HStack(spacing: 12) {
            ProgressView()
            Text(text)
        }
    }
}
