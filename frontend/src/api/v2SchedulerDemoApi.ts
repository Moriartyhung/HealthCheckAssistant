import {v2LocalEnabled} from './v2ReadonlyApi'
import {createSchedulerAnalyticsApi} from './v2SchedulerAnalyticsApi'
import {createDynamicDemoApi} from './v2SchedulerDynamicDemoApi'
import {createIntegratedDemoApi} from './v2SchedulerIntegratedDemoApi'

export const strategyLabels = {
  MIN_TOTAL_WAITING_TIME: '最小化總等待時間',
  MIN_MAKESPAN: '最小化場次完工時間',
  MIN_MAX_WAITING_TIME: '最小化最長等待時間',
  MIN_TOTAL_TARDINESS: '最小化總逾期時間',
} as const
export type SchedulerStrategy = keyof typeof strategyLabels

export interface SchedulerScenario {
  id: string
  label: string
  sessionLabel: string
  visitCount: number
  horizonSec: number
}
export interface SchedulerAssignment {
  visitId: string
  taskId: string
  checkpointId: string
  examCode: string
  startSec: number
  endSec: number
  orderNo: string
}
export interface SchedulerGroup {
  id: string
  label: string
  assignments: SchedulerAssignment[]
}
export interface SchedulerMetrics {
  totalWaitingSec: number
  averageWaitingSec: string
  maxWaitingSec: number
  makespanSec: number
  totalTardinessSec: number
  tardyVisits: number
}
export interface SchedulerResult {
  objectiveType: SchedulerStrategy
  solverStatus: string
  objectiveValue: string | null
  bestBound: string | null
  relativeGap: string | null
  runtimeSec: string | null
  inputHash: string
  javaValidation: 'PASSED' | 'REJECTED' | 'NOT_RUN'
  publicationStatus: 'NOT_PUBLISHED'
  errorCode: string | null
  metrics: SchedulerMetrics | null
  byVisit: SchedulerGroup[]
  byStation: SchedulerGroup[]
}
export interface SchedulerJob {
  id: string
  scenarioId: string
  status: 'RUNNING' | 'COMPLETED'
  results: SchedulerResult[]
  publicationStatus: 'NOT_PUBLISHED'
}

export class SchedulerDemoError extends Error {
  constructor(public readonly status: number, public readonly code?: string, public readonly operation?: 'submit') {
    const descriptions: Record<number, string> = {
      0: '無法連線至本機排程服務。請確認後端與 Vite 代理設定。',
      400: '排程請求無效。請重新選擇情境與策略後再試。',
      401: '測試帳密無效或已失效，請重新連線。',
      403: '服務拒絕此操作。請確認本機帳號權限後再試。',
      404: '找不到此排程情境或工作。請重新載入情境或執行求解。',
      409: '排程工作暫時無法受理，請稍後再試。',
      429: '排程服務正忙，請稍後再試。',
      502: '排程服務傳回無效的資料。',
      503: '本機排程展示尚未啟用或暫時無法使用。',
    }
    super(descriptions[status] ?? '排程服務暫時無法使用，請稍後再試。')
  }
}

const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value)
const string = (value: unknown): value is string => typeof value === 'string' && value.length > 0
const integer = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
const decimal = (value: unknown): value is string => typeof value === 'string' && /^-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(value)
const id = (value: unknown): value is string => typeof value === 'string' && /^[\w-]+$/.test(value)
const jobId = (value: unknown): value is string => typeof value === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(value)
const strategy = (value: unknown): value is SchedulerStrategy => typeof value === 'string' && Object.hasOwn(strategyLabels, value)
const invalidResponse = () => new SchedulerDemoError(502)

function scenario(value: unknown): value is SchedulerScenario {
  return record(value) && id(value.id) && string(value.label) && string(value.sessionLabel) && integer(value.visitCount)
    && integer(value.horizonSec) && value.horizonSec > 0
}

function assignment(value: unknown, horizon: number): value is SchedulerAssignment {
  return record(value) && string(value.visitId) && string(value.taskId) && string(value.checkpointId) && string(value.examCode)
    && typeof value.orderNo === 'string' && /^\d+$/.test(value.orderNo) && integer(value.startSec) && integer(value.endSec)
    && value.startSec < value.endSec && value.endSec <= horizon
}

