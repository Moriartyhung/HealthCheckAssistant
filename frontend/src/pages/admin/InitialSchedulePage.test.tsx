// @vitest-environment jsdom
/**
 * 管理端初始排程頁：一鍵登入、求解進度、策略比較、只可套用已驗算的方案。
 */
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {cleanup, fireEvent, render, screen, waitFor} from '@testing-library/react'
import InitialSchedulePage from './InitialSchedulePage'

const fetchSpy = vi.fn()
const hash = 'b'.repeat(64)
const metrics = (makespanSec: number, averageWaitingSec: number, maxWaitingSec: number) => ({
  makespanSec, averageWaitingSec, maxWaitingSec, totalWaitingSec: 9000, tardyVisits: 1, totalTardinessSec: 60,
  averageVisitDurationSec: 900, totalTravelSec: 200, averageTravelSec: 20, stationUtilizationPercent: 50,
})
const row = (strategy: string, version: string | null, measures: ReturnType<typeof metrics> | null, saved: number | null) => ({
  candidateVersion: version, assignments: [],
  result: {
    strategy, objective: strategy, status: measures ? 'OPTIMAL' : 'SOLVER_ERROR', javaValidation: version ? 'PASSED' : 'NOT_RUN',
    errorCode: measures ? null : 'SOLVER_EXECUTION_FAILED', inputHash: hash, objectiveValue: null, bestBound: null,
    relativeGap: null, optimalityProven: !!measures, elapsedMs: 10, solverRuntimeSec: null, metrics: measures,
    makespanSavedSec: saved, improvementPercent: {},
  },
})
const ready = {
  status: 'READY', errorCode: null, inputHash: hash, progress: null,
  candidates: [
    row('GENERAL_DISPATCH', 'CAND-BASE', metrics(4485, 600, 1800), 0),
    row('MIN_MAKESPAN', 'CAND-MK', metrics(4410, 700, 1500), 75),
    row('MIN_TOTAL_TARDINESS', null, null, null),
  ],
}
const running = {
  status: 'RUNNING', errorCode: null, inputHash: hash, candidates: [],
  progress: {kind: 'INITIAL_COMPARISON', phase: 'SOLVING', startedAt: '2026-12-08T04:00:00Z', finishedAt: null,
    elapsedMs: 18_000, serverTime: '2026-12-08T04:00:18Z', currentStrategy: 'MIN_MAKESPAN', completedStrategies: 2, totalStrategies: 5},
}

type Reply = {status: number; body: unknown}
function route(state: {comparison: unknown}) {
  return async (url: string, init?: RequestInit): Promise<Response> => {
    const method = init?.method ?? 'GET'
    let reply: Reply | undefined
    if (url.endsWith('/integrated/login')) {
      reply = {status: 200, body: {tokenType: 'Bearer', accessToken: 'tok', expiresAt: '2026-12-08T12:00:00Z', role: 'ADMIN', subject: null}}
    } else if (url.endsWith('/scheduler-demo/csrf')) {
      reply = {status: 200, body: {token: 'csrf-x'}}
    } else if (url.endsWith('/integrated/initial-comparison') && method === 'GET') {
      reply = {status: 200, body: state.comparison}
    } else if (url.endsWith('/integrated/initial-comparison') && method === 'POST') {
      state.comparison = running
      reply = {status: 202, body: running}
    } else if (url.endsWith('/integrated/apply')) {
      reply = {status: 200, body: {planVersion: init?.headers && (init.headers as Record<string, string>)['X-HC-Demo-Plan-Version']}}
    }
    if (!reply) return new Response('{}', {status: 404})
    return new Response(JSON.stringify(reply.body), {status: reply.status, headers: {'Content-Type': 'application/json'}})
  }
}

beforeEach(() => {fetchSpy.mockReset(); vi.stubEnv('DEV', true); vi.stubGlobal('fetch', fetchSpy)})
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs()})

it('signs in with one click and shows the comparison without asking for credentials', async () => {
  const state = {comparison: ready}
  fetchSpy.mockImplementation(route(state))
  render(<InitialSchedulePage/>)
  expect(screen.queryByLabelText(/密碼|帳號/)).toBeNull()
  fireEvent.click(screen.getByRole('button', {name: '登入管理系統'}))
  await screen.findAllByText('規則式派工（基準）')
  expect(screen.getAllByText('最小化整批完成時間').length).toBeGreaterThan(0)
})

it('keeps apply disabled until a valid strategy is selected, then sends its version', async () => {
  const state = {comparison: ready}
  fetchSpy.mockImplementation(route(state))
  render(<InitialSchedulePage/>)
  fireEvent.click(screen.getByRole('button', {name: '登入管理系統'}))
  await screen.findAllByText('規則式派工（基準）')
  const apply = screen.getByRole('button', {name: '套用排程'})
  expect((apply as HTMLButtonElement).disabled).toBe(true)
  fireEvent.click(screen.getAllByRole('button', {name: '選擇此方案'})[1])
  await waitFor(() => expect((screen.getByRole('button', {name: '套用排程'}) as HTMLButtonElement).disabled).toBe(false))
  fireEvent.click(screen.getByRole('button', {name: '套用排程'}))
  await waitFor(() => expect(screen.getByText(/目前已套用：最小化整批完成時間/)).toBeTruthy())
  const applyCall = fetchSpy.mock.calls.find(([url]) => String(url).endsWith('/integrated/apply'))
  expect((applyCall![1].headers as Record<string, string>)['X-HC-Demo-Plan-Version']).toBe('CAND-MK')
})

it('shows stage and completed-strategy progress from the server while solving', async () => {
  const state = {comparison: running}
  fetchSpy.mockImplementation(route(state))
  render(<InitialSchedulePage/>)
  fireEvent.click(screen.getByRole('button', {name: '登入管理系統'}))
  await screen.findByText(/目前階段：正在求解：最小化整批完成時間/)
  expect(screen.getByText('已完成策略：2 / 5')).toBeTruthy()
  expect(screen.getByText(/後端未提供剩餘時間/)).toBeTruthy()
})
