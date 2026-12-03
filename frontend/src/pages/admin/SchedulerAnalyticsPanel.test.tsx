// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {act, cleanup, render, screen, waitFor, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {readFileSync} from 'node:fs'
import {App} from '../../App'
import type {AnalyticsJob, AnalyticsReport} from '../../api/v2SchedulerAnalyticsApi'
import {strategyLabels} from '../../api/v2SchedulerDemoApi'

const route = '/admin/v2/scheduler-demo'
const demo = '/api/v2/scheduler-demo'
const analytics = demo + '/analytics'
const fixtureDirectory = '../backend/src/main/resources/scheduler-analytics-saved/'
const scenario = {id: 'integrated-scale-010', visitCount: 10, horizonSec: 14_400, solverBudgetSec: 5, allowedSolverBudgetsSec:[5,15,30,60,90]}
const jobId = '85863d80-d52b-4bbd-bcd8-c4740c5b56ae'

function fixture(id: string): AnalyticsReport & {label: string} {
  return JSON.parse(readFileSync(fixtureDirectory + id + '.json', 'utf8'))
}

function presets() {
  return ['ten-cold-5s', 'ten-warm-30s-r1', 'ten-warm-30s-r2'].map(id => {
    const {label, scenarioId, mode, recordedAt} = fixture(id)
    return {id, label, scenarioId, mode, recordedAt}
  })
}

function stubApi(replies: Record<string, unknown> = {}) {
  const bodies: Record<string, unknown> = {
    [demo + '/scenarios']: [{...scenario, id: 'legacy-scene', label: '舊版合成情境', sessionLabel: '測試場次'}],
    [demo + '/strategies']: Object.keys(strategyLabels),
    [demo + '/dynamic/scenarios']: [],
    [demo + '/csrf']: {token: 'csrf-fixture'},
    [analytics + '/scenarios']: [scenario,
      {id: 'integrated-scale-030', visitCount: 30, horizonSec: 14_400, solverBudgetSec: 10},
      {id: 'integrated-scale-050', visitCount: 50, horizonSec: 14_400, solverBudgetSec: 20},
      {id: 'integrated-scale-100', visitCount: 100, horizonSec: 14_400, solverBudgetSec: 90}],
    [analytics + '/saved']: presets(),
    [analytics + '/saved/ten-warm-30s-r1']: fixture('ten-warm-30s-r1'),
    [analytics + '/saved/ten-warm-30s-r2']: fixture('ten-warm-30s-r2'),
    ...replies,
  }
  const fetcher = vi.fn(async (path: string, init: RequestInit) => {
    if (!init.signal || !(path in bodies)) throw Error('Unexpected API request ' + path)
    const reply = await bodies[path]
    return reply instanceof Response ? reply : Response.json(reply)
  })
  vi.stubGlobal('fetch', fetcher)
  return fetcher
}

beforeEach(() => {vi.stubEnv('DEV', true)})
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs()})

async function openAnalytics() {
  const user = userEvent.setup()
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[route]}><App/></MemoryRouter></QueryClientProvider>)
  await user.type(await screen.findByLabelText('測試帳號'), 'analytics-fixture')
  await user.type(screen.getByLabelText('測試密碼'), 'fixture-password')
  await user.click(screen.getByRole('button', {name:'連線並載入情境'}))
  const panel = within(await screen.findByRole('region', {name:'最佳化成效分析'}))
  await user.click(panel.getByRole('button', {name:'開啟成效分析'}))
  await panel.findByLabelText('受檢者規模')
  return {panel, user}
}

function liveReport(): AnalyticsReport {
  return {...fixture('ten-cold-5s'), source:'LIVE'}
}

function mockJob(properties: Partial<AnalyticsJob> = {}): AnalyticsJob {
  return {id: jobId, scenarioId: scenario.id, mode:'COLD', status:'RUNNING', completedCount:2, totalCount:5,
    activity:'MIN_MAKESPAN', elapsedSec:3.4, solverBudgetSec:5, report:null, errorCode:null, ...properties}
}

