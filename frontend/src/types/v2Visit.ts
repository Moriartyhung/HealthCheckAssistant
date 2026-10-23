/**
 * V2 受檢者登記（Visit）、檢查項目（Task）、執行紀錄（Execution）的前端型別。
 *
 * 【暫定，非最終 API 契約】
 * - 欄位名稱依 docs/v2/phase-02d/02_api_design.md 與 docs/v2/phase-02e/04_session_visit_api_plan.md 的「設計」。
 * - 狀態值依 docs/v2/phase-02b/V2000_003_checks.sql 的 CHECK 條件。
 * - 後端 Visit／Execution API 尚未實作，正式 DTO 待 Spring Boot 組員確認後再調整本檔。
 */
export type {V2Session, SessionReadiness} from '../api/v2SessionApi'

export type RulesetStatus = 'DRAFT' | 'APPROVED' | 'RETIRED' | 'ARCHIVE'
export type VisitStatus = 'PLANNED' | 'CHECKED_IN' | 'FINISHED' | 'CANCELLED' | 'ARCHIVED'
export type FlowMode = 'ADVANCED' | 'LEGACY_COMPAT' | 'ARCHIVE'
export type TaskStatus = 'PENDING' | 'QUEUED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED' | 'SKIPPED'
export type VariantCode = 'UNKNOWN' | 'GENERAL' | 'ABDOMEN'
export type SourceKind = 'LIVE' | 'LEGACY_IMPORT'
export type ExecutionStatus = 'QUEUED' | 'IN_PROGRESS' | 'COMPLETED' | 'ABORTED'
export type FlowRole = 'FIRST' | 'NORMAL' | 'LAST'
export type ExamKind = 'EXAM' | 'SERVICE'
export type FastingMode = 'UNKNOWN' | 'NONE' | 'REQUIRED'

/** 對齊已實作的 ExamDefinitionResponse。 */
export interface ExamDefinition {
  rulesetId: string; examDefId: string; examCode: string; examName: string
  kind: ExamKind; flowRole: FlowRole; fastingMode: FastingMode; minFastSec: number | null
}
/** 對齊已實作 CheckpointResponse 的部分欄位（locationName 取自同版 location）。 */
export interface Checkpoint { checkpointId: string; checkpointCode: string; checkpointName: string; locationName: string | null }
/** 對齊已實作 OfferingResponse 的部分欄位。 */
export interface Offering { offeringId: string; examDefId: string; checkpointId: string; examCode: string; checkpointCode: string }

/** 【暫定】HC_VISIT 欄位 + 02D VisitResponse 設計。patientName 是否提供待確認（DTO 清單 #1）。 */
export interface Visit {
  visitId: string; sessionId: string; rulesetId: string; patientId: string; patientName?: string | null
  occurrenceNo: number; flowMode: FlowMode; status: VisitStatus; arrivalSeq: string | null
  checkedInAt: string | null; releaseAt: string | null; dueAt: string | null
  mobilityProfile: string | null; rowVersion: string
}
/** 【暫定】HC_VISIT_EXAM 欄位 + 02D TaskResponse 設計（附同版 examCode／examName）。 */
export interface Task {
  taskId: string; visitId: string; sessionId: string; rulesetId: string; examDefId: string
  examCode: string; examName: string; occurrenceNo: number; variantCode: VariantCode; required: boolean
  status: TaskStatus; earliestStartAt: string | null; latestEndAt: string | null; completedAt: string | null
  sourceKind: SourceKind; rowVersion: string
}
/** 【暫定】HC_EXECUTION 欄位 + 02D ExecutionResponse 設計。 */
export interface Execution {
  executionId: string; taskId: string; visitId: string; sessionId: string; rulesetId: string; examDefId: string
  offeringId: string | null; attemptNo: number; status: ExecutionStatus
  queuedAt: string | null; startedAt: string | null; endedAt: string | null
  sourceKind: SourceKind; rowVersion: string
}
/** 【暫定】VisitDetailResponse = Visit + tasks；progress 形狀待確認（DTO 清單 #2），前端先自行計算。 */
export interface VisitDetail extends Visit { tasks: Task[] }

/** 【暫定】登記時的單一檢查需求（02E-2 W03 examRequirements 設計）。 */
export interface ExamRequirementInput {
  examCode: string; occurrenceNo: number; variantCode: VariantCode; required: boolean
  earliestStartAt: string | null; latestEndAt: string | null
}
/** 【暫定】登記輸入（02E-2 W03 設計）；demandSourceRef 的持久化方式尚未核定。 */
export interface CreateVisitInput {
  patientId: string; occurrenceNo: number; releaseAt: string | null; dueAt: string | null
  mobilityProfile: string | null; demandSourceRef: string | null; examRequirements: ExamRequirementInput[]
}
/** 【暫定】登記頁選擇受檢者用；資料來源待確認（DTO 清單 #11）。 */
export interface PatientOption { patientId: string; patientName: string }
