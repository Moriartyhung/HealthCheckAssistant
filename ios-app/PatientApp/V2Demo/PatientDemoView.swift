#if DEBUG
import SwiftUI
import HealthCheckCore

/// V2 Demo（模擬資料，Debug 限定）。功能與 Android PatientV2DemoScreen 相同，版面依 iOS 習慣使用 List／Section。
struct PatientDemoView: View {
    @State private var viewModel: PatientDemoViewModel

    init(baseURL: URL) {
        _viewModel = State(initialValue: PatientDemoViewModel(baseURL: baseURL))
    }

    var body: some View {
        List {
            Section {
                HCDemoBanner(lines: HCDemoBanner.patientLines)
            }
            .listRowBackground(HCTheme.demoBackground)

            Section("資料情境（Debug 測試用）") {
                Picker("情境", selection: Binding(
                    get: { viewModel.scenario },
                    set: { viewModel.setScenario($0) }
                )) {
                    ForEach(DemoScenario.patientCases) { scenario in
                        Text(scenario.patientLabel).tag(scenario)
                    }
                }
                .accessibilityIdentifier("scenarioPicker")
            }

            if viewModel.loading {
                Section {
                    HStack(spacing: 12) {
                        ProgressView()
                        Text("正在載入 V2 資料…")
                    }
                }
            }

            if let failure = viewModel.failure {
                Section {
                    ErrorContent(error: failure) { viewModel.reload() }
                }
                .listRowBackground(Color.red.opacity(0.08))
            }

            content
        }
        .listStyle(.insetGrouped)
        .navigationTitle("V2 Demo（模擬資料）")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { viewModel.reload() }
    }

    @ViewBuilder
    private var content: some View {
        let snapshot = viewModel.snapshot
        let idle = !viewModel.loading && viewModel.failure == nil

        if idle && snapshot.patients.isEmpty {
            Section { Text("目前沒有可顯示的受檢者。") }
        }

        if !snapshot.patients.isEmpty {
            Section("選擇虛構受檢者") {
                Picker("受檢者", selection: Binding(
                    get: { snapshot.selectedPatientId ?? "" },
                    set: { viewModel.select($0) }
                )) {
                    ForEach(snapshot.patients) { patient in
                        Text("\(patient.displayName)（\(patient.patientId)）").tag(patient.patientId)
                    }
                }
                .accessibilityIdentifier("patientPicker")
            }
        }

        if let patient = snapshot.selectedPatient {
            Section("受檢者基本資料") {
                LabeledContent("病歷號", value: patient.patientId)
                LabeledContent("姓名", value: "\(patient.displayName)（Demo 名冊，正式來源待確認）")
            }
            if idle && snapshot.cards.isEmpty {
                Section { Text("此受檢者目前沒有任何場次登記。") }
            }
        }

        ForEach(snapshot.cards) { card in
            VisitSections(card: card)
        }

        if !snapshot.sessions.isEmpty || idle {
            Section("所有場次") {
                if snapshot.sessions.isEmpty {
                    Text("目前沒有場次資料。")
                }
                ForEach(snapshot.sessions) { session in
                    SessionContent(session: session, compact: true)
                }
            }
        }
    }
}

// MARK: - 區塊

private struct ErrorContent: View {
    let error: V2Error
    let onRetry: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(error.title, systemImage: error == .authUnavailable ? "lock.fill" : "exclamationmark.triangle.fill")
                .font(.headline)
                .foregroundStyle(.red)
            Text(error.userMessage)
                .font(.subheadline)
            if error.isRetryable {
                Button("重試", action: onRetry)
                    .buttonStyle(.bordered)
            }
        }
        .padding(.vertical, 4)
    }
}

