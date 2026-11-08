/// 狀態代碼的繁體中文說明（對應 Android `V2Labels`）；未知代碼原樣顯示，不猜測翻譯。
public enum V2Labels {
    /// - Parameter demo: Demo 畫面中的 OPEN 是模擬開場，需標示「模擬」。
    public static func session(_ status: String, demo: Bool = false) -> String {
        switch status {
        case "DRAFT": return "DRAFT — 準備中，尚未開場"
        case "OPEN": return demo ? "OPEN — 模擬開場（Demo）" : "OPEN — 開場中"
        case "CLOSED": return "CLOSED — 已結束"
        case "ARCHIVED": return "ARCHIVED — 已封存"
        default: return status
        }
    }

    public static func visit(_ status: String) -> String {
        [
            "PLANNED": "已登記（尚未報到）", "CHECKED_IN": "已報到", "FINISHED": "已完成受檢",
            "CANCELLED": "已取消", "ARCHIVED": "封存",
        ][status] ?? status
    }

    public static func task(_ status: String) -> String {
        [
            "PENDING": "待檢查", "QUEUED": "排隊中", "IN_PROGRESS": "檢查中",
            "COMPLETED": "已完成", "CANCELLED": "已取消", "SKIPPED": "已略過",
        ][status] ?? status
    }

    public static func execution(_ status: String) -> String {
        ["QUEUED": "排隊中", "IN_PROGRESS": "檢查中", "COMPLETED": "已完成", "ABORTED": "已中止"][status] ?? status
    }

    public static func flowRole(_ role: String?) -> String {
        switch role {
        case "FIRST": return "首站服務"
        case "LAST": return "末站服務"
        case "NORMAL": return "一般檢查"
        case nil: return "—"
        case let other?: return other
        }
    }

    public static func variant(_ code: String) -> String {
        ["UNKNOWN": "未確定", "GENERAL": "一般", "ABDOMEN": "腹部"][code] ?? code
    }

    public static func blocker(_ code: String) -> String {
        [
            "RULESET_NOT_APPROVED": "規則版本尚未核可", "SESSION_DATE_MISSING": "開始日期與時間未提供",
            "SESSION_END_MISSING": "結束時間未提供", "CALENDAR_UNPUBLISHED": "營運日曆尚未發布",
            "CAPACITY_UNCONFIRMED": "站點容量尚未確認", "SOLVER_NOT_IMPLEMENTED": "排程求解尚未實作（V2.1）",
        ][code] ?? "未識別條件：\(code)"
    }

    public static func feature(_ code: String) -> String {
        [
            "OPEN": "開場", "REGISTER_VISIT": "受檢者登記", "EXECUTE": "檢查執行",
            "SCHEDULE": "排程", "SAVE_DRAFT": "準備容器寫入",
        ][code] ?? code
    }

    /// ISO 時間只顯示「日期 時:分」；nil 顯示破折號，不補值。
    public static func time(_ value: String?) -> String {
        guard let value else { return "—" }
        return String(value.replacingOccurrences(of: "T", with: " ").prefix(16))
    }
}

/// V1 狀態標籤。
public enum V1Labels {
    public static func examStatus(_ status: String?) -> String {
        switch status {
        case ExamResponse.statusCompleted: return "已完成"
        case ExamResponse.statusPending: return "未完成"
        case nil: return "—"
        case let other?: return other
        }
    }
}