it('loads both archived rounds, preserves proof, and renders paired schedules across tabs', async () => {
  const fetcher = stubApi()
  const {panel, user} = await openAnalytics()
  const archive = panel.getByLabelText('先前實測紀錄')
  await user.selectOptions(archive, 'ten-warm-30s-r1')
  await user.click(panel.getByRole('button', {name:'載入實測結果'}))
  expect(await panel.findByRole('tab', {name:'成效總覽'})).toBeTruthy()
  expect((panel.getByLabelText('分析時間單位') as HTMLSelectElement).value).toBe('minutes')
  await user.selectOptions(panel.getByLabelText('分析時間單位'), 'seconds')
  await user.click(panel.getByRole('tab', {name:'求解證據'}))
  expect(panel.getAllByText(/FEASIBLE/).length).toBeGreaterThan(0)
  expect(panel.queryByText(/OPTIMAL/)).toBeNull()
  expect(panel.getAllByText(/\b993\b/).length).toBeGreaterThan(0)

  await user.selectOptions(archive, 'ten-warm-30s-r2')
  await user.click(panel.getByRole('button', {name:'載入實測結果'}))
  await panel.findByText(/最長等待暖啟動 · 第 2 次/, {selector:'.analytics-provenance span'})
  expect(panel.getAllByText(/1,?890/).length).toBeGreaterThan(0)
  expect(panel.getAllByText(/\b900\b/).length).toBeGreaterThan(0)
  expect(panel.getAllByText(/52\.38/).length).toBeGreaterThan(0)
  await user.click(panel.getByRole('tab', {name:'求解證據'}))
  expect(panel.getAllByText(/OPTIMAL/).length).toBeGreaterThan(0)
  expect(panel.getByText(/27\.440/)).toBeTruthy()
  await user.click(panel.getByRole('tab', {name:'策略比較'}))
  expect(panel.getByRole('heading', {name:'共同指標比較圖'})).toBeTruthy()
  await user.click(panel.getByRole('tab', {name:'排程甘特圖'}))
  expect(panel.getByRole('heading', {name:'一般派工甘特圖'})).toBeTruthy()
  expect(panel.getByRole('heading', {name:'CP-SAT 甘特圖'})).toBeTruthy()
  expect(panel.getAllByText(/先前實測紀錄/).length).toBeGreaterThan(1)
  expect(fetcher.mock.calls.filter(([, init]) => init.method === 'POST')).toHaveLength(0)
})

it('polls a live comparison for work-unit progress, then switches all four raw strategies', async () => {
  let complete: (job: AnalyticsJob) => void = () => {}
  const polling = new Promise<AnalyticsJob>(resolve => {complete = resolve})
  const report = liveReport()
  const max = report.strategies.find(row => row.strategy === 'MIN_MAX_WAITING_TIME')!
  Object.assign(max, {
    solverStatus:'UNKNOWN', objectiveValue:null, bestBound:null, relativeGap:null, runtimeSec:'5.004',
    optimalityProven:false, javaValidation:'NOT_RUN', hardConstraintValidation:'NOT_RUN', metrics:null,
    improvementPercent:{}, utilizationChangePoints:{}, assignments:[],
  })
  const fetcher = stubApi({
    [analytics + '/jobs']: mockJob(),
    [analytics + '/jobs/' + jobId]: polling,
  })
  const {panel, user} = await openAnalytics()
  const sizes = within(panel.getByLabelText('受檢者規模')).getAllByRole('option')
  expect(sizes.map(option => option.textContent)).toEqual(['10 人', '30 人', '50 人', '100 人'])
  await user.selectOptions(panel.getByLabelText('求解方式'), 'COLD')
  await user.click(panel.getByRole('button', {name:'執行即時比較'}))

  expect(await panel.findByText('已完成 2 / 5')).toBeTruthy()
  expect(panel.getByText(/已經過 3 秒.*預算 5 秒/)).toBeTruthy()
  const batch = panel.getByRole('progressbar', {name:'批次比較進度'})
  expect(batch.getAttribute('value')).toBe('2')
  expect(batch.getAttribute('max')).toBe('5')
  expect(panel.getByRole('progressbar', {name:'目前求解階段'}).hasAttribute('value')).toBe(false)
  expect((panel.getByRole('button', {name:'執行即時比較'}) as HTMLButtonElement).disabled).toBe(true)
  await waitFor(() => expect(fetcher.mock.calls.some(([path]) => path === analytics + '/jobs/' + jobId)).toBe(true))
  await act(async () => {complete(mockJob({status:'COMPLETED', completedCount:5, activity:null, elapsedSec:0,
    solverBudgetSec:null, report}))})
  expect(await panel.findByText('即時求解結果')).toBeTruthy()
  expect(panel.queryByRole('progressbar', {name:'目前求解階段'})).toBeNull()

  const post = fetcher.mock.calls.find(([path, init]) => path === analytics + '/jobs' && init.method === 'POST')
  expect(new Headers(post?.[1].headers).get('X-HC-SCHEDULER-CSRF')).toBe('csrf-fixture')
  expect(JSON.parse(String(post?.[1].body))).toEqual({scenarioId:scenario.id, mode:'COLD'})
  await user.selectOptions(panel.getByLabelText('分析時間單位'), 'seconds')
  await user.click(panel.getByRole('tab', {name:'策略比較'}))
  for (const strategy of Object.values(strategyLabels)) {
    const button = panel.getByRole('button', {name:strategy})
    await user.click(button)
    expect(button.getAttribute('aria-pressed')).toBe('true')
  }
  const total = panel.getByRole('button', {name:strategyLabels.MIN_TOTAL_WAITING_TIME})
  await user.click(total)
  expect(panel.getAllByText(/−51\.3/).length).toBeGreaterThan(0)
  expect(panel.getAllByText(/10,?145/).length).toBeGreaterThan(0)
  await user.click(panel.getByRole('tab', {name:'求解證據'}))
  const fallback = within(panel.getByRole('region', {name:'保底選擇'}))
  expect(fallback.getByText('一般派工')).toBeTruthy()
  expect(fallback.getByText('6,705 秒')).toBeTruthy()

  await user.click(panel.getByRole('tab', {name:'策略比較'}))
  await user.click(panel.getByRole('button', {name:strategyLabels.MIN_MAX_WAITING_TIME}))
  await user.click(panel.getByRole('tab', {name:'求解證據'}))
  const evidence = within(panel.getByRole('region', {name:'原始 CP-SAT 求解證據'}))
  expect(evidence.getByText(/UNKNOWN/)).toBeTruthy()
})

