// @vitest-environment jsdom
/**
 * V2.2 一鍵登入與初排比較用戶端：登入請求標頭、Bearer 授權、寫入前取得 CSRF、回應驗證，以及錯誤對應。
 * 對照 docs/V2.2_BACKEND_HANDOFF.md。
 */
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {createOneClickClient, oneClickLogin, OneClickError, readComparison, type OneClickSession} from './v2OneClickApi'

const fetchSpy = vi.fn()
beforeEach(() => {fetchSpy.mockReset(); vi.stubEnv('DEV', true); vi.stubGlobal('fetch', fetchSpy)})
afterEach(() => {vi.unstubAllGlobals(); vi.unstubAllEnvs()})

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {status, headers: {'Content-Type': 'application/json'}})
const hash = 'a'.repeat(64)
const session: OneClickSession = {accessToken: 'tok-admin', expiresAt: '2026-12-08T12:00:00Z', role: 'ADMIN', subject: null}
const metrics = {
  makespanSec: 4410, averageWaitingSec: 120.5, maxWaitingSec: 600, totalWaitingSec: 9000, tardyVisits: 0,
  totalTardinessSec: 0, averageVisitDurationSec: 900, totalTravelSec: 300, averageTravelSec: 30, stationUtilizationPercent: {S001: 55, S002: null},
}
const assignment = {
  patientId: 'P001', taskId: '12001', occurrenceNo: 1, offeringId: '21', examId: 'E1', examName: '血液檢查',
  stationId: 'S1', stationName: '抽血站', startSec: 0, endSec: 600,
}
const readyView = {
  status: 'READY', errorCode: null, inputHash: hash, progress: null,
  candidates: [{
    candidateVersion: 'CAND-1', assignments: [assignment],
    result: {
      strategy: 'MIN_MAKESPAN', objective: 'MIN_MAKESPAN', status: 'OPTIMAL', javaValidation: 'PASSED', errorCode: null,
      inputHash: hash, objectiveValue: '4410', bestBound: '4410', relativeGap: '0', optimalityProven: true, elapsedMs: 2000,
      solverRuntimeSec: '3.2', metrics, makespanSavedSec: 75, improvementPercent: {makespanSec: '1.67'},
    },
  }],
}

it('logs in with the synthetic header and returns only the bearer session', async () => {
  fetchSpy.mockResolvedValueOnce(json({tokenType: 'Bearer', accessToken: 'tok-admin', expiresAt: '2026-12-08T12:00:00Z', role: 'ADMIN', subject: null}))
  const result = await oneClickLogin('ADMIN')
  expect(result).toEqual(session)
  const [url, init] = fetchSpy.mock.calls[0]
  expect(url).toBe('/api/v2/scheduler-demo/integrated/login')
  expect(init.method).toBe('POST')
  expect(init.headers['X-HC-Demo-Login']).toBe('synthetic')
  expect(JSON.parse(init.body)).toEqual({role: 'ADMIN'})
})

it('rejects a login response whose role does not match the request', async () => {
  fetchSpy.mockResolvedValueOnce(json({tokenType: 'Bearer', accessToken: 't', expiresAt: '2026-12-08T12:00:00Z', role: 'STAFF', subject: null}))
  await expect(oneClickLogin('ADMIN')).rejects.toMatchObject({status: 502})
})

it('sends the patient code only for the patient role', async () => {
  fetchSpy.mockResolvedValueOnce(json({tokenType: 'Bearer', accessToken: 't', expiresAt: '2026-12-08T12:00:00Z', role: 'PATIENT', subject: 'P001'}))
  await oneClickLogin('PATIENT', {patientId: 'P001'})
  expect(JSON.parse(fetchSpy.mock.calls[0][1].body)).toEqual({role: 'PATIENT', patientId: 'P001'})
})

