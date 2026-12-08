// @vitest-environment jsdom
/**
 * P1–P4 用戶端契約：路徑、方法、無本文命令、標頭（Idempotency-Key、X-HC-State-Rev、X-HC-Plan-Version、CSRF）、
 * 回應驗證、錯誤對應，以及「未開放時不送任何請求」。對照後端 OraclePlanStoreApiController／OraclePlanStoreApiService。
 */
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {createPlanStoreClient, PLAN_STORE_FIELDS, type TaskCommand} from './planStoreApi'
import {V2ApiError} from './v2Errors'

const fetchSpy = vi.fn()
beforeEach(() => {fetchSpy.mockReset(); vi.stubEnv('DEV', true); vi.stubGlobal('fetch', fetchSpy)})
afterEach(() => {vi.unstubAllGlobals(); vi.unstubAllEnvs()})

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {status, headers: {'Content-Type': 'application/json'}})
const open = () => true
const slot = {taskId: '701', offeringId: '21', startSec: 0, endSec: 600}
const planState = {
  sessionId: '904400501', revision: 7, epochAt: '2026-12-01T08:00:00+08:00',
  active: {version: 'v-2', parentVersion: 'v-1', runId: 'run-1', solverStatus: 'OPTIMAL', javaValidation: 'PASSED', slots: [slot]},
  planBasis: 2, replanPending: false,
  completed: [{taskId: '701', status: 'COMPLETED', planVersion: 'v-1', plannedSlot: slot, startedSec: 10, completedSec: 500}],
  inProgress: [],
}
const command: TaskCommand = {sessionId: '904400501', taskId: '702', guard: {stateRev: 7, planVersion: 'v-2'}}
const csrf = {headerName: 'X-HC-V2-CSRF', token: 'csrf-token-fixture'}
const accepted = {sessionId: '904400501', taskId: '702', outcome: 'APPLIED', revision: 8, actualSec: 615}
const rejected = (promise: Promise<unknown>) => promise.then(() => null, (error: unknown) => error as V2ApiError)

it('sends nothing for an endpoint that is not open for the Web', async () => {
  // V2.1 W1 opened P1–P6 by default; the gate itself still holds for anything closed.
  const client = createPlanStoreClient('reader', 'fixture-only-password', {available: () => false})
  for (const call of [() => client.planState('904400501'), () => client.taskExecutions('701'),
    () => client.startTask(command), () => client.completeTask(command), () => client.replan('904400501', 7),
    () => client.activatePlan('904400501', 'v-3', 7)]) {
    const error = await rejected(call())
    expect(error?.kind).toBe('NOT_AVAILABLE')
  }
  expect(fetchSpy).not.toHaveBeenCalled()
})

it('reads P1 plan-state from the real path and validates the response shape', async () => {
  fetchSpy.mockResolvedValueOnce(json(planState))
  const client = createPlanStoreClient('reader', 'fixture-only-password', {available: open})
  const state = await client.planState('904400501')
  expect(Object.keys(state)).toEqual([...PLAN_STORE_FIELDS.planState])
  expect(Object.keys(state.active!)).toEqual([...PLAN_STORE_FIELDS.plan])
  expect(Object.keys(state.completed[0])).toEqual([...PLAN_STORE_FIELDS.execution])
  expect(state.revision).toBe(7)
  const [path, init] = fetchSpy.mock.calls[0]
  expect(path).toBe('/api/v2/sessions/904400501/plan-state')
  expect(init.method).toBe('GET')
  expect(new Headers(init.headers).get('Authorization')).toMatch(/^Basic /)
})

it('accepts a session without a start time or an active plan', async () => {
  fetchSpy.mockResolvedValueOnce(json({...planState, epochAt: null, active: null}))
  const client = createPlanStoreClient('reader', 'fixture-only-password', {available: open})
  const state = await client.planState('904400501')
  expect([state.epochAt, state.active]).toEqual([null, null])
})

it('refuses a P1 response for another session or with a malformed revision', async () => {
  const client = createPlanStoreClient('reader', 'fixture-only-password', {available: open})
  for (const body of [{...planState, sessionId: '904400502'}, {...planState, revision: '7'}, {...planState, revision: -1}]) {
    fetchSpy.mockResolvedValueOnce(json(body))
    expect((await rejected(client.planState('904400501')))?.code).toBe('INVALID_RESPONSE')
  }
})

