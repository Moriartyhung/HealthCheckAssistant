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
export interface TaskCommand { sessionId: string; taskId: string; guard: TaskCommandGuard | null }

export const PLAN_STORE_FIELDS = {
  planState: ['sessionId', 'revision', 'epochAt', 'active', 'planBasis', 'replanPending', 'completed', 'inProgress'],
  plan: ['version', 'parentVersion', 'runId', 'solverStatus', 'javaValidation', 'slots'],
  slot: ['taskId', 'offeringId', 'startSec', 'endSec'],
  execution: ['taskId', 'status', 'planVersion', 'plannedSlot', 'startedSec', 'completedSec'],
  taskExecutions: ['taskId', 'sessionId', 'revision', 'status', 'executions'],
  command: ['sessionId', 'taskId', 'outcome', 'revision', 'actualSec'],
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
