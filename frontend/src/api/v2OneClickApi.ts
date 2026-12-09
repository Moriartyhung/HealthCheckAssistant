/**
 * V2.2 一鍵登入與初排比較 API 用戶端，對齊 docs/V2.2_BACKEND_HANDOFF.md。
 *
 * - 登入：POST /api/v2/scheduler-demo/integrated/login（Web）、.../mobile/login（Android）。
 *   請求帶 X-HC-Demo-Login: synthetic，回應的 accessToken 之後以 Authorization: Bearer 送出。
 * - 初排比較：GET/POST .../integrated/initial-comparison；套用 POST .../integrated/apply 需帶 X-HC-Demo-Plan-Version。
 * - 寫入命令（POST）需先 GET /api/v2/scheduler-demo/csrf，並以 X-HC-SCHEDULER-CSRF 送出。
 *
 * 此模組只處理本機合成場次；不保存帳密，token 只存在呼叫端記憶體中。
 */
import {v2LocalEnabled} from './v2ReadonlyApi'
import {createIntegratedDemoApi, type IntegratedDemoApi} from './v2SchedulerIntegratedDemoApi'

export type OneClickRole = 'ADMIN' | 'STAFF' | 'PATIENT'

export interface OneClickSession {
  accessToken: string
  expiresAt: string
  role: OneClickRole
  subject: string | null
}

export type ComparisonStatus = 'NOT_REQUESTED' | 'RUNNING' | 'READY' | 'APPLIED' | 'FAILED'
export type ComparisonPhase = 'SUBMITTED' | 'PREPARING' | 'SOLVING' | 'VALIDATING' | 'DONE' | 'FAILED'

export interface ComparisonProgress {
  kind: string
  phase: ComparisonPhase
  startedAt: string
  finishedAt: string | null
  elapsedMs: number
  serverTime: string
  currentStrategy: string | null
  completedStrategies: number | null
  totalStrategies: number | null
}

export interface ComparisonMetrics {
  makespanSec: number
  averageWaitingSec: number
  maxWaitingSec: number
  totalWaitingSec: number
  tardyVisits: number
  totalTardinessSec: number
  averageVisitDurationSec: number
  totalTravelSec: number
  averageTravelSec: number
  /** 各站使用率（後端為 Map<stationId, BigDecimal>）。 */
  stationUtilizationPercent: Record<string, number | null>
}

export interface ComparisonAssignment {
  patientId: string
  taskId: string
  occurrenceNo: number
  offeringId: string
  examId: string
  examName: string
  stationId: string
  stationName: string
  startSec: number
  endSec: number
}

export interface ComparisonResult {
  strategy: string
  objective: string
  status: string
  javaValidation: string
  errorCode: string | null
  inputHash: string
  objectiveValue: string | null
  bestBound: string | null
  relativeGap: string | null
  optimalityProven: boolean
  elapsedMs: number
  solverRuntimeSec: string | null
  metrics: ComparisonMetrics | null
  makespanSavedSec: number | null
  improvementPercent: Record<string, string>
  /** V2.2：此策略以通過 Java 驗算的規則式基準作為 CP-SAT 起始解（solution hint）。 */
  warmStart?: boolean
  /** 此策略最小化的指標鍵（基準列為 null）。 */
  objectiveMetric?: string | null
  /** 基準在此目標上的分數與此方案的分數（秒，與 metrics 同定義）。 */
  baselineObjectiveValue?: number | null
  objectiveScore?: number | null
  /** 相對基準的目標改善率（%）；基準為 0 時為 null。 */
  objectiveImprovementPercent?: number | null
  /** V2.3：產生此方案的排程引擎（"V2.2" 或 "V2.3"）；基準列為 null。 */
  engine?: string | null
}

export interface ComparisonCandidate {
  candidateVersion: string | null
  assignments: ComparisonAssignment[]
  result: ComparisonResult
}

export interface InitialComparison {
  status: ComparisonStatus
  errorCode: string | null
  inputHash: string | null
  /** 場次事實雜湊；與進階分析實驗的快照雜湊相同即為同一份資料。 */
  snapshotHash?: string | null
  /** 初排比較使用的 CP-SAT worker 數。 */
  solverWorkers?: number | null
  progress: ComparisonProgress | null
  candidates: ComparisonCandidate[]
}

/** 後端回報的無效回應，或要求的操作無效（例如未登入、CSRF 失效）。 */
export class OneClickError extends Error {
  constructor(public readonly status: number, public readonly code?: string) {
    super(messageFor(status, code))
  }
}

