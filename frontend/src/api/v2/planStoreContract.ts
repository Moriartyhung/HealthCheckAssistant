/**
 * V2 Plan-Store API（P1–P4）的型別、欄位與回應驗證，對齊後端 OraclePlanStoreApiService。
 * 只有資料定義與純函式，不碰網路與帳密；HTTP 實作在 planStoreApi.ts。Demo 與共用頁面只能引用本檔。
 */
import {V2ApiError} from './v2Errors'

export const PLAN_STORE_HEADERS = {
  stateRev: 'X-HC-State-Rev', planVersion: 'X-HC-Plan-Version', idempotencyKey: 'Idempotency-Key', csrf: 'X-HC-V2-CSRF',
} as const

export interface PlanSlot { taskId: string; offeringId: string; startSec: number; endSec: number }
export interface PlanView {
  version: string; parentVersion: string | null; runId: string | null; solverStatus: string | null; javaValidation: string | null
  slots: PlanSlot[]
}
/** 一筆執行：所在的計畫時段與實際時間（相對場次 epoch 的秒數）。 */
export interface ExecutionView {
  taskId: string; status: string; planVersion: string | null; plannedSlot: PlanSlot | null; startedSec: number; completedSec: number | null
}
export interface PlanState {
  /** 場次開始時間（ISO 8601）；場次沒有開始時間時為 null。 */
  sessionId: string; revision: number; epochAt: string | null; active: PlanView | null; planBasis: number; replanPending: boolean
  completed: ExecutionView[]; inProgress: ExecutionView[]
}
export interface TaskExecutions { taskId: string; sessionId: string; revision: number; status: string; executions: ExecutionView[] }
export type TaskCommandOutcome = 'APPLIED' | 'REPLAYED'
export interface TaskCommandResult { sessionId: string; taskId: string; outcome: TaskCommandOutcome; revision: number; actualSec: number }
/** P2／P3 的樂觀鎖：stateRev 取自最近一次 P1／P4 的 revision；planVersion 為目前計畫版本（可省略）。 */
export interface TaskCommandGuard { stateRev: number; planVersion: string | null }
/**
 * idempotencyKey：省略時每次送出產生新的鍵；網路中斷後「重送」要沿用上一次的鍵，伺服器才會回 REPLAYED 而不是重複記錄。
 */
export interface TaskCommand { sessionId: string; taskId: string; guard: TaskCommandGuard | null; idempotencyKey?: string }
/** V2.1 A3 P5：伺服器求解並經 Java 驗算的重排候選（未套用、未發布）。 */
export interface ReplanCandidate {
  sessionId: string; outcome: 'CANDIDATE_READY'; baseRevision: number; baseVersion: string | null; candidateVersion: string
  solverStatus: string | null; javaValidation: 'PASSED'; slots: PlanSlot[]
}
/** V2.1 A3 P6：套用候選後的新版本與 revision。 */
export interface PlanActivation { sessionId: string; outcome: 'ACTIVATED'; version: string; parentVersion: string | null; revision: number }

export const PLAN_STORE_FIELDS = {
  planState: ['sessionId', 'revision', 'epochAt', 'active', 'planBasis', 'replanPending', 'completed', 'inProgress'],
  plan: ['version', 'parentVersion', 'runId', 'solverStatus', 'javaValidation', 'slots'],
  slot: ['taskId', 'offeringId', 'startSec', 'endSec'],
  execution: ['taskId', 'status', 'planVersion', 'plannedSlot', 'startedSec', 'completedSec'],
  taskExecutions: ['taskId', 'sessionId', 'revision', 'status', 'executions'],
  command: ['sessionId', 'taskId', 'outcome', 'revision', 'actualSec'],
  replan: ['dataClass', 'publicationStatus', 'sessionId', 'outcome', 'baseRevision', 'baseVersion', 'candidateVersion', 'solverStatus', 'javaValidation', 'slots'],
  activation: ['dataClass', 'sessionId', 'outcome', 'version', 'parentVersion', 'revision'],
} as const

// ---------------------------------------------------------------- validation (same patterns as the backend)

export const ID_PATTERN = /^[1-9][0-9]{0,18}$/
export const KEY_PATTERN = /^[A-Za-z0-9._:-]{1,64}$/
export const VERSION_PATTERN = /^[A-Za-z0-9._:-]{1,80}$/
const ID = ID_PATTERN
const VERSION = VERSION_PATTERN
const CODE = /^[A-Z][A-Z0-9_]{0,31}$/
export const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value)
export const invalidResponse = () => new V2ApiError('SERVER', 'V2 服務回傳的資料格式不正確，已停止處理。', 500, 'INVALID_RESPONSE')
const id = (value: unknown): string => { if (typeof value !== 'string' || !ID.test(value)) throw invalidResponse(); return value }
const int = (value: unknown): number => { if (typeof value !== 'number' || !Number.isInteger(value) || value < 0 || value > 2147483647) throw invalidResponse(); return value }
const revision = (value: unknown): number => { if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0) throw invalidResponse(); return value }
const code = (value: unknown): string => { if (typeof value !== 'string' || !CODE.test(value)) throw invalidResponse(); return value }
const optional = (value: unknown): string | null => {
  if (value === null || value === undefined) return null
  if (typeof value !== 'string' || value.length > 128) throw invalidResponse()
  return value
}
const list = <T>(value: unknown, item: (v: unknown) => T): T[] => { if (!Array.isArray(value)) throw invalidResponse(); return value.map(item) }