function groups(value: unknown, horizon: number): value is SchedulerGroup[] {
  return Array.isArray(value) && value.every(group => record(group) && string(group.id) && string(group.label)
    && Array.isArray(group.assignments) && group.assignments.every(item => assignment(item, horizon)))
}

function metrics(value: unknown): value is SchedulerMetrics {
  return record(value) && decimal(value.averageWaitingSec)
    && ['totalWaitingSec', 'maxWaitingSec', 'makespanSec', 'totalTardinessSec', 'tardyVisits'].every(field => integer(value[field]))
}

function result(value: unknown, horizon: number): value is SchedulerResult {
  if (!(record(value) && strategy(value.objectiveType) && string(value.solverStatus)
    && ['objectiveValue', 'bestBound', 'relativeGap', 'runtimeSec'].every(field => value[field] === null || decimal(value[field]))
    && typeof value.inputHash === 'string' && /^[a-f0-9]{64}$/.test(value.inputHash)
    && (value.errorCode === null || string(value.errorCode))
    && (value.javaValidation === 'PASSED' || value.javaValidation === 'REJECTED' || value.javaValidation === 'NOT_RUN')
    && value.publicationStatus === 'NOT_PUBLISHED' && (value.metrics === null || metrics(value.metrics))
    && groups(value.byVisit, horizon) && groups(value.byStation, horizon))) return false
  if (value.solverStatus === 'FEASIBLE' || value.solverStatus === 'OPTIMAL') {
    return value.javaValidation === 'PASSED' && value.metrics !== null && value.byVisit.length > 0 && value.byStation.length > 0
  }
  return ['INFEASIBLE', 'UNKNOWN', 'CHECK_FAILED', 'TIMEOUT', 'SOLVER_ERROR'].includes(value.solverStatus)
    && value.javaValidation !== 'PASSED' && value.metrics === null && !value.byVisit.length && !value.byStation.length
}

function readJob(value: unknown, scenario: SchedulerScenario, expected: readonly SchedulerStrategy[], expectedJob?: string): SchedulerJob {
  if (!record(value) || !jobId(value.id) || (expectedJob !== undefined && value.id !== expectedJob)
    || value.scenarioId !== scenario.id || (value.status !== 'RUNNING' && value.status !== 'COMPLETED')
    || value.publicationStatus !== 'NOT_PUBLISHED' || !Array.isArray(value.results)
    || !value.results.every(item => result(item, scenario.horizonSec) && expected.includes(item.objectiveType))
    || new Set(value.results.map(item => item.objectiveType)).size !== value.results.length
    || new Set(value.results.map(item => item.inputHash)).size > 1
    || (value.status === 'COMPLETED' && value.results.length !== 0
      && value.results.length !== expected.length)) throw invalidResponse()
  return value as unknown as SchedulerJob
}

function pauseBetweenPolls(signal: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    if (signal.aborted) {
      reject(signal.reason)
      return
    }
    const timer = window.setTimeout(() => {
      signal.removeEventListener('abort', abort)
      resolve()
    }, 300)
    function abort() {
      window.clearTimeout(timer)
      reject(signal.reason)
    }
    signal.addEventListener('abort', abort, {once:true})
  })
}

let schedulerRequests = Promise.resolve()

function untilAbort<T>(pending: Promise<T>, signal: AbortSignal): Promise<T> {
  return new Promise((resolve, reject) => {
    const abort = () => reject(signal.reason)
    if (signal.aborted) abort()
    else signal.addEventListener('abort', abort, {once: true})
    void pending.then(resolve, reject).finally(() => signal.removeEventListener('abort', abort))
  })
}

export function createSchedulerDemoApi(username: string, password: string) {
  const bytes = new TextEncoder().encode(`${username}:${password}`)
  return createSchedulerDemoApiWithAuthorization(`Basic ${btoa(Array.from(bytes, byte => String.fromCharCode(byte)).join(''))}`)
}