function messageFor(status: number, code?: string): string {
  if (status === 0) return '無法連線至本機展示服務，請確認服務已啟動。'
  if (status === 401) return '登入已逾時，請重新登入。'
  if (status === 403) return '服務拒絕此操作，請重新登入後再試。'
  if (status === 409) return code === 'WORK_IN_PROGRESS'
    ? '排程正在處理中，請稍候。'
    : '排程狀態已變更，請重新查詢。'
  if (status === 429) return '排程服務正忙，請稍後再試。'
  if (status === 422) return '此操作的時間條件不符，請重新整理後再試。'
  if (status === 502) return '服務傳回無法辨識的資料，請稍後再試。'
  if (status === 404 && code === 'PATIENT_NOT_FOUND') return '找不到這位受檢者，請確認代碼後再試。'
  return '排程服務暫時無法使用，請稍後再試。'
}

const invalid = () => new OneClickError(502, 'INVALID_RESPONSE')
const record = (value: unknown): value is Record<string, unknown> =>
  !!value && typeof value === 'object' && !Array.isArray(value)
const text = (value: unknown): value is string => typeof value === 'string' && value.length > 0
const nullableText = (value: unknown): value is string | null => value === null || typeof value === 'string'
const count = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
const nullableCount = (value: unknown): value is number | null => value === null || count(value)
const instant = (value: unknown): value is string => text(value) && Number.isFinite(Date.parse(value))
const finite = (value: unknown): value is number => typeof value === 'number' && Number.isFinite(value)
const optionalCount = (value: unknown) => value === undefined || value === null || count(value)
/** 後端 BigDecimal 可能為數字或數字字串，改善率可為負。 */
const signedNumber = (value: unknown): number | null => {
  if (finite(value)) return value
  if (typeof value === 'string' && value.trim() !== '' && Number.isFinite(Number(value))) return Number(value)
  return null
}
const isSignedNumber = (value: unknown) => signedNumber(value) !== null

const COMPARISON_STATUSES: readonly ComparisonStatus[] = ['NOT_REQUESTED', 'RUNNING', 'READY', 'APPLIED', 'FAILED']
const COMPARISON_PHASES: readonly ComparisonPhase[] = ['SUBMITTED', 'PREPARING', 'SOLVING', 'VALIDATING', 'DONE', 'FAILED']

// ---------------------------------------------------------------- 登入

/** 一鍵登入。角色與受檢者代碼只由用戶端選擇，伺服器綁定 token 所屬的資料範圍。 */
export async function oneClickLogin(
  role: OneClickRole,
  options: {patientId?: string; baseUrl?: string; signal?: AbortSignal} = {},
): Promise<OneClickSession> {
  assertLocal()
  const body: Record<string, string> = {role}
  if (options.patientId !== undefined) body.patientId = options.patientId
  const value = await sendJson(`${options.baseUrl ?? ''}/api/v2/scheduler-demo/integrated/login`, {
    method: 'POST', headers: {'Content-Type': 'application/json', 'X-HC-Demo-Login': 'synthetic'},
    body: JSON.stringify(body), signal: options.signal,
  })
  if (!record(value) || value.tokenType !== 'Bearer' || !text(value.accessToken) || !instant(value.expiresAt)
    || value.role !== role || !(value.subject === null || text(value.subject))) throw invalid()
  return {accessToken: value.accessToken, expiresAt: value.expiresAt, role, subject: value.subject as string | null}
}

// ---------------------------------------------------------------- 回應驗證

export function readComparison(value: unknown): InitialComparison {
  if (!record(value) || !COMPARISON_STATUSES.includes(value.status as ComparisonStatus)
    || !nullableText(value.errorCode) || !nullableText(value.inputHash) || !Array.isArray(value.candidates)) throw invalid()
  const progress = value.progress === undefined || value.progress === null ? null : readProgress(value.progress)
  const candidates = value.candidates.map(readCandidate)
  const withVersion = candidates.filter(item => item.candidateVersion !== null)
  if (new Set(withVersion.map(item => item.candidateVersion)).size !== withVersion.length) throw invalid()
  if (value.status === 'READY' || value.status === 'APPLIED') {
    if (!withVersion.length || value.inputHash === null) throw invalid()
  }
  return {
    status: value.status as ComparisonStatus, errorCode: value.errorCode as string | null,
    inputHash: value.inputHash as string | null,
    snapshotHash: nullableText(value.snapshotHash) ? value.snapshotHash : null,
    solverWorkers: count(value.solverWorkers) ? value.solverWorkers : null,
    progress, candidates,
  }
}