function slot(value: unknown): PlanSlot {
  if (!record(value)) throw invalidResponse()
  const startSec = int(value.startSec), endSec = int(value.endSec)
  if (endSec < startSec) throw invalidResponse()
  return {taskId: id(value.taskId), offeringId: id(value.offeringId), startSec, endSec}
}
function plan(value: unknown): PlanView | null {
  if (value === null) return null
  if (!record(value) || typeof value.version !== 'string' || !VERSION.test(value.version)) throw invalidResponse()
  return {version: value.version, parentVersion: optional(value.parentVersion), runId: optional(value.runId),
    solverStatus: optional(value.solverStatus), javaValidation: optional(value.javaValidation), slots: list(value.slots, slot)}
}
function execution(value: unknown): ExecutionView {
  if (!record(value)) throw invalidResponse()
  const completedSec = value.completedSec === null || value.completedSec === undefined ? null : int(value.completedSec)
  const startedSec = int(value.startedSec)
  if (completedSec !== null && completedSec < startedSec) throw invalidResponse()
  return {taskId: id(value.taskId), status: code(value.status), planVersion: optional(value.planVersion),
    plannedSlot: value.plannedSlot === null || value.plannedSlot === undefined ? null : slot(value.plannedSlot), startedSec, completedSec}
}

export function parsePlanState(value: unknown, expectedSessionId: string): PlanState {
  if (!record(value) || value.sessionId !== expectedSessionId || typeof value.replanPending !== 'boolean') throw invalidResponse()
  return {sessionId: id(value.sessionId), revision: revision(value.revision), epochAt: optional(value.epochAt), active: plan(value.active ?? null),
    planBasis: int(value.planBasis), replanPending: value.replanPending, completed: list(value.completed, execution), inProgress: list(value.inProgress, execution)}
}
export function parseTaskExecutions(value: unknown, expectedTaskId: string): TaskExecutions {
  if (!record(value) || value.taskId !== expectedTaskId) throw invalidResponse()
  const executions = list(value.executions, execution)
  if (executions.some(item => item.taskId !== expectedTaskId)) throw invalidResponse()
  return {taskId: id(value.taskId), sessionId: id(value.sessionId), revision: revision(value.revision), status: code(value.status), executions}
}
export function parseCommandResult(value: unknown, sessionId: string, taskId: string): TaskCommandResult {
  if (!record(value) || value.sessionId !== sessionId || value.taskId !== taskId || (value.outcome !== 'APPLIED' && value.outcome !== 'REPLAYED')) throw invalidResponse()
  return {sessionId, taskId, outcome: value.outcome, revision: revision(value.revision), actualSec: int(value.actualSec)}
}
/** P5：只接受合成、未發布、Java 驗算通過的候選；任何一項不符就拒絕整個回應。 */
export function parseReplanCandidate(value: unknown, sessionId: string): ReplanCandidate {
  if (!record(value) || value.dataClass !== 'SYNTHETIC' || value.publicationStatus !== 'NOT_PUBLISHED' || value.sessionId !== sessionId
    || value.outcome !== 'CANDIDATE_READY' || value.javaValidation !== 'PASSED'
    || typeof value.candidateVersion !== 'string' || !VERSION.test(value.candidateVersion)
    || !(value.baseVersion === null || (typeof value.baseVersion === 'string' && VERSION.test(value.baseVersion)))) throw invalidResponse()
  const slots = list(value.slots, slot)
  if (new Set(slots.map(item => item.taskId)).size !== slots.length) throw invalidResponse()
  return {sessionId, outcome: 'CANDIDATE_READY', baseRevision: revision(value.baseRevision), baseVersion: value.baseVersion as string | null,
    candidateVersion: value.candidateVersion, solverStatus: optional(value.solverStatus), javaValidation: 'PASSED', slots}
}
/** P6：套用的版本必須是要求的候選版本。 */
export function parsePlanActivation(value: unknown, sessionId: string, version: string): PlanActivation {
  if (!record(value) || value.dataClass !== 'SYNTHETIC' || value.sessionId !== sessionId || value.outcome !== 'ACTIVATED'
    || value.version !== version) throw invalidResponse()
  const parentVersion = optional(value.parentVersion)
  if (parentVersion !== null && !VERSION.test(parentVersion)) throw invalidResponse()
  return {sessionId, outcome: 'ACTIVATED', version, parentVersion, revision: revision(value.revision)}
}