it('submits a custom budget and makes the saved server report reloadable', async () => {
  const report = {...liveReport(), elapsedSec:25.5, solverLimits:{...liveReport().solverLimits, wallTimeSec:15}}
  const job = mockJob({status:'COMPLETED', completedCount:5, activity:null, elapsedSec:0, solverBudgetSec:null, report})
  const preset = {id:'run-test', label:'新實驗', scenarioId:scenario.id, mode:'COLD', recordedAt:report.recordedAt}
  const fetcher = stubApi({
    [analytics + '/jobs']: job,
    [analytics + '/jobs/' + jobId + '/save']: preset,
    [analytics + '/saved/run-test']: {...report, source:'SAVED'},
  })
  const {panel, user} = await openAnalytics()
  await user.selectOptions(panel.getByLabelText('求解方式'), 'COLD')
  await user.selectOptions(panel.getByLabelText('每種策略求解預算'), '15')
  expect(panel.getByText('四種策略合計預算 60 秒')).toBeTruthy()
  await user.click(panel.getByRole('button', {name:'執行即時比較'}))
  expect(await panel.findByText('實際完成時間 25.5 秒')).toBeTruthy()
  const post = fetcher.mock.calls.find(([path, init]) => path === analytics + '/jobs' && init.method === 'POST')
  expect(JSON.parse(String(post?.[1].body))).toEqual({scenarioId:scenario.id, mode:'COLD', solverBudgetSec:15})
  await user.click(panel.getByRole('button', {name:'保存實驗結果'}))
  expect(await panel.findByText(/已保存/)).toBeTruthy()
  expect((panel.getByLabelText('先前實測紀錄') as HTMLSelectElement).value).toBe('run-test')
  await user.click(panel.getByRole('button', {name:'載入實測結果'}))
  expect(await panel.findByText('新實驗', {selector:'.analytics-provenance span'})).toBeTruthy()
})

it('keeps failed run diagnostics visible and permits a retry', async () => {
  const report = liveReport()
  const failedReport: AnalyticsReport = {
    ...report, baseline: {...report.baseline, status:'TIMEOUT', javaValidation:'NOT_RUN',
      hardConstraintValidation:'NOT_RUN', errorCode:'BASELINE_TIMEOUT', metrics:null, assignments:[]},
    strategies: report.strategies.map(row => ({
      ...row, solverStatus:'SOLVER_ERROR', objectiveValue:null, bestBound:null, relativeGap:null, runtimeSec:null,
      optimalityProven:false, javaValidation:'NOT_RUN', hardConstraintValidation:'NOT_RUN',
      errorCode:'SOLVER_EXECUTION_FAILED', metrics:null, baselineObjective:null,
      improvementPercent:{}, utilizationChangePoints:{}, assignments:[],
      selected:{source:'NONE', objective:null, metrics:null, assignments:[]},
    })),
  }
  stubApi({
    [analytics + '/jobs']: mockJob({status:'FAILED', completedCount:5, activity:null, elapsedSec:0, solverBudgetSec:null,
      report:failedReport, errorCode:'ANALYTICS_NO_VERIFIED_RESULT'}),
  })
  const {panel, user} = await openAnalytics()
  await user.selectOptions(panel.getByLabelText('求解方式'), 'COLD')
  const run = panel.getByRole<HTMLButtonElement>('button', {name:'執行即時比較'})
  await user.click(run)
  expect((await panel.findByRole('alert')).textContent).toMatch(/ANALYTICS_NO_VERIFIED_RESULT/)
  await user.click(panel.getByRole('tab', {name:'求解證據'}))
  expect(panel.getAllByText(/SOLVER_ERROR/).length).toBeGreaterThan(0)
  expect(run.disabled).toBe(false)
})