function readProgress(value: unknown): ComparisonProgress {
  if (!record(value) || typeof value.kind !== 'string' || !COMPARISON_PHASES.includes(value.phase as ComparisonPhase)
    || !instant(value.startedAt) || !instant(value.serverTime) || !(value.finishedAt === null || instant(value.finishedAt))
    || !count(value.elapsedMs) || !nullableText(value.currentStrategy)
    || !nullableCount(value.completedStrategies) || !nullableCount(value.totalStrategies)
    || ((value.phase === 'DONE' || value.phase === 'FAILED') !== (value.finishedAt !== null))) throw invalid()
  return value as unknown as ComparisonProgress
}

function readCandidate(value: unknown): ComparisonCandidate {
  if (!record(value) || !(value.candidateVersion === null || text(value.candidateVersion))
    || !Array.isArray(value.assignments) || !record(value.result)) throw invalid()
  const result = value.result
  if (!text(result.strategy) || !text(result.status) || !text(result.javaValidation)
    || !nullableText(result.errorCode) || !text(result.inputHash) || !count(result.elapsedMs)
    || typeof result.optimalityProven !== 'boolean'
    || !(result.makespanSavedSec === null || finite(result.makespanSavedSec))
    || !(result.warmStart === undefined || typeof result.warmStart === 'boolean')
    || !(result.engine === undefined || nullableText(result.engine))
    || !(result.objectiveMetric === undefined || nullableText(result.objectiveMetric))
    || !optionalCount(result.baselineObjectiveValue) || !optionalCount(result.objectiveScore)
    || !(result.objectiveImprovementPercent === undefined || result.objectiveImprovementPercent === null
      || isSignedNumber(result.objectiveImprovementPercent))
    || !record(result.improvementPercent)) throw invalid()
  // 有效候選必須通過 Java 驗算，且有對應指標；候選失敗的列不得帶版本。
  if (value.candidateVersion !== null && (result.javaValidation !== 'PASSED' || result.metrics === null)) throw invalid()
  return {
    candidateVersion: value.candidateVersion as string | null,
    assignments: value.assignments.map(readAssignment),
    result: {...(result as unknown as ComparisonResult), metrics: result.metrics === null ? null : readMetrics(result.metrics),
      objectiveImprovementPercent: signedNumber(result.objectiveImprovementPercent)},
  }
}

const METRIC_KEYS = ['makespanSec', 'averageWaitingSec', 'maxWaitingSec', 'totalWaitingSec', 'tardyVisits', 'totalTardinessSec',
  'averageVisitDurationSec', 'totalTravelSec', 'averageTravelSec'] as const

/** 後端 BigDecimal 可能序列化為數字或數字字串；兩者都接受並轉為數字，其他格式一律拒絕。 */
function measure(value: unknown): number | null {
  if (typeof value === 'number') return Number.isFinite(value) ? value : null
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? parsed : null
  }
  return null
}

function readMetrics(value: unknown): ComparisonMetrics {
  if (!record(value)) throw invalid()
  const out: Record<string, unknown> = {}
  for (const key of METRIC_KEYS) {
    const parsed = measure(value[key])
    if (parsed === null || parsed < 0) throw invalid()
    out[key] = parsed
  }
  const utilization = value.stationUtilizationPercent
  const stations: Record<string, number | null> = {}
  if (utilization !== undefined && utilization !== null) {
    if (!record(utilization)) throw invalid()
    for (const [station, raw] of Object.entries(utilization)) {
      const parsed = raw === null ? null : measure(raw)
      if (raw !== null && parsed === null) throw invalid()
      stations[station] = parsed
    }
  }
  return {...(out as Omit<ComparisonMetrics, 'stationUtilizationPercent'>), stationUtilizationPercent: stations}
}

function readAssignment(value: unknown): ComparisonAssignment {
  if (!record(value) || !['patientId', 'taskId', 'offeringId', 'examId', 'examName', 'stationId', 'stationName']
    .every(key => text(value[key])) || !count(value.occurrenceNo) || !count(value.startSec) || !count(value.endSec)
    || value.startSec >= value.endSec) throw invalid()
  return value as unknown as ComparisonAssignment
}

// ---------------------------------------------------------------- 已登入的 HTTP 客戶端

export interface OneClickClient {
  comparison(signal?: AbortSignal): Promise<InitialComparison>
  startComparison(signal?: AbortSignal): Promise<InitialComparison>
  apply(candidateVersion: string, signal?: AbortSignal): Promise<unknown>
}

/**
 * 以單一角色的 token 建立客戶端。寫入請求會先取得排程 CSRF token；
 * 沒有取得 token 或伺服器回應格式不符時，直接拋出錯誤，不送出寫入。
 */
