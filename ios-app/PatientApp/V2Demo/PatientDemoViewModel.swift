#if DEBUG
import Foundation
import Observation
import HealthCheckCore

/// V2 Demo 的 ViewModel（對應 Android PatientV2DemoViewModel）。Debug 限定。
@MainActor
@Observable
final class PatientDemoViewModel {
    private(set) var scenario: DemoScenario
    private(set) var loading = true
    private(set) var snapshot = PatientV2Snapshot.empty
    private(set) var failure: V2Error?

    @ObservationIgnored private let baseURL: URL
    @ObservationIgnored private var repository: PatientV2Repository
    @ObservationIgnored private var loadTask: Task<Void, Never>?

    init(baseURL: URL, scenario: DemoScenario = PatientDemoViewModel.launchScenario()) {
        self.baseURL = baseURL
        self.scenario = scenario
        self.repository = scenario.makePatientRepository(baseURL: baseURL)
        reload()
    }

    func setScenario(_ newValue: DemoScenario) {
        guard newValue != scenario else { return }
        scenario = newValue
        repository = newValue.makePatientRepository(baseURL: baseURL)
        snapshot = .empty
        reload()
    }

    func select(_ patientId: String) {
        snapshot.selectedPatientId = patientId
        reload()
    }

    /// 重新載入（錯誤畫面的「重試」）。
    func reload() {
        loadTask?.cancel()
        loading = true
        failure = nil
        let repository = self.repository
        let preferred = snapshot.selectedPatientId
        loadTask = Task { [weak self] in
            do {
                let result = try await PatientV2Loader.load(repository: repository, preferredPatientId: preferred)
                guard !Task.isCancelled else { return }
                self?.snapshot = result
                self?.loading = false
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self?.snapshot = .empty
                self?.failure = V2Error.from(error)
                self?.loading = false
            }
        }
    }

    /// 啟動參數 `-HCDemoScenario official` 可直接指定情境（供 Simulator 截圖驗證）。
    nonisolated static func launchScenario() -> DemoScenario {
        UserDefaults.standard.string(forKey: "HCDemoScenario").flatMap(DemoScenario.init(rawValue:)) ?? .normal
    }
}
#endif
