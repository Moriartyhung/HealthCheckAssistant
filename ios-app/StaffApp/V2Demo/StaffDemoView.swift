#if DEBUG
import SwiftUI
import HealthCheckCore

/// V2 站點 Demo（模擬資料，Debug 限定）。功能與 Android StaffV2DemoScreen 相同，版面依 iOS 習慣使用 List／Section。
/// 所有操作只改變 App 記憶體中的合成資料，不會呼叫正式 V2 寫入 API。
struct StaffDemoView: View {
    @State private var controller: StaffDemoController
    @State private var pending: PendingConfirmation?

    init(baseURL: URL) {
        let scenario = UserDefaults.standard.string(forKey: "HCDemoScenario").flatMap(DemoScenario.init(rawValue:)) ?? .normal
        _controller = State(initialValue: StaffDemoController(scenario: scenario) { $0.makeStaffRepository(baseURL: baseURL) })
    }

    var body: some View {
        List {
            Section {
                HCDemoBanner(lines: HCDemoBanner.staffLines)
            }
            .listRowBackground(HCTheme.demoBackground)

            Section("資料情境（Debug 測試用）") {
                Picker("情境", selection: Binding(get: { controller.scenario }, set: { controller.setScenario($0) })) {
                    ForEach(DemoScenario.staffCases) { Text($0.staffLabel).tag($0) }
                }
                .disabled(controller.busy)
                .accessibilityIdentifier("scenarioPicker")
            }

            if !controller.sessions.isEmpty {
                Section("選擇場次與健檢站點") {
                    Picker("場次", selection: Binding(get: { controller.selectedSessionId ?? "" }, set: { controller.selectSession($0) })) {
                        ForEach(controller.sessions) { Text("\($0.sessionCode)（\($0.status)）").tag($0.sessionId) }
                    }
                    .disabled(controller.busy)
                    .accessibilityIdentifier("sessionPicker")
                    if !controller.checkpoints.isEmpty {
                        Picker("健檢站點", selection: Binding(get: { controller.selectedCheckpointId ?? "" }, set: { controller.selectCheckpoint($0) })) {
                            ForEach(controller.checkpoints) { Text($0.checkpointName).tag($0.checkpointId) }
                        }
                        .disabled(controller.busy)
                        .accessibilityIdentifier("checkpointPicker")
                    }
                }
            }

            if let session = controller.session {
                Section("健檢場次") {
                    SessionSummary(session: session)
                }
            }

            if let checkpoint = controller.checkpoint {
                Section {
                    StationSummaryView(checkpoint: checkpoint, summary: controller.summary)
                }
            }

            if controller.executable {
                Section {
                    TextField("例如：受檢者不適", text: Binding(get: { controller.abortReason }, set: { controller.setAbortReason($0) }))
                        .disabled(controller.busy)
                        .accessibilityIdentifier("abortReasonField")
                } header: {
                    Text("中止原因")
                } footer: {
                    Text("中止檢查時必填，最多 \(StaffDemoController.abortReasonMaxLength) 字。")
                }
            }

            statusSection

            if !controller.items.isEmpty {
                Section("本站項目（\(controller.items.count)）") {
                    ForEach(controller.items) { item in
                        StationItemRow(item: item, enabled: controller.executable && !controller.busy, controller: controller) {
                            pending = $0
                        }
                    }
                }
            }

            Section {
                Text("站點順序限制（首站服務先做、末站服務最後、同一人同時只在一站）與「中止後回到待檢查」都是 Demo 暫定規則，只供展示，尚未獲後端核定。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle("V2 站點 Demo（模擬資料）")
        .navigationBarTitleDisplayMode(.inline)
        .alert(
            pending?.title ?? "",
            isPresented: Binding(get: { pending != nil }, set: { if !$0 { pending = nil } }),
            presenting: pending
        ) { confirmation in
            Button(confirmation.confirmLabel, role: confirmation.kind == .abort ? .destructive : nil) {
                switch confirmation.kind {
                case .complete: controller.complete(confirmation.item)
                case .abort: controller.abort(confirmation.item)
                }
            }
            Button("取消", role: .cancel) {}
        } message: { confirmation in
            Text(confirmation.message(abortReason: controller.abortReason))
        }
    }

    @ViewBuilder
    private var statusSection: some View {
        if let message = controller.message {
            Section {
                Label(message, systemImage: "checkmark.circle.fill")
                    .foregroundStyle(HCTheme.success)
                    .font(.subheadline.weight(.semibold))
                    .accessibilityIdentifier("demoMessage")
            }
        }
        if let error = controller.errorMessage {
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    Text(controller.errorTitle ?? "操作失敗")
                        .font(.headline)
                        .foregroundStyle(.red)
                    Text(error)
                        .font(.subheadline)
                        .accessibilityIdentifier("demoErrorMessage")
                    Button("重新整理") { controller.retry() }
                        .buttonStyle(.bordered)
                        .disabled(controller.busy)
                }
                .padding(.vertical, 4)
            }
            .listRowBackground(Color.red.opacity(0.08))
        }
        if controller.busy {
            Section {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("送出中，請稍候…（防止重複送出，按鈕已暫停）")
                        .font(.subheadline)
                        .foregroundStyle(HCTheme.primary)
                }
            }
        }
        if controller.loading {
            Section {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("正在載入 V2 資料…")
                }
            }
        } else if controller.errorMessage == nil && controller.sessions.isEmpty {
            Section { Text("目前沒有場次資料。") }
        } else if controller.checkpoint != nil && controller.items.isEmpty && controller.errorMessage == nil {
            Section { Text("此站目前沒有需要處理的項目。") }
        }
    }
}

