import Foundation
import Observation

/// Staff V1 流程狀態（對應 Android StaffViewModel）：輸入／QR → WS1 進站資格 → WS2 完成。
/// - 任何請求進行中（busy）時，輸入、掃描、重送一律忽略，避免重複提交。
/// - code1 只在 allowed=true 且非空白時保存；WS2 成功或 404／409 後清除，避免重送。
@MainActor
@Observable
public final class StaffV1Controller {
    public enum Ws1State: Equatable, Sendable {
        case idle
        case loading
        /// HTTP 200：allowed=true 或 allowed=false（業務拒絕，屬正常結果）
        case result(patientId: String, stationId: String, response: Ws1CheckResponse)
        /// 400／404／500／網路／解析錯誤
        case error(String)
    }

    public enum Ws2State: Equatable, Sendable {
        case idle
        case loading
        case result(Ws2CompleteResponse)
        case error(code: Int?, message: String)
    }

    public private(set) var patientId = ""
    public private(set) var stationId = ""
    public private(set) var patientIdError: String?
    public private(set) var stationIdError: String?
    public private(set) var ws1: Ws1State = .idle
    /// WS1 allowed=true 時保存，WS2 成功或使用者重設後清除
    public private(set) var code1: String?
    public private(set) var ws2: Ws2State = .idle
    public private(set) var scanTarget: ScanTarget?
    public private(set) var scanMessage: String?

    @ObservationIgnored private var service: StaffV1Service
    @ObservationIgnored private var currentTask: Task<Void, Never>?

    public init(service: StaffV1Service) {
        self.service = service
    }

    public var busy: Bool {
        if case .loading = ws1 { return true }
        if case .loading = ws2 { return true }
        return false
    }

    /// 是否有可清除的結果（顯示「下一位受檢者」）。
    public var hasResult: Bool {
        if case .result = ws1 { return true }
        if case .idle = ws2 { return false }
        return true
    }

    // MARK: 輸入

    public func setPatientId(_ value: String) {
        guard !busy else { return }
        patientId = value
        patientIdError = nil
        clearResults()
    }

    public func setStationId(_ value: String) {
        guard !busy else { return }
        stationId = value
        stationIdError = nil
        clearResults()
    }

    // MARK: QR

    public func startScan(_ target: ScanTarget) {
        guard !busy else { return }
        scanTarget = target
        scanMessage = nil
    }

    public func cancelScan() {
        scanTarget = nil
    }

    /// - Returns: true 表示已接受並關閉掃描畫面；false 表示內容無效（或目前不能接受），繼續掃描。
    @discardableResult
    public func acceptScan(_ raw: String) -> Bool {
        guard !busy, let target = scanTarget else { return false }
        if let error = StaffInputValidator.validateQR(raw, target: target) {
            scanMessage = error
            return false
        }
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        switch target {
        case .patient:
            patientId = value
            patientIdError = nil
        case .station:
            stationId = value
            stationIdError = nil
        }
        clearResults()
        scanTarget = nil
        scanMessage = nil
        return true
    }

    public func reportScanMessage(_ message: String) {
        scanMessage = message
    }

    // MARK: WS1

    public func checkEligibility() {
        guard !busy else { return }
        let pid = patientId.trimmingCharacters(in: .whitespacesAndNewlines)
        let sid = stationId.trimmingCharacters(in: .whitespacesAndNewlines)
        let pErr = StaffInputValidator.patientIdError(pid)
        let sErr = StaffInputValidator.stationIdError(sid)
        if pErr != nil || sErr != nil {
            patientIdError = pErr
            stationIdError = sErr
            return
        }
        patientId = pid
        stationId = sid
        ws1 = .loading
        code1 = nil
        ws2 = .idle
        let service = self.service
        currentTask = Task { [weak self] in
            let result = await service.ws1Check(patientId: pid, stationId: sid)
            guard let self else { return }
            switch result {
            case .success(let response):
                self.ws1 = .result(patientId: pid, stationId: sid, response: response)
                // 只有 allowed=true 且有 code1 才保存
                if response.allowed == true,
                   let code = response.code1,
                   !code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    self.code1 = code
                } else {
                    self.code1 = nil
                }
            default:
                self.ws1 = .error(result.errorText)
                self.code1 = nil
            }
        }
    }

    // MARK: WS2

    public func confirmComplete() {
        guard !busy, let code = code1 else { return }
        ws2 = .loading
        let service = self.service
        currentTask = Task { [weak self] in
            let result = await service.ws2Complete(code1: code)
            guard let self else { return }
            switch result {
            case .success(let response):
                self.ws2 = .result(response)
                // 成功後確認碼已被 Backend 消耗，清除避免重送
                if response.success == true { self.code1 = nil }
            case .httpError(let status, _):
                self.ws2 = .error(code: status, message: result.errorText)
                // 404 無效／409 已使用：此 code1 不可能再成功，清除
                if status == 404 || status == 409 { self.code1 = nil }
            default:
                self.ws2 = .error(code: nil, message: result.errorText)
            }
        }
    }

    /// 下一位受檢者：清除所有輸入與結果。
    public func resetAll() {
        guard !busy else { return }
        patientId = ""
        stationId = ""
        patientIdError = nil
        stationIdError = nil
        ws1 = .idle
        code1 = nil
        ws2 = .idle
        scanTarget = nil
        scanMessage = nil
    }

    /// 伺服器 Base URL 變更時更換服務並清除舊結果（避免把 A 伺服器的 code1 送到 B）。
    public func replaceService(_ newService: StaffV1Service) {
        service = newService
        clearResults()
    }

    /// 等待目前請求結束（測試與畫面轉場用）。
    public func waitUntilIdle() async {
        await currentTask?.value
    }

    private func clearResults() {
        guard !busy else { return }
        ws1 = .idle
        code1 = nil
        ws2 = .idle
    }
}

/// Staff V1 結果標題。
public enum StaffLabels {
    public static func ws2ErrorTitle(_ code: Int?) -> String {
        switch code {
        case 409: return "確認碼已使用或此檢查已完成"
        case 404: return "無效的確認碼"
        default: return "完成失敗"
        }
    }
}