it('reads P4 task executions keyed by taskId and refuses rows of another task', async () => {
  const body = {taskId: '701', sessionId: '904400501', revision: 7, status: 'COMPLETED', executions: planState.completed}
  fetchSpy.mockResolvedValueOnce(json(body))
  const client = createPlanStoreClient('reader', 'fixture-only-password', {available: open})
  const result = await client.taskExecutions('701')
  expect(Object.keys(result)).toEqual([...PLAN_STORE_FIELDS.taskExecutions])
  expect(fetchSpy.mock.calls[0][0]).toBe('/api/v2/tasks/701/executions')
  fetchSpy.mockResolvedValueOnce(json({...body, executions: [{...planState.completed[0], taskId: '702'}]}))
  expect((await rejected(client.taskExecutions('701')))?.code).toBe('INVALID_RESPONSE')
})

it.each([['start', 'startTask'], ['complete', 'completeTask']] as const)('sends P2／P3 %s as a bodyless task-keyed POST with CSRF and guard headers', async (action, method) => {
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(accepted))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open, idempotencyKey: () => 'key-0001'})
  expect(await client[method](command)).toEqual(accepted)
  const [[csrfPath, csrfInit], [path, init]] = fetchSpy.mock.calls
  expect([csrfPath, csrfInit.method]).toEqual(['/api/v2/plan-store/csrf', 'GET'])
  expect([path, init.method]).toEqual([`/api/v2/sessions/904400501/tasks/702/${action}`, 'POST'])
  expect(init.body).toBeUndefined()
  const headers = new Headers(init.headers)
  expect(headers.get('Idempotency-Key')).toBe('key-0001')
  expect(headers.get('X-HC-State-Rev')).toBe('7')
  expect(headers.get('X-HC-Plan-Version')).toBe('v-2')
  expect(headers.get('X-HC-V2-CSRF')).toBe('csrf-token-fixture')
  expect(headers.get('Content-Type')).toBeNull()
  expect(init.credentials).toBe('same-origin')
})

it('omits X-HC-Plan-Version when the caller has no plan version', async () => {
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(accepted))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  await client.startTask({...command, guard: {stateRev: 7, planVersion: null}})
  const headers = new Headers(fetchSpy.mock.calls[1][1].headers)
  expect(headers.has('X-HC-Plan-Version')).toBe(false)
  expect(headers.get('Idempotency-Key')).toMatch(/^[A-Za-z0-9._:-]{1,64}$/)
})

it('refuses a command without a guard, a malformed id or a bad idempotency key before sending anything', async () => {
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  expect((await rejected(client.startTask({...command, guard: null})))?.kind).toBe('INVALID')
  expect((await rejected(client.startTask({...command, taskId: '07'})))?.kind).toBe('INVALID')
  const badKey = createPlanStoreClient('writer', 'fixture-only-password', {available: open, idempotencyKey: () => 'bad key with spaces'})
  expect((await rejected(badKey.completeTask(command)))?.kind).toBe('INVALID')
  expect(fetchSpy).not.toHaveBeenCalled()
})

it.each([
  [409, 'STALE_PLAN', 'CONFLICT'], [409, 'ALREADY_STARTED', 'CONFLICT'], [409, 'NOT_STARTED', 'CONFLICT'],
  [409, 'IDEMPOTENCY_KEY_REUSED', 'CONFLICT'], [422, 'INVALID_TIME', 'UNPROCESSABLE'], [403, 'FORBIDDEN', 'FORBIDDEN'],
])('maps a %s %s refusal to %s without pretending success', async (status, code, kind) => {
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({code, message: 'x', requestId: '00000000-0000-4000-8000-000000000000', details: []}, status))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  const error = await rejected(client.startTask(command))
  expect([error?.kind, error?.code, error?.status]).toEqual([kind, code, status])
})

it('refuses a command result for another task or with an unknown outcome', async () => {
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  for (const body of [{...accepted, taskId: '703'}, {...accepted, outcome: 'QUEUED'}]) {
    fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(body))
    expect((await rejected(client.completeTask(command)))?.code).toBe('INVALID_RESPONSE')
  }
})

it('does not send the command when the CSRF answer is not the plan-store header', async () => {
  fetchSpy.mockResolvedValueOnce(json({headerName: 'X-OTHER', token: 't'}))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  expect((await rejected(client.startTask(command)))?.code).toBe('INVALID_RESPONSE')
  expect(fetchSpy).toHaveBeenCalledTimes(1)
})

// ---------------------------------------------------------------- V2.1 W1: P5／P6 and idempotent resend

const candidate = {dataClass: 'SYNTHETIC', publicationStatus: 'NOT_PUBLISHED', sessionId: '904400501', outcome: 'CANDIDATE_READY',
  baseRevision: 7, baseVersion: 'v-2', candidateVersion: 'v-3', solverStatus: 'FEASIBLE', javaValidation: 'PASSED', slots: [slot]}
