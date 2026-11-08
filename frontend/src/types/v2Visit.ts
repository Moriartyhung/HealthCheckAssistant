/**
 * V2 受檢者登記（Visit）、檢查項目（Task）、執行紀錄（Execution）的前端型別。
 *
 * 【暫定，非最終 API 契約】
 * - 欄位依 docs/v2/phase-02f/03_frontend_shared_api_contract.md 的草案：ID、revision、occurrenceNo、attemptNo 一律用十進位字串；
 *   Visit 不含姓名。狀態值依 V2000_003_checks.sql。
 * - Web 與 Android 共用 docs/v2/contracts/v2-enums.json，由單元測試比對兩端是否一致。
 * - Visit／Task 唯讀 DTO 已對齊後端；正式 Web 呼叫仍未開放。Execution／寫入維持草案。
 */
export type {V2Session, SessionReadiness, SessionPage} from '../api/v2SessionApi'

export const SESSION_STATUSES = ['DRAFT', 'OPEN', 'CLOSED', 'ARCHIVED'] as const
export const RULESET_STATUSES = ['DRAFT', 'APPROVED', 'RETIRED', 'ARCHIVE'] as const
export const VISIT_STATUSES = ['PLANNED', 'CHECKED_IN', 'FINISHED', 'CANCELLED', 'ARCHIVED'] as const
export const FLOW_MODES = ['ADVANCED', 'LEGACY_COMPAT', 'ARCHIVE'] as const
export const TASK_STATUSES = ['PENDING', 'QUEUED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED', 'SKIPPED'] as const
export const VARIANT_CODES = ['UNKNOWN', 'GENERAL', 'ABDOMEN'] as const
export const SOURCE_KINDS = ['LIVE', 'LEGACY_IMPORT'] as const
export const EXECUTION_STATUSES = ['QUEUED', 'IN_PROGRESS', 'COMPLETED', 'ABORTED'] as const
export const FLOW_ROLES = ['FIRST', 'NORMAL', 'LAST'] as const
export const EXAM_KINDS = ['EXAM', 'SERVICE'] as const
export const FASTING_MODES = ['UNKNOWN', 'NONE', 'REQUIRED'] as const

export type SessionStatusCode = typeof SESSION_STATUSES[number]
export type RulesetStatus = typeof RULESET_STATUSES[number]
export type VisitStatus = typeof VISIT_STATUSES[number]
export type FlowMode = typeof FLOW_MODES[number]
export type TaskStatus = typeof TASK_STATUSES[number]
export type VariantCode = typeof VARIANT_CODES[number]
export type SourceKind = typeof SOURCE_KINDS[number]
export type ExecutionStatus = typeof EXECUTION_STATUSES[number]
export type FlowRole = typeof FLOW_ROLES[number]
export type ExamKind = typeof EXAM_KINDS[number]
export type FastingMode = typeof FASTING_MODES[number]

/** 對齊已實作的 ExamDefinitionResponse。 */
export interface ExamDefinition {
  rulesetId: string; examDefId: string; examCode: string; examName: string
  kind: ExamKind; flowRole: FlowRole; fastingMode: FastingMode; minFastSec: number | null
}
/** 對齊已實作 CheckpointResponse 的部分欄位（locationName 取自同版 location）。 */
export interface Checkpoint { checkpointId: string; checkpointCode: string; checkpointName: string; locationName: string | null }
/** 對齊已實作 OfferingResponse 的部分欄位。 */
export interface Offering { offeringId: string; examDefId: string; checkpointId: string; examCode: string; checkpointCode: string }

/** HC_VISIT 唯讀 DTO；沒有姓名欄位。 */
export interface Visit {
  visitId: string; sessionId: string; rulesetId: string; patientId: string; occurrenceNo: string
  flowMode: FlowMode; status: VisitStatus; arrivalSeq: string | null
  checkedInAt: string | null; releaseAt: string | null; dueAt: string | null
  mobilityProfile: string | null; rowVersion: string
}
/** HC_VISIT_EXAM 唯讀 DTO（附同版 examCode／examName）。 */
export interface Task {
  taskId: string; visitId: string; sessionId: string; rulesetId: string; examDefId: string
  examCode: string; examName: string; occurrenceNo: string; variantCode: VariantCode; required: boolean
  status: TaskStatus; earliestStartAt: string | null; latestEndAt: string | null; completedAt: string | null
  sourceKind: SourceKind; rowVersion: string
}
/** 【草案】HC_EXECUTION。 */
export interface Execution {
  executionId: string; taskId: string; visitId: string; sessionId: string; rulesetId: string; examDefId: string
  offeringId: string | null; attemptNo: string; status: ExecutionStatus
  queuedAt: string | null; startedAt: string | null; endedAt: string | null
  sourceKind: SourceKind; rowVersion: string
}
/** 後端分頁 envelope，保留父層版本與分頁資訊（空頁亦有）。 */
export interface VisitPage {
  sessionId: string; rulesetId: string; versionCode: string
  items: Visit[]; total: number; page: number; size: number
}
export interface TaskPage extends Omit<VisitPage, 'items'> { visitId: string; items: Task[] }
/** 僅供 UI 的明確組合模型；後端 Visit DTO 不內嵌 tasks。 */
export interface VisitDetail extends Visit { tasks: Task[] }

export const VISIT_FIELDS = ['visitId', 'sessionId', 'rulesetId', 'patientId', 'occurrenceNo', 'flowMode', 'status', 'arrivalSeq', 'checkedInAt', 'releaseAt', 'dueAt', 'mobilityProfile', 'rowVersion'] as const satisfies readonly (keyof Visit)[]
export const TASK_FIELDS = ['taskId', 'visitId', 'sessionId', 'rulesetId', 'examDefId', 'examCode', 'examName', 'occurrenceNo', 'variantCode', 'required', 'status', 'earliestStartAt', 'latestEndAt', 'completedAt', 'sourceKind', 'rowVersion'] as const satisfies readonly (keyof Task)[]
export const EXECUTION_FIELDS = ['executionId', 'taskId', 'visitId', 'sessionId', 'rulesetId', 'examDefId', 'offeringId', 'attemptNo', 'status', 'queuedAt', 'startedAt', 'endedAt', 'sourceKind', 'rowVersion'] as const satisfies readonly (keyof Execution)[]

/** 【草案】登記時的單一檢查需求（02E-2 W03 examRequirements）。 */
export interface ExamRequirementInput {
  examCode: string; occurrenceNo: string; variantCode: VariantCode; required: boolean
  earliestStartAt: string | null; latestEndAt: string | null
}
/** 【草案】登記輸入（02E-2 W03）；demandSourceRef 的持久化方式尚未核定。 */
export interface CreateVisitInput {
  patientId: string; occurrenceNo: string; releaseAt: string | null; dueAt: string | null
  mobilityProfile: string | null; demandSourceRef: string | null; examRequirements: ExamRequirementInput[]
}
/** 【未核定】顯示用的受檢者名冊；正式資料來源待確認。 */
export interface PatientOption { patientId: string; patientName: string }
