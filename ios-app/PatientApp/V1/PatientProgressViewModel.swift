import Foundation
import Observation
import HealthCheckCore

/// V1 健檢進度（對應 Android PatientViewModel）。exams 與 next 同時查詢；next 失敗不影響主畫面。
@MainActor
@Observable
final class PatientProgressViewModel {
    enum Phase {
        case loading
        case loaded(PatientProgressResponse)
        case failed(String)
    }

    let patientId: String
    private(set) var phase: Phase = .loading
    private(set) var next: NextExamResponse?
    private(set) var nextError: String?
    private(set) var isRefreshing = false

    @ObservationIgnored private let service: PatientV1Service
    @ObservationIgnored private var hasLoaded = false

    init(patientId: String, service: PatientV1Service) {
        self.patientId = patientId
        self.service = service
    }

    func loadIfNeeded() async {
        guard !hasLoaded else { return }
        hasLoaded = true
        await load(isRefresh: false)
    }

    func retry() async {
        await load(isRefresh: false)
    }

    func refresh() async {
        await load(isRefresh: true)
    }

    private func load(isRefresh: Bool) async {
        if isRefresh, case .loaded = phase {
            isRefreshing = true
        } else {
            phase = .loading
        }
        let service = self.service
        let id = patientId
        async let examsResult = service.exams(patientId: id)
        async let nextResult = service.next(patientId: id)
        let (exams, nextValue) = await (examsResult, nextResult)
        isRefreshing = false
        if Task.isCancelled { return }

        switch exams {
        case .success(let progress):
            phase = .loaded(progress)
            if case .success(let value) = nextValue {
                next = value
                nextError = nil
            } else {
                next = nil
                nextError = nextValue.errorText
            }
        default:
            phase = .failed(exams.errorText)
        }
    }
}