const activation = {dataClass: 'SYNTHETIC', sessionId: '904400501', outcome: 'ACTIVATED', version: 'v-3', parentVersion: 'v-2', revision: 8}

it('opens P1–P6 for the Web by default (V2.1 W1)', async () => {
  fetchSpy.mockResolvedValueOnce(json(planState))
  const client = createPlanStoreClient('reader', 'fixture-only-password')
  expect((await client.planState('904400501')).revision).toBe(7)
})

it('sends P5 as a bodyless POST with the state revision and CSRF, and accepts only a verified, unpublished candidate', async () => {
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(candidate))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  const result = await client.replan('904400501', 7)
  expect(Object.keys(result)).toEqual(['sessionId', 'outcome', 'baseRevision', 'baseVersion', 'candidateVersion', 'solverStatus', 'javaValidation', 'slots'])
  expect([result.candidateVersion, result.baseRevision, result.slots.length]).toEqual(['v-3', 7, 1])
  const [[csrfPath], [path, init]] = fetchSpy.mock.calls
  expect(csrfPath).toBe('/api/v2/plan-store/csrf')
  expect([path, init.method, init.body]).toEqual(['/api/v2/sessions/904400501/replans', 'POST', undefined])
  const headers = new Headers(init.headers)
  expect([headers.get('X-HC-State-Rev'), headers.get('X-HC-V2-CSRF'), headers.has('Idempotency-Key')]).toEqual(['7', 'csrf-token-fixture', false])
  for (const body of [{...candidate, javaValidation: 'FAILED'}, {...candidate, publicationStatus: 'PUBLISHED'}, {...candidate, sessionId: '904400502'},
    {...candidate, slots: [slot, slot]}, {...candidate, candidateVersion: 'bad version'}]) {
    fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(body))
    expect((await rejected(client.replan('904400501', 7)))?.code).toBe('INVALID_RESPONSE')
  }
})

it.each([[409, 'NOTHING_TO_REPLAN', 'CONFLICT'], [409, 'WORK_IN_PROGRESS', 'CONFLICT'], [429, 'SCHEDULER_BUSY', 'SERVER'],
  [422, 'SOLVER_TIMEOUT', 'UNPROCESSABLE'], [409, 'STALE_PLAN', 'CONFLICT']])('maps a P5 %s %s refusal to %s', async (status, code, kind) => {
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({code, message: 'x', requestId: '00000000-0000-4000-8000-000000000000', details: []}, status))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  const error = await rejected(client.replan('904400501', 7))
  expect([error?.kind, error?.code, error?.status]).toEqual([kind, code, status])
})

it('sends P6 for exactly the requested candidate and refuses an answer for another version', async () => {
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json(activation))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  expect(await client.activatePlan('904400501', 'v-3', 7)).toEqual({sessionId: '904400501', outcome: 'ACTIVATED', version: 'v-3', parentVersion: 'v-2', revision: 8})
  const [path, init] = fetchSpy.mock.calls[1]
  expect([path, init.method, init.body, new Headers(init.headers).get('X-HC-State-Rev')])
    .toEqual(['/api/v2/sessions/904400501/plans/v-3/activate', 'POST', undefined, '7'])
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...activation, version: 'v-4'}))
  expect((await rejected(client.activatePlan('904400501', 'v-3', 7)))?.code).toBe('INVALID_RESPONSE')
})

it('refuses P5／P6 with a bad revision, session or version before sending anything', async () => {
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open})
  expect((await rejected(client.replan('904400501', -1)))?.kind).toBe('INVALID')
  expect((await rejected(client.replan('0', 7)))?.kind).toBe('INVALID')
  expect((await rejected(client.activatePlan('904400501', 'bad version', 7)))?.kind).toBe('INVALID')
  expect(fetchSpy).not.toHaveBeenCalled()
})

it('reuses a given idempotency key, so a resend after a network failure is the same command', async () => {
  fetchSpy.mockResolvedValueOnce(json(csrf)).mockRejectedValueOnce(new TypeError('network'))
    .mockResolvedValueOnce(json(csrf)).mockResolvedValueOnce(json({...accepted, outcome: 'REPLAYED'}))
  const client = createPlanStoreClient('writer', 'fixture-only-password', {available: open, idempotencyKey: () => 'never-used'})
  const resend = {...command, idempotencyKey: 'resend-key-1'}
  expect((await rejected(client.startTask(resend)))?.kind).toBe('NETWORK')
  expect((await client.startTask(resend)).outcome).toBe('REPLAYED')
  const keys = [fetchSpy.mock.calls[1], fetchSpy.mock.calls[3]].map(([, init]) => new Headers(init.headers).get('Idempotency-Key'))
  expect(keys).toEqual(['resend-key-1', 'resend-key-1'])
})
