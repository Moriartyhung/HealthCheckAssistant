import Foundation

/// 要掃描的 QR 種類。
public enum ScanTarget: String, Sendable, Identifiable, CaseIterable {
    case patient
    case station

    public var id: String { rawValue }

    /// 長度上限依 openapi.json：Ws1CheckRequest.patientId 20、stationId 10。
    public var maxLength: Int { self == .patient ? StaffInputValidator.patientIdMax : StaffInputValidator.stationIdMax }
    public var prefix: String { self == .patient ? "P" : "S" }
    public var title: String { self == .patient ? "掃描受檢者 QR" : "掃描檢查站 QR" }
    public var example: String { self == .patient ? "QR 內容例：P001" : "QR 內容例：S002" }
}

/// Staff V1 輸入與 QR 驗證（與 Android StaffViewModel／QRScanner.validate 相同）。
public enum StaffInputValidator {
    public static let patientIdMax = 20
    public static let stationIdMax = 10

    public static func patientIdError(_ raw: String) -> String? {
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.isEmpty { return "請輸入或掃描 Patient ID" }
        if value.count > patientIdMax { return "Patient ID 最多 \(patientIdMax) 字元" }
        return nil
    }

    public static func stationIdError(_ raw: String) -> String? {
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.isEmpty { return "請輸入或掃描 Station ID" }
        if value.count > stationIdMax { return "Station ID 最多 \(stationIdMax) 字元" }
        return nil
    }

    /// QR 第一版格式：純文字 ID（受檢者 "P001"、站點 "S002"）。
    /// - Returns: 錯誤訊息；nil 表示合法。
    public static func validateQR(_ raw: String, target: ScanTarget) -> String? {
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.isEmpty { return "QR 內容為空" }
        if value.count > target.maxLength { return "QR 內容過長（上限 \(target.maxLength) 字元）：\(value)" }
        guard value.range(of: "^\(target.prefix)[0-9]+$", options: .regularExpression) != nil else {
            return target == .patient
                ? "請掃描受檢者 QR（P 開頭加數字，例如 P001）"
                : "請掃描檢查站 QR（S 開頭加數字，例如 S002）"
        }
        return nil
    }
}

/// 相機連續回報同一個 QR 時，避免重複處理；接受後鎖定，不再處理任何結果。
public struct ScanDebouncer: Sendable {
    public var interval: TimeInterval
    public private(set) var isLocked = false
    private var lastValue: String?
    private var lastAt: Date?

    public init(interval: TimeInterval = 1.5) {
        self.interval = interval
    }

    /// 回傳 true 表示這次結果需要處理。
    public mutating func shouldHandle(_ value: String, at now: Date = Date()) -> Bool {
        if isLocked { return false }
        if value == lastValue, let lastAt, now.timeIntervalSince(lastAt) < interval { return false }
        lastValue = value
        lastAt = now
        return true
    }

    public mutating func lock() {
        isLocked = true
    }
}