it('reads the comparison with bearer authorization and no CSRF', async () => {
  fetchSpy.mockResolvedValueOnce(json({status: 'NOT_REQUESTED', errorCode: null, inputHash: null, progress: null, candidates: []}))
  const view = await createOneClickClient(session).comparison()
  expect(view.status).toBe('NOT_REQUESTED')
  const [url, init] = fetchSpy.mock.calls[0]
  expect(url).toBe('/api/v2/scheduler-demo/integrated/initial-comparison')
  expect(init.headers.Authorization).toBe('Bearer tok-admin')
  expect(init.headers['X-HC-SCHEDULER-CSRF']).toBeUndefined()
})

it('fetches a CSRF token before starting a comparison', async () => {
  fetchSpy
    .mockResolvedValueOnce(json({token: 'csrf-1'}))
    .mockResolvedValueOnce(json({status: 'RUNNING', errorCode: null, inputHash: hash, progress: null, candidates: []}, 202))
  const view = await createOneClickClient(session).startComparison()
  expect(view.status).toBe('RUNNING')
  expect(fetchSpy.mock.calls[0][0]).toBe('/api/v2/scheduler-demo/csrf')
  // 沒帶 token 時後端回 401＋Basic challenge，瀏覽器會跳出原生登入框。
  expect(fetchSpy.mock.calls[0][1].headers.Authorization).toBe('Bearer tok-admin')
  const [url, init] = fetchSpy.mock.calls[1]
  expect(url).toBe('/api/v2/scheduler-demo/integrated/initial-comparison')
  expect(init.method).toBe('POST')
  expect(init.headers['X-HC-SCHEDULER-CSRF']).toBe('csrf-1')
})

it('does not send a write when the CSRF response is malformed', async () => {
  fetchSpy.mockResolvedValueOnce(json({}))
  await expect(createOneClickClient(session).startComparison()).rejects.toMatchObject({status: 502})
  expect(fetchSpy).toHaveBeenCalledTimes(1)
})

it('applies the selected candidate version through the plan version header', async () => {
  fetchSpy.mockResolvedValueOnce(json({token: 'csrf-2'})).mockResolvedValueOnce(json({planVersion: 'CAND-1'}))
  await createOneClickClient(session).apply('CAND-1')
  const init = fetchSpy.mock.calls[1][1]
  expect(init.headers['X-HC-Demo-Plan-Version']).toBe('CAND-1')
  expect(fetchSpy.mock.calls[1][0]).toBe('/api/v2/scheduler-demo/integrated/apply')
})

it('accepts a READY comparison with a validated candidate', () => {
  const view = readComparison(readyView)
  expect(view.candidates[0].candidateVersion).toBe('CAND-1')
  expect(view.candidates[0].result.metrics?.makespanSec).toBe(4410)
})

it('accepts the backend BigDecimal fields as numbers or numeric strings and per-station utilization', () => {
  const fromServer = structuredClone(readyView) as unknown as {candidates: {result: {metrics: Record<string, unknown>}}[]}
  Object.assign(fromServer.candidates[0].result.metrics, {averageWaitingSec: '120.50', averageVisitDurationSec: '900.00',
    averageTravelSec: '30.0', stationUtilizationPercent: {S001: '55.25', S002: 40}})
  const metrics = readComparison(fromServer).candidates[0].result.metrics!
  expect(metrics.averageWaitingSec).toBe(120.5)
  expect(metrics.stationUtilizationPercent).toEqual({S001: 55.25, S002: 40})
})

it('rejects metrics that are not numbers', () => {
  for (const bad of [{averageWaitingSec: 'abc'}, {makespanSec: -1}, {stationUtilizationPercent: 55}]) {
    const broken = structuredClone(readyView) as unknown as {candidates: {result: {metrics: Record<string, unknown>}}[]}
    Object.assign(broken.candidates[0].result.metrics, bad)
    expect(() => readComparison(broken)).toThrow()
  }
})

it('rejects a candidate version without Java validation', () => {
  const broken = structuredClone(readyView)
  broken.candidates[0].result.javaValidation = 'NOT_RUN'
  expect(() => readComparison(broken)).toThrow()
})

