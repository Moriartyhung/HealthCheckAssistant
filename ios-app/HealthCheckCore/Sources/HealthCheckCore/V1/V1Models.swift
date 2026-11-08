import Foundation

// V1 DTO：依 mobile-app/openapi.json components.schemas（與 Android data/model/Models.kt 相同）。
// openapi.json 沒有把 response 欄位標為 required，因此 response 欄位全部是 Optional。

/// ApiErrorResponse { message }
public struct ApiErrorResponse: Codable, Equatable, Sendable {
    public var message: String?
}

/// ExamResponse
public struct ExamResponse: Codable, Equatable, Sendable {
    public var examId: String?
    public var examName: String?
    public var stationId: String?
    public var stationName: String?
    /// 例 "08:00"
    public var startTime: String?
    /// 例 "11:00"
    public var endTime: String?
    /// enum: PENDING, COMPLETED
    public var status: String?
    /// date-time，Oracle TIMESTAMP 無時區，例 "2026-10-01T10:30:00"；未完成為 null
    public var completedAt: String?

    public static let statusPending = "PENDING"
    public static let statusCompleted = "COMPLETED"

    public var isCompleted: Bool { status == Self.statusCompleted }
}

/// PatientProgressResponse — GET /api/patients/{patientId}/exams
public struct PatientProgressResponse: Codable, Equatable, Sendable {
    public var patientId: String?
    public var patientName: String?
    public var completedCount: Int?
    public var totalCount: Int?
    public var exams: [ExamResponse]?
}

/// NextExamResponse — GET /api/patients/{patientId}/next；nextExam 為 null 代表全部完成或目前無可進行項目
public struct NextExamResponse: Codable, Equatable, Sendable {
    public var nextExam: ExamResponse?
    public var message: String?
}

/// Ws1CheckRequest — required: patientId (max 20), stationId (max 10)
public struct Ws1CheckRequest: Codable, Equatable, Sendable {
    public var patientId: String
    public var stationId: String

    public init(patientId: String, stationId: String) {
        self.patientId = patientId
        self.stationId = stationId
    }
}

/// RemainingExamResponse
public struct RemainingExamResponse: Codable, Equatable, Sendable {
    public var examId: String?
    public var examName: String?
}

/// Ws1CheckResponse — 通過與正常業務拒絕均為 HTTP 200。
/// allowed=true 時 code1 為已寫入 Oracle 的確認碼；拒絕時 code1 = null。
public struct Ws1CheckResponse: Codable, Equatable, Sendable {
    public var allowed: Bool?
    public var message: String?
    public var examId: String?
    public var examName: String?
    public var remainingExams: [RemainingExamResponse]?
    public var code1: String?
}

/// Ws2CompleteRequest — required: code1 (max 100)
public struct Ws2CompleteRequest: Codable, Equatable, Sendable {
    public var code1: String

    public init(code1: String) {
        self.code1 = code1
    }
}

/// Ws2CompleteResponse
public struct Ws2CompleteResponse: Codable, Equatable, Sendable {
    public var success: Bool?
    public var message: String?
}
