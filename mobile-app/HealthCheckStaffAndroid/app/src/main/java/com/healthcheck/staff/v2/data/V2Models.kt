package com.healthcheck.staff.v2.data

/*
 * V2 資料模型（Android 工作人員 App；正式 Repository 與 Debug 版 Demo 共用；與受檢者 App 同名同欄位）。
 *
 * 【暫定，非最終 API 契約】
 * - Session／Readiness／ExamDefinition 對齊後端已實作的 DTO。
 * - Visit／Task／Execution 對齊 docs/v2/phase-02f/03_frontend_shared_api_contract.md 的「草案」：
 *   ID、revision、occurrenceNo、attemptNo 一律用字串；可空欄位用 String?，不以空字串或今天補值。
 * - 後端 Visit／Execution API 尚未實作，欄位待 Spring Boot 組員核定後再調整。
 * - 列舉值與草案欄位由單元測試比對 docs/v2/contracts/v2-enums.json（與 React 共用）。
 */

data class V2Blocker(val code: String, val feature: String, val field: String, val severity: String)

data class V2Readiness(
    val sessionId: String,
    val rulesetStatus: String,
    val stateRev: String,
    val rowVersion: String,
    val activeCalRev: String?,
    val evaluatedAt: String,
    val canSaveDraft: Boolean,
    val canRegisterVisit: Boolean,
    val canOpen: Boolean,
    val canExecute: Boolean,
    val schedulingReady: Boolean,
    val blockers: List<V2Blocker>,
    val assessmentStatus: String,
)

data class V2Session(
    val sessionId: String,
    val sessionCode: String,
    val rulesetId: String,
    val versionCode: String,
    val mode: String,
    val status: String,
    val startsAt: String?,
    val endsAt: String?,
    val timezoneRegion: String,
    val activeCalRev: String?,
    val stateRev: String,
    val rowVersion: String,
    val localDate: String?,
    val readiness: V2Readiness,
)

data class V2ExamDefinition(
    val rulesetId: String,
    val examDefId: String,
    val examCode: String,
    val examName: String,
    val kind: String,
    val flowRole: String,
    val fastingMode: String,
    val minFastSec: Long?,
)

/** 【暫定】HC_VISIT；草案沒有姓名欄位。 */
data class V2Visit(
    val visitId: String,
    val sessionId: String,
    val rulesetId: String,
    val patientId: String,
    val occurrenceNo: String,
    val flowMode: String,
    val status: String,
    val arrivalSeq: String?,
    val checkedInAt: String?,
    val releaseAt: String?,
    val dueAt: String?,
    val mobilityProfile: String?,
    val rowVersion: String,
)

/** 【暫定】HC_VISIT_EXAM（附同版 examCode／examName）。 */
data class V2Task(
    val taskId: String,
    val visitId: String,
    val sessionId: String,
    val rulesetId: String,
    val examDefId: String,
    val examCode: String,
    val examName: String,
    val occurrenceNo: String,
    val variantCode: String,
    val required: Boolean,
    val status: String,
    val earliestStartAt: String?,
    val latestEndAt: String?,
    val completedAt: String?,
    val sourceKind: String,
    val rowVersion: String,
)

/** 【暫定】HC_EXECUTION。 */
data class V2Execution(
    val executionId: String,
    val taskId: String,
    val visitId: String,
    val sessionId: String,
    val rulesetId: String,
    val examDefId: String,
    val offeringId: String?,
    val attemptNo: String,
    val status: String,
    val queuedAt: String?,
    val startedAt: String?,
    val endedAt: String?,
    val sourceKind: String,
    val rowVersion: String,
)

/** Demo 專用的虛構受檢者名冊；正式資料來源待確認（DTO 清單 #1、#11）。 */
data class DemoPatient(val patientId: String, val displayName: String)

/** 狀態值依 V2000_003_checks.sql 的 CHECK 條件。 */
object SessionStatus {
    const val DRAFT = "DRAFT"; const val OPEN = "OPEN"; const val CLOSED = "CLOSED"; const val ARCHIVED = "ARCHIVED"
    val ALL = listOf(DRAFT, OPEN, CLOSED, ARCHIVED)
}
object VisitStatus {
    const val PLANNED = "PLANNED"; const val CHECKED_IN = "CHECKED_IN"; const val FINISHED = "FINISHED"; const val CANCELLED = "CANCELLED"; const val ARCHIVED = "ARCHIVED"
    val ALL = listOf(PLANNED, CHECKED_IN, FINISHED, CANCELLED, ARCHIVED)
}
object TaskStatus {
    const val PENDING = "PENDING"; const val QUEUED = "QUEUED"; const val IN_PROGRESS = "IN_PROGRESS"; const val COMPLETED = "COMPLETED"; const val CANCELLED = "CANCELLED"; const val SKIPPED = "SKIPPED"
    val ALL = listOf(PENDING, QUEUED, IN_PROGRESS, COMPLETED, CANCELLED, SKIPPED)
}
object ExecutionStatus {
    const val QUEUED = "QUEUED"; const val IN_PROGRESS = "IN_PROGRESS"; const val COMPLETED = "COMPLETED"; const val ABORTED = "ABORTED"
    val ALL = listOf(QUEUED, IN_PROGRESS, COMPLETED, ABORTED)
}

/** 其餘共用列舉（值依 V2000_003_checks.sql）。 */
object V2Enums {
    val RULESET_STATUS = listOf("DRAFT", "APPROVED", "RETIRED", "ARCHIVE")
    val FLOW_MODE = listOf("ADVANCED", "LEGACY_COMPAT", "ARCHIVE")
    val VARIANT_CODE = listOf("UNKNOWN", "GENERAL", "ABDOMEN")
    val SOURCE_KIND = listOf("LIVE", "LEGACY_IMPORT")
    val FLOW_ROLE = listOf("FIRST", "NORMAL", "LAST")
    val EXAM_KIND = listOf("EXAM", "SERVICE")
    val FASTING_MODE = listOf("UNKNOWN", "NONE", "REQUIRED")
}

/** 已實作的場次列表回應（GET /api/v2/sessions）。 */
data class V2SessionPage(val items: List<V2Session>, val total: Long, val page: Int, val size: Int)

/** 已實作的同版集合回應（GET /api/v2/rulesets/{versionCode}/…）。 */
data class V2Collection<T>(val versionCode: String, val rulesetStatus: String, val previewOnly: Boolean, val items: List<T>, val total: Long)

/** 保守開關：DRAFT、規則未核可或 readiness 未回報可用時一律不可登記／執行（即使旗標矛盾）。最終裁決在伺服器。 */
fun V2Session.canRegisterVisit(): Boolean =
    status == SessionStatus.OPEN && readiness.rulesetStatus == "APPROVED" && readiness.canRegisterVisit

fun V2Session.canExecute(): Boolean =
    status == SessionStatus.OPEN && readiness.rulesetStatus == "APPROVED" && readiness.canExecute

/** 對齊已實作 CheckpointResponse 的部分欄位（locationName 取自同版 location）。 */
data class V2Checkpoint(val checkpointId: String, val checkpointCode: String, val checkpointName: String, val locationName: String?)

/** 對齊已實作 OfferingResponse 的部分欄位。 */
data class V2Offering(val offeringId: String, val examDefId: String, val checkpointId: String, val examCode: String, val checkpointCode: String)

/** Demo 業務規則拒絕（對應未來 API 的 409／422）；message 為可直接顯示的繁中說明。 */
class V2RuleException(val code: String, message: String) : RuntimeException(message)