// MARK: - 確認對話框

private struct PendingConfirmation: Identifiable {
    enum Kind { case complete, abort }
    let kind: Kind
    let item: StationItem

    var id: String { "\(item.id)-\(kind)" }

    var title: String { kind == .complete ? "確認完成檢查" : "確認中止檢查" }
    var confirmLabel: String { kind == .complete ? "確認完成" : "確認中止" }

    func message(abortReason: String) -> String {
        switch kind {
        case .complete:
            return "確定「\(item.displayName)」的「\(item.task.examName)」已完成嗎？完成後不能從這裡復原。（模擬）"
        case .abort:
            let reason = abortReason.trimmingCharacters(in: .whitespacesAndNewlines)
            return "確定要中止「\(item.displayName)」的「\(item.task.examName)」嗎？中止原因：\(reason.isEmpty ? "（未填）" : reason)"
        }
    }
}

// MARK: - 區塊

private struct SessionSummary: View {
    let session: V2Session

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("健檢場次：\(session.sessionCode)")
                .font(.headline)
            Text("狀態：\(V2Labels.session(session.status, demo: true))")
            Text("規則版本：\(session.versionCode)（\(session.readiness.rulesetStatus)）")
            if session.status == SessionStatus.draft {
                Label("此場次為 DRAFT（準備中）：不可登記受檢者，也不可執行檢查；所有站點操作已停用。", systemImage: "nosign")
                    .foregroundStyle(.red)
                    .font(.footnote)
                ForEach(Array(session.readiness.blockers.enumerated()), id: \.offset) { _, blocker in
                    Text("・\(V2Labels.blocker(blocker.code)) — \(V2Labels.feature(blocker.feature))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            } else if session.status == SessionStatus.open {
                Text("模擬開場場次，只供 Demo 展示，不代表 Oracle 中已有可營運或已核可的場次。")
                    .font(.footnote)
                    .foregroundStyle(HCTheme.demoText)
            }
        }
        .font(.subheadline)
        .padding(.vertical, 4)
    }
}

private struct StationSummaryView: View {
    let checkpoint: V2Checkpoint
    let summary: StationSummary

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("\(checkpoint.checkpointName)（\(checkpoint.locationName ?? "位置未提供")）")
                .font(.headline)
            HStack(spacing: 24) {
                Text("已完成 \(summary.completed)")
                    .foregroundStyle(HCTheme.success)
                    .accessibilityIdentifier("summaryCompleted")
                Text("待處理 \(summary.pending)")
                    .foregroundStyle(HCTheme.primary)
                    .accessibilityIdentifier("summaryPending")
            }
            .font(.title3.weight(.semibold))
            Text("待處理包含待檢查、排隊中與檢查中；本站共 \(summary.total) 個項目。")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 4)
    }
}

private struct StationItemRow: View {
    let item: StationItem
    let enabled: Bool
    let controller: StaffDemoController
    let onConfirm: (PendingConfirmation) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline) {
                Text("\(item.patientName ?? "未提供姓名")（\(item.visit.patientId)）")
                    .font(.body.weight(.semibold))
                Spacer(minLength: 8)
                Text(V2Labels.task(item.task.status))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(HCTheme.taskColor(item.task.status))
                    .accessibilityIdentifier("status-\(item.task.taskId)")
            }
            Text("\(item.task.examName)・\(item.task.required ? "必做" : "選做")・\(V2Labels.visit(item.visit.status))")
                .font(.subheadline)
            Text("登記編號 \(item.visit.visitId)・執行次數 \(item.attempts)")
                .font(.caption)
                .foregroundStyle(.secondary)
            if let execution = item.activeExecution {
                Text(execution.status == ExecutionStatus.inProgress
                     ? "開始時間 \(V2Labels.time(execution.startedAt))"
                     : "排入時間 \(V2Labels.time(execution.queuedAt))")
                    .font(.caption)
            }
            if item.task.completedAt != nil {
                Text("完成時間 \(V2Labels.time(item.task.completedAt))")
                    .font(.caption)
            }
            actions
                .padding(.top, 4)
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder
    private var actions: some View {
        HStack(spacing: 8) {
            if item.visit.status == VisitStatus.planned {
                Button("報到（模擬）") { controller.checkIn(item) }
                    .buttonStyle(.bordered)
                    .disabled(!enabled)
                    .accessibilityIdentifier("checkIn-\(item.task.taskId)")
            } else if item.task.status == TaskStatus.pending {
                Button("排入本站") { controller.queue(item) }
                    .buttonStyle(.borderedProminent)
                    .disabled(!enabled || item.visit.status != VisitStatus.checkedIn)
                    .accessibilityIdentifier("queue-\(item.task.taskId)")
            } else if item.activeExecution?.status == ExecutionStatus.queued {
                Button("開始檢查") { controller.start(item) }
                    .buttonStyle(.borderedProminent)
                    .disabled(!enabled)
                    .accessibilityIdentifier("start-\(item.task.taskId)")
            } else if item.activeExecution?.status == ExecutionStatus.inProgress {
                Button("完成檢查") { onConfirm(PendingConfirmation(kind: .complete, item: item)) }
                    .buttonStyle(.borderedProminent)
                    .tint(HCTheme.success)
                    .disabled(!enabled)
                    .accessibilityIdentifier("complete-\(item.task.taskId)")
            }
            if item.activeExecution != nil {
                Button("中止", role: .destructive) { onConfirm(PendingConfirmation(kind: .abort, item: item)) }
                    .buttonStyle(.bordered)
                    .disabled(!enabled)
                    .accessibilityIdentifier("abort-\(item.task.taskId)")
            }
        }
    }
}
#endif
