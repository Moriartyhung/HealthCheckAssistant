/**
 * V2 Plan-Store API（P1–P4）的用戶端契約與 HTTP 實作，對齊後端 OraclePlanStoreApiController／OraclePlanStoreApiService。
 *
 * - P1 GET  /api/v2/sessions/{sessionId}/plan-state            → PlanState
 * - P4 GET  /api/v2/tasks/{taskId}/executions                  → TaskExecutions
 * - P2 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start   → TaskCommandResult
 * - P3 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete→ TaskCommandResult
 *
 * P2／P3 以 taskId 為鍵、沒有本文（時間取自伺服器時鐘），需要標頭 Idempotency-Key、X-HC-State-Rev，
 * 可選 X-HC-Plan-Version，以及 GET /api/v2/plan-store/csrf 取得的 CSRF token（標頭 X-HC-V2-CSRF）。
 *
 * 啟用控制：每個方法呼叫前先查 V2_ENDPOINTS[*].frontendAvailable；未開放時直接拒絕（NOT_AVAILABLE），不送任何請求。
 * A1 時點 P1–P4 全部未開放（後端只在 Plan-Store profile 提供），A2 起才在本機展示 profile 開放。
 * V2.1 W1：P1–P6 開放給三角色整合展示頁。P5／P6 只在本機展示模式存在（A3），同樣無本文、帶 X-HC-State-Rev 與 CSRF。
 */
import {v2LocalEnabled} from '../v2ReadonlyApi'
import {V2_ENDPOINTS, type V2EndpointKey} from './plannedEndpoints'
import {
  ID_PATTERN as ID, invalidResponse as invalid, KEY_PATTERN as KEY, parseCommandResult, parsePlanActivation, parsePlanState,
  parseReplanCandidate, parseTaskExecutions, PLAN_STORE_HEADERS, record, type PlanActivation, type PlanState, type ReplanCandidate,
  type TaskCommand, type TaskCommandResult, type TaskExecutions, VERSION_PATTERN as VERSION,
} from './planStoreContract'
import {fromHttpStatus, notAvailable, V2ApiError} from './v2Errors'

export * from './planStoreContract'

// ---------------------------------------------------------------- HTTP client

export interface PlanStoreClient {
  planState(sessionId: string, signal?: AbortSignal): Promise<PlanState>
  taskExecutions(taskId: string, signal?: AbortSignal): Promise<TaskExecutions>
  startTask(command: TaskCommand, signal?: AbortSignal): Promise<TaskCommandResult>
  completeTask(command: TaskCommand, signal?: AbortSignal): Promise<TaskCommandResult>
  /** P5：伺服器產生重排候選（求解與 Java 驗算，不套用）。stateRev 取自最近一次 P1。 */
  replan(sessionId: string, stateRev: number, signal?: AbortSignal): Promise<ReplanCandidate>
  /** P6：套用 P5 產生、仍然有效的候選。 */
  activatePlan(sessionId: string, version: string, stateRev: number, signal?: AbortSignal): Promise<PlanActivation>
}
export interface PlanStoreClientOptions {
  /** 預設依 V2_ENDPOINTS[*].frontendAvailable；只有測試會覆寫。 */
  available?: (key: V2EndpointKey) => boolean
  /** 預設 crypto.randomUUID()；必須符合後端的 [A-Za-z0-9._:-]{1,64}。 */
  idempotencyKey?: () => string
}

const blocked = (key: V2EndpointKey) => {
  const endpoint = V2_ENDPOINTS[key]
  return notAvailable(`${endpoint.id} ${endpoint.method} ${endpoint.path}`, endpoint.note)
}

export function createPlanStoreClient(username: string, password: string, options: PlanStoreClientOptions = {}): PlanStoreClient {
  const basic = `Basic ${btoa(Array.from(new TextEncoder().encode(`${username}:${password}`), byte => String.fromCharCode(byte)).join(''))}`
  return createPlanStoreClientWithAuthorization(basic, options)
}

