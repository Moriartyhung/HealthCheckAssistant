import SwiftUI
import HealthCheckCore

/// V1 健檢進度：完成進度、下一站建議、檢查清單（對應 Android PatientHomeScreen）。
struct PatientProgressView: View {
    @State private var viewModel: PatientProgressViewModel
    @Environment(\.dismiss) private var dismiss

    init(patientId: String, baseURL: URL) {
        _viewModel = State(initialValue: PatientProgressViewModel(
            patientId: patientId,
            service: RemotePatientV1Service(baseURL: baseURL)
        ))
    }

    var body: some View {
        content
            .navigationTitle("健檢進度")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        Task { await viewModel.refresh() }
                    } label: {
                        Label("重新整理", systemImage: "arrow.clockwise")
                    }
                    .disabled(viewModel.isRefreshing || isLoading)
                }
            }
            .task { await viewModel.loadIfNeeded() }
    }

    private var isLoading: Bool {
        if case .loading = viewModel.phase { return true }
        return false
    }

    @ViewBuilder
    private var content: some View {
        switch viewModel.phase {
        case .loading:
            ProgressView("讀取中…")
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .failed(let message):
            ContentUnavailableView {
                Label("查詢失敗", systemImage: "exclamationmark.triangle")
            } description: {
                Text("\(message)\nPatient ID：\(viewModel.patientId)")
            } actions: {
                Button("重試") { Task { await viewModel.retry() } }
                    .buttonStyle(.borderedProminent)
                Button("重新輸入 Patient ID") { dismiss() }
            }
        case .loaded(let progress):
            loadedList(progress)
        }
    }

    private func loadedList(_ progress: PatientProgressResponse) -> some View {
        let exams = progress.exams ?? []
        return List {
            Section("受檢者") {
                LabeledContent("姓名", value: progress.patientName ?? "—")
                LabeledContent("Patient ID", value: progress.patientId ?? viewModel.patientId)
            }

            Section("完成進度") {
                ProgressSummary(completed: progress.completedCount ?? 0, total: progress.totalCount ?? 0)
            }

            Section("下一站建議") {
                NextExamContent(next: viewModel.next, error: viewModel.nextError)
            }

            Section("檢查項目（\(exams.count)）") {
                if exams.isEmpty {
                    Text("目前沒有檢查項目。")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(Array(exams.enumerated()), id: \.offset) { _, exam in
                        ExamRow(exam: exam)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .refreshable { await viewModel.refresh() }
        .overlay(alignment: .top) {
            if viewModel.isRefreshing {
                ProgressView()
                    .padding(8)
                    .background(.regularMaterial, in: Capsule())
                    .padding(.top, 4)
            }
        }
    }
}

private struct ProgressSummary: View {
    let completed: Int
    let total: Int

    private var fraction: Double { total > 0 ? min(Double(completed) / Double(total), 1) : 0 }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text("\(Int((fraction * 100).rounded(.down)))%")
                    .font(.system(.largeTitle, design: .rounded).bold())
                    .foregroundStyle(completed >= total && total > 0 ? HCTheme.success : HCTheme.primary)
                Spacer()
                Text("已完成 \(completed) 項，共 \(total) 項")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            ProgressView(value: fraction)
                .tint(completed >= total && total > 0 ? HCTheme.success : HCTheme.primary)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }
}

private struct NextExamContent: View {
    let next: NextExamResponse?
    let error: String?

    var body: some View {
        if let error {
            Label("無法取得下一站：\(error)", systemImage: "wifi.exclamationmark")
                .foregroundStyle(HCTheme.warning)
        } else if let exam = next?.nextExam {
            VStack(alignment: .leading, spacing: 4) {
                Text(exam.examName ?? "—")
                    .font(.headline)
                Label("站點：\(exam.stationName ?? "—")", systemImage: "mappin.and.ellipse")
                Label("開放時間：\(exam.startTime ?? "—") – \(exam.endTime ?? "—")", systemImage: "clock")
            }
            .font(.subheadline)
        } else {
            Label(next?.message ?? "目前沒有下一站建議", systemImage: "checkmark.circle")
                .foregroundStyle(.secondary)
        }
    }
}

private struct ExamRow: View {
    let exam: ExamResponse

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: exam.isCompleted ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(exam.isCompleted ? HCTheme.success : .secondary)
                .font(.title3)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(exam.examName ?? "—")
                    .font(.body.weight(.medium))
                Text("\(exam.stationName ?? "—")・開放時間 \(exam.startTime ?? "—") – \(exam.endTime ?? "—")")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                if let completedAt = exam.completedAt {
                    Text("完成時間 \(completedAt.replacingOccurrences(of: "T", with: " "))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 8)
            Text(V1Labels.examStatus(exam.status))
                .font(.caption.weight(.semibold))
                .foregroundStyle(exam.isCompleted ? HCTheme.success : HCTheme.warning)
        }
        .accessibilityElement(children: .combine)
    }
}