private struct SessionContent: View {
    let session: V2Session
    let compact: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("健檢場次：\(session.sessionCode)")
                .font(.headline)
            Field(label: "狀態", value: V2Labels.session(session.status, demo: true))
            Field(label: "規則版本", value: "\(session.versionCode)（\(session.readiness.rulesetStatus)）")
            Field(label: "開始／結束", value: "\(V2Labels.time(session.startsAt)) ／ \(V2Labels.time(session.endsAt))")
            Field(label: "可登記／可執行",
                  value: "\(session.canRegisterVisit ? "可（模擬）" : "不可") ／ \(session.canExecute ? "可（模擬）" : "不可")")
            if session.status == SessionStatus.draft {
                Label("此場次為 DRAFT（準備中）：不可登記受檢者，也不可執行檢查。", systemImage: "nosign")
                    .font(.footnote)
                    .foregroundStyle(.red)
            } else if session.status == SessionStatus.open {
                Text("模擬開場場次，只供 Demo 展示，不代表 Oracle 中已有可營運或已核可的場次。")
                    .font(.footnote)
                    .foregroundStyle(HCTheme.demoText)
            }
            if !compact || session.status == SessionStatus.draft {
                ForEach(Array(session.readiness.blockers.enumerated()), id: \.offset) { _, blocker in
                    Text("・\(V2Labels.blocker(blocker.code)) — \(V2Labels.feature(blocker.feature))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .padding(.vertical, 4)
    }
}

private struct Field: View {
    let label: String
    let value: String

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text("\(label)：")
                .foregroundStyle(.secondary)
            Text(value)
        }
        .font(.subheadline)
    }
}

private struct VisitSections: View {
    let card: V2VisitCard

    var body: some View {
        Section("場次資訊") {
            SessionContent(session: card.session, compact: false)
        }

        Section("檢查完成進度") {
            LabeledContent("登記狀態", value: V2Labels.visit(card.visit.status))
            LabeledContent("報到時間／序號", value: "\(V2Labels.time(card.visit.checkedInAt)) ／ \(card.visit.arrivalSeq ?? "—")")
            VStack(alignment: .leading, spacing: 6) {
                Text("必做項目完成 \(card.progress.requiredCompleted) / \(card.progress.requiredTotal)（\(card.progress.percent)%）")
                    .font(.headline)
                ProgressView(value: card.progress.fraction)
                    .tint(card.progress.percent == 100 ? HCTheme.success : HCTheme.primary)
                Text("進度計算方式為前端暫定（必做且未取消的項目），待後端確認。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .padding(.vertical, 4)
        }

        if !card.pendingRequired.isEmpty && card.visit.status != VisitStatus.finished {
            Section {
                VStack(alignment: .leading, spacing: 4) {
                    Text("尚未完成的必做檢查（\(card.pendingRequired.count)）")
                        .font(.headline)
                    ForEach(card.pendingRequired) { task in
                        Text("・\(task.examName) — \(V2Labels.task(task.status))")
                    }
                    if card.visit.status == VisitStatus.planned {
                        Text("請先到報到櫃台完成報到。")
                            .font(.caption)
                    }
                }
                .font(.subheadline)
                .foregroundStyle(HCTheme.demoText)
            }
            .listRowBackground(HCTheme.demoBackground)
        }

        TaskSection(title: "必做項目", rows: card.requiredRows)
        TaskSection(title: "選做項目", rows: card.optionalRows)
    }
}

private struct TaskSection: View {
    let title: String
    let rows: [V2TaskRow]

    var body: some View {
        Section("\(title)（\(rows.count)）") {
            if rows.isEmpty {
                Text("沒有\(title)。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            ForEach(rows) { row in
                TaskRowView(row: row)
            }
        }
    }
}

private struct TaskRowView: View {
    let row: V2TaskRow

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .firstTextBaseline) {
                Text(row.task.examName)
                    .font(.body.weight(.medium))
                Spacer(minLength: 8)
                Text(V2Labels.task(row.task.status))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(HCTheme.taskColor(row.task.status))
            }
            Text("\(V2Labels.flowRole(row.flowRole))・\(row.task.required ? "必做" : "選做")・變體 \(V2Labels.variant(row.task.variantCode))")
                .font(.caption)
                .foregroundStyle(.secondary)
            if row.task.completedAt != nil {
                Text("完成時間 \(V2Labels.time(row.task.completedAt))")
                    .font(.caption)
            } else if let startedAt = row.latestExecution?.startedAt {
                Text("開始時間 \(V2Labels.time(startedAt))")
                    .font(.caption)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
#endif