export function createOneClickClient(session: OneClickSession, baseUrl = ''): OneClickClient {
  const base = `${baseUrl}/api/v2/scheduler-demo/integrated`
  const bearer = `Bearer ${session.accessToken}`

  async function read(path: string, signal?: AbortSignal): Promise<unknown> {
    assertLocal()
    return sendJson(path, {method: 'GET', headers: {Authorization: bearer}, signal, cache: 'no-store'})
  }

  async function write(path: string, extra: Record<string, string> = {}, signal?: AbortSignal): Promise<unknown> {
    assertLocal()
    // CSRF 端點同樣需要登入；沒有 Bearer 時後端回 401＋Basic challenge，瀏覽器會跳出原生登入框。
    const csrf = await sendJson(`${baseUrl}/api/v2/scheduler-demo/csrf`,
      {method: 'GET', signal, cache: 'no-store', headers: {Authorization: bearer}})
    if (!record(csrf) || !text(csrf.token)) throw invalid()
    return sendJson(path, {
      method: 'POST', signal, cache: 'no-store',
      headers: {Authorization: bearer, 'X-HC-SCHEDULER-CSRF': csrf.token, ...extra},
    })
  }

  return {
    async comparison(signal) {
      return readComparison(await read(`${base}/initial-comparison`, signal))
    },
    async startComparison(signal) {
      return readComparison(await write(`${base}/initial-comparison`, {}, signal))
    },
    async apply(candidateVersion, signal) {
      if (!text(candidateVersion)) throw invalid()
      return write(`${base}/apply`, {'X-HC-Demo-Plan-Version': candidateVersion}, signal)
    },
  }
}

// ---------------------------------------------------------------- 場次檢視（Bearer）

export const bearerAuthorization = (session: OneClickSession) => `Bearer ${session.accessToken}`

/**
 * 以一鍵登入 token 存取既有的場次檢視 API（GET /integrated、/integrated/me、POST /integrated/retry…）。
 * 伺服器依 token 角色決定可用的路由；寫入前一律先取得排程 CSRF。
 */
export function createBearerIntegratedApi(session: OneClickSession, baseUrl = ''): IntegratedDemoApi {
  const base = `${baseUrl}/api/v2/scheduler-demo`
  const headersOf = (extra?: HeadersInit) => {
    const headers: Record<string, string> = {}
    new Headers(extra).forEach((value, key) => { headers[key] = value })
    headers.Authorization = bearerAuthorization(session)
    return headers
  }
  const request = (path: string, signal: AbortSignal, extra?: HeadersInit) => {
    assertLocal()
    return sendJson(base + path, {method: 'GET', headers: headersOf(extra), signal, cache: 'no-store'})
  }
  const submit = async (path: string, signal: AbortSignal, extra?: HeadersInit) => {
    assertLocal()
    const csrf = await sendJson(`${base}/csrf`,
      {method: 'GET', signal, cache: 'no-store', headers: {Authorization: bearerAuthorization(session)}})
    if (!record(csrf) || !text(csrf.token)) throw invalid()
    return sendJson(base + path, {method: 'POST', signal, cache: 'no-store',
      headers: {...headersOf(extra), 'X-HC-SCHEDULER-CSRF': csrf.token}})
  }
  return createIntegratedDemoApi(request, submit, invalid)
}

/** 401 代表 token 已失效（逾時或服務重啟），呼叫端應清除登入並重新登入。 */
export const sessionExpired = (error: unknown) =>
  (error instanceof OneClickError && error.status === 401)
  || (!!error && typeof error === 'object' && 'status' in error && (error as {status: unknown}).status === 401)

// ---------------------------------------------------------------- 共用

function assertLocal() {
  if (!v2LocalEnabled()) throw new OneClickError(403, 'LOCAL_ONLY')
}

async function sendJson(url: string, init: RequestInit): Promise<unknown> {
  let response: Response
  try {
    response = await fetch(url, {
      ...init, credentials: 'same-origin', redirect: 'error', referrerPolicy: 'no-referrer',
      headers: {Accept: 'application/json', ...(init.headers as Record<string, string> | undefined)},
    })
  } catch (failure) {
    if (failure instanceof DOMException && failure.name === 'AbortError') throw failure
    throw new OneClickError(0)
  }
  if (!response.ok) {
    let code: string | undefined
    try {
      const body: unknown = await response.json()
      if (record(body) && typeof body.code === 'string') code = body.code
    } catch {
      code = undefined
    }
    throw new OneClickError(response.status, code)
  }
  try {
    return await response.json()
  } catch {
    throw invalid()
  }
}