/** V2.2：以一鍵登入取得的 `Bearer <token>`（或其他現成的 Authorization 值）建立客戶端。 */
export function createPlanStoreClientWithAuthorization(authorization: string, options: PlanStoreClientOptions = {}): PlanStoreClient {
  if (!v2LocalEnabled()) throw new V2ApiError('FORBIDDEN', '僅限本機 Vite 開發；正式建置不提供測試認證。', 403)
  const available = options.available ?? ((key: V2EndpointKey) => V2_ENDPOINTS[key].frontendAvailable)
  const newKey = options.idempotencyKey ?? (() => crypto.randomUUID())

  async function send(method: 'GET' | 'POST', path: string, signal: AbortSignal | undefined, extra: Record<string, string> = {}): Promise<unknown> {
    if (!v2LocalEnabled()) throw new V2ApiError('FORBIDDEN', '僅限本機 Vite 開發；正式建置不提供測試認證。', 403)
    const headers = new Headers({Accept: 'application/json', Authorization: authorization, ...extra})
    let response: Response
    try {
      // POST 一律沒有本文：後端看到本文會直接拒絕（400）。
      response = await fetch(path, {method, signal, headers, credentials: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer'})
    } catch (error) {
      if (signal?.aborted) throw error
      throw fromHttpStatus(0)
    }
    const body: unknown = await response.json().catch(() => null)
    if (!response.ok) throw fromHttpStatus(response.status, body)
    if (body === null) throw invalid()
    return body
  }
  const seg = (value: string) => { if (!ID.test(value)) throw new V2ApiError('INVALID', '識別碼格式不正確。', 400); return encodeURIComponent(value) }

  async function csrfToken(signal?: AbortSignal): Promise<string> {
    const token = await send('GET', V2_ENDPOINTS.planStoreCsrf.path, signal)
    if (!record(token) || token.headerName !== PLAN_STORE_HEADERS.csrf || typeof token.token !== 'string' || !token.token) throw invalid()
    return token.token
  }
  const stateRevHeader = (stateRev: number) => {
    if (!Number.isSafeInteger(stateRev) || stateRev < 0) throw new V2ApiError('INVALID', '缺少排程狀態版本，請先重新查詢排程。', 400)
    return String(stateRev)
  }

  async function command(action: 'start' | 'complete', cmd: TaskCommand, signal?: AbortSignal): Promise<TaskCommandResult> {
    const key: V2EndpointKey = action === 'start' ? 'startTask' : 'completeTask'
    if (!available(key) || !available('planStoreCsrf')) throw blocked(key)
    const path = `/api/v2/sessions/${seg(cmd.sessionId)}/tasks/${seg(cmd.taskId)}/${action}`
    if (!cmd.guard || !Number.isSafeInteger(cmd.guard.stateRev) || cmd.guard.stateRev < 0
      || (cmd.guard.planVersion !== null && !VERSION.test(cmd.guard.planVersion)))
      throw new V2ApiError('INVALID', '缺少排程狀態版本，請先重新查詢排程。', 400)
    const idempotencyKey = cmd.idempotencyKey ?? newKey()
    if (!KEY.test(idempotencyKey)) throw new V2ApiError('INVALID', '冪等鍵格式不正確。', 400)
    const headers: Record<string, string> = {
      [PLAN_STORE_HEADERS.idempotencyKey]: idempotencyKey,
      [PLAN_STORE_HEADERS.stateRev]: String(cmd.guard.stateRev),
      [PLAN_STORE_HEADERS.csrf]: await csrfToken(signal),
    }
    if (cmd.guard.planVersion !== null) headers[PLAN_STORE_HEADERS.planVersion] = cmd.guard.planVersion
    return parseCommandResult(await send('POST', path, signal, headers), cmd.sessionId, cmd.taskId)
  }

  return {
    async planState(sessionId, signal) {
      if (!available('planState')) throw blocked('planState')
      return parsePlanState(await send('GET', `/api/v2/sessions/${seg(sessionId)}/plan-state`, signal), sessionId)
    },
    async taskExecutions(taskId, signal) {
      if (!available('listExecutions')) throw blocked('listExecutions')
      return parseTaskExecutions(await send('GET', `/api/v2/tasks/${seg(taskId)}/executions`, signal), taskId)
    },
    startTask: (cmd, signal) => command('start', cmd, signal),
    completeTask: (cmd, signal) => command('complete', cmd, signal),
    async replan(sessionId, stateRev, signal) {
      if (!available('replan') || !available('planStoreCsrf')) throw blocked('replan')
      const path = `/api/v2/sessions/${seg(sessionId)}/replans`
      const rev = stateRevHeader(stateRev)
      const headers = {[PLAN_STORE_HEADERS.stateRev]: rev, [PLAN_STORE_HEADERS.csrf]: await csrfToken(signal)}
      return parseReplanCandidate(await send('POST', path, signal, headers), sessionId)
    },
    async activatePlan(sessionId, version, stateRev, signal) {
      if (!available('activatePlan') || !available('planStoreCsrf')) throw blocked('activatePlan')
      if (!VERSION.test(version)) throw new V2ApiError('INVALID', '候選版本格式不正確。', 400)
      const path = `/api/v2/sessions/${seg(sessionId)}/plans/${encodeURIComponent(version)}/activate`
      const rev = stateRevHeader(stateRev)
      const headers = {[PLAN_STORE_HEADERS.stateRev]: rev, [PLAN_STORE_HEADERS.csrf]: await csrfToken(signal)}
      return parsePlanActivation(await send('POST', path, signal, headers), sessionId, version)
    },
  }
}