it('keeps a failed strategy as a row without a version', () => {
  const failed: unknown = {
    ...readyView,
    candidates: [
      ...readyView.candidates,
      {
        candidateVersion: null, assignments: [],
        result: {...readyView.candidates[0].result, strategy: 'MIN_TOTAL_TARDINESS', status: 'SOLVER_ERROR',
          javaValidation: 'NOT_RUN', errorCode: 'SOLVER_EXECUTION_FAILED', metrics: null, makespanSavedSec: null,
          improvementPercent: {}},
      },
    ],
  }
  const view = readComparison(failed)
  expect(view.candidates[1].candidateVersion).toBeNull()
  expect(view.candidates[1].result.errorCode).toBe('SOLVER_EXECUTION_FAILED')
})

it('rejects duplicated candidate versions', () => {
  const duplicated = structuredClone(readyView)
  duplicated.candidates.push(structuredClone(duplicated.candidates[0]))
  expect(() => readComparison(duplicated)).toThrow()
})

it('requires a finish time once the progress phase is terminal', () => {
  const view = {
    status: 'RUNNING', errorCode: null, inputHash: hash, candidates: [],
    progress: {kind: 'INITIAL_COMPARISON', phase: 'DONE', startedAt: '2026-12-08T04:00:00Z', finishedAt: null,
      elapsedMs: 1500, serverTime: '2026-12-08T04:00:01Z', currentStrategy: null, completedStrategies: 5, totalStrategies: 5},
  }
  expect(() => readComparison(view)).toThrow()
})

it('maps a conflict code to a Chinese message and keeps the status', async () => {
  fetchSpy.mockResolvedValueOnce(json({token: 'csrf-3'})).mockResolvedValueOnce(json({code: 'WORK_IN_PROGRESS', message: 'x'}, 409))
  const error = await createOneClickClient(session).startComparison().catch((e: unknown) => e)
  expect(error).toBeInstanceOf(OneClickError)
  expect(error).toMatchObject({status: 409, code: 'WORK_IN_PROGRESS'})
  expect((error as Error).message).toBe('排程正在處理中，請稍候。')
})

it('reports an unreachable server without a stack', async () => {
  fetchSpy.mockRejectedValueOnce(new TypeError('Failed to fetch'))
  await expect(oneClickLogin('STAFF')).rejects.toMatchObject({status: 0})
})

it('keeps the warm-start flag of a strategy and rejects a non-boolean flag', () => {
  const warm = structuredClone(readyView)
  ;(warm.candidates[0].result as Record<string, unknown>).warmStart = true
  expect(readComparison(warm).candidates[0].result.warmStart).toBe(true)
  ;(warm.candidates[0].result as Record<string, unknown>).engine = 'V2.3'
  expect(readComparison(warm).candidates[0].result.engine).toBe('V2.3')
  ;(warm.candidates[0].result as Record<string, unknown>).engine = 23
  expect(() => readComparison(warm)).toThrow()
  ;(warm.candidates[0].result as Record<string, unknown>).engine = null
  ;(warm.candidates[0].result as Record<string, unknown>).warmStart = 'yes'
  expect(() => readComparison(warm)).toThrow(OneClickError)
})

it('reads the objective comparison and traceability fields, accepting BigDecimal strings', () => {
  const view = structuredClone(readyView) as Record<string, unknown> & typeof readyView
  ;(view as Record<string, unknown>).snapshotHash = 'f'.repeat(64)
  ;(view as Record<string, unknown>).solverWorkers = 4
  Object.assign(view.candidates[0].result as Record<string, unknown>,
    {objectiveMetric: 'makespanSec', baselineObjectiveValue: 7740, objectiveScore: 7050, objectiveImprovementPercent: '8.915'})
  const parsed = readComparison(view)
  expect(parsed.snapshotHash).toBe('f'.repeat(64))
  expect(parsed.solverWorkers).toBe(4)
  expect(parsed.candidates[0].result.objectiveImprovementPercent).toBeCloseTo(8.915)
  ;(view.candidates[0].result as Record<string, unknown>).objectiveScore = -1
  expect(() => readComparison(view)).toThrow(OneClickError)
})