/** V2.2: the same client with a ready-made Authorization value, such as the admin's one-click `Bearer` token. */
export function createSchedulerDemoApiWithAuthorization(authorization: string) {
  if (!v2LocalEnabled()) throw new SchedulerDemoError(403)

  async function send(path: string, signal: AbortSignal, extra?: HeadersInit, csrf?: string, body?: string): Promise<unknown> {
    if (!v2LocalEnabled()) throw new SchedulerDemoError(403)
    const headers = new Headers(extra)
    headers.set('Accept', 'application/json')
    headers.set('Authorization', authorization)
    if (csrf !== undefined) headers.set('X-HC-SCHEDULER-CSRF', csrf)
    let response: Response
    try {
      response = await fetch(`/api/v2/scheduler-demo${path}`, {
        method: csrf === undefined ? 'GET' : 'POST', ...(body === undefined ? {} : {body}),
        signal, headers, credentials:'same-origin', redirect:'error', cache:'no-store', referrerPolicy:'no-referrer',
      })
    } catch (error) {
      if (signal.aborted) throw error
      throw new SchedulerDemoError(0)
    }
    if (!response.ok) {
      const body: unknown = await response.json().catch(() => null)
      const code = record(body) && typeof body.code === 'string' && /^[A-Z_]+$/.test(body.code) ? body.code : undefined
      throw new SchedulerDemoError(response.status, code, csrf === undefined ? undefined : 'submit')
    }
    try {
      return await response.json()
    } catch {
      throw invalidResponse()
    }
  }

  // Authenticated scheduler GETs can clear the shared cookie, including from another tab.
  function enqueue(path: string, signal: AbortSignal, headers?: HeadersInit, post = false, body?: string) {
    const sendRequest = async () => {
      signal.throwIfAborted()
      if (!post) return send(path, signal, headers)
      const csrf = await send('/csrf', signal)
      if (!record(csrf) || !string(csrf.token)) throw invalidResponse()
      signal.throwIfAborted()
      return send(path, signal, headers, csrf.token, body)
    }
    const dispatch = () => untilAbort(sendRequest(), signal)
    if (typeof navigator !== 'undefined' && typeof navigator.locks?.request === 'function') {
      return navigator.locks.request('hc-v2-scheduler-demo', {signal}, dispatch)
    }
    const pending = schedulerRequests.then(dispatch)
    schedulerRequests = pending.then(() => undefined, () => undefined)
    return untilAbort(pending, signal)
  }
  const request = (path: string, signal: AbortSignal, headers?: HeadersInit) => enqueue(path, signal, headers)
  const submit = (path: string, signal: AbortSignal, headers?: HeadersInit, body?: string) => enqueue(path, signal, headers, true, body)

  return {
    analytics: createSchedulerAnalyticsApi(request, submit, pauseBetweenPolls, invalidResponse),
    dynamic: createDynamicDemoApi(request, submit, pauseBetweenPolls, invalidResponse),
    integrated: createIntegratedDemoApi(request, submit, invalidResponse),
    async catalog(signal: AbortSignal) {
      const [scenarios, strategies] = await Promise.all([request('/scenarios', signal), request('/strategies', signal)])
      if (!Array.isArray(scenarios) || !scenarios.every(scenario) || new Set(scenarios.map(item => item.id)).size !== scenarios.length
        || !Array.isArray(strategies) || !strategies.every(strategy) || new Set(strategies).size !== strategies.length) throw invalidResponse()
      return {scenarios, strategies}
    },
    async run(scenario: SchedulerScenario, strategies: readonly SchedulerStrategy[], selected: SchedulerStrategy | null, signal: AbortSignal) {
      const compare = selected === null
      if (!id(scenario.id) || (compare ? strategies.length !== Object.keys(strategyLabels).length : !strategies.includes(selected))) {
        throw new SchedulerDemoError(400)
      }
      const path = `/scenarios/${encodeURIComponent(scenario.id)}${compare ? '/comparisons' : `/runs/${selected}`}`
      const expected = compare ? strategies : [selected]
      let job = readJob(await submit(path, signal), scenario, expected)
      while (job.status === 'RUNNING') {
        await pauseBetweenPolls(signal)
        job = readJob(await request(`/jobs/${job.id}`, signal), scenario, expected, job.id)
      }
      return job
    },
  }
}
