// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, waitFor, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {readFileSync} from 'node:fs'
import {App} from '../../App'

const route = '/admin/v2/scheduler-demo'
const api = '/api/v2/scheduler-demo'
const scenarioId = 'synthetic-flow'
const jobId = '6b8222f0-85cf-48b4-9ca1-adb7112bf1f7'
const strategies = ['MIN_TOTAL_WAITING_TIME', 'MIN_MAKESPAN', 'MIN_MAX_WAITING_TIME', 'MIN_TOTAL_TARDINESS']
const scenarios = [{id: scenarioId, label: '合成流程', sessionLabel: '測試場次', visitCount: 1, horizonSec: 100}]
const assignment = {visitId:'V01', taskId:'T01', checkpointId:'S01', examCode:'EXAM', startSec:25, endSec:75, orderNo:'1'}
const result = {
  objectiveType: strategies[0], solverStatus:'OPTIMAL', objectiveValue:'25', bestBound:'25', relativeGap:'0', runtimeSec:'0.050567891',
  inputHash:'a'.repeat(64), javaValidation:'PASSED', publicationStatus:'NOT_PUBLISHED', errorCode:null,
  metrics:{totalWaitingSec:25, averageWaitingSec:'25', maxWaitingSec:25, makespanSec:75, totalTardinessSec:0, tardyVisits:0},
  byVisit:[{id:'V01', label:'合成受檢者', assignments:[assignment]}],
  byStation:[{id:'S01', label:'合成站點', assignments:[assignment]}],
}
const job = {id:jobId, scenarioId, status:'COMPLETED', results:[result], publicationStatus:'NOT_PUBLISHED'}

beforeEach(() => {vi.stubEnv('DEV', true)})
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs()})

function stubApi(overrides: Record<string, unknown> = {}) {
  const bodies: Record<string, unknown> = {
    '/scenarios': scenarios, '/strategies': strategies, '/csrf': {token:'csrf-fixture'},
    [`/scenarios/${scenarioId}/runs/${strategies[0]}`]: {...job, status:'RUNNING', results:[]},
    [`/scenarios/${scenarioId}/comparisons`]: {...job, results:strategies.map(objectiveType => ({...result, objectiveType}))},
    [`/jobs/${jobId}`]: job,
    ...overrides,
  }
  const fetcher = vi.fn(async (url: string, init: RequestInit) => {
    if (url === '/api/admin/progress') return Response.json([])
    if (!init.signal || !url.startsWith(api) || !(url.slice(api.length) in bodies)) throw Error(`unexpected request ${url}`)
    const body = bodies[url.slice(api.length)]
    return body instanceof Response ? body : Response.json(body)
  })
  vi.stubGlobal('fetch', fetcher)
  return fetcher
}

function open() {
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[route]}><App/></MemoryRouter></QueryClientProvider>)
}

async function connect() {
  const user = userEvent.setup()
  await user.type(await screen.findByLabelText('測試帳號'), 'scheduler-fixture')
  await user.type(screen.getByLabelText('測試密碼'), 'fixture-password')
  await user.click(screen.getByRole('button', {name:'連線並載入情境'}))
  return user
}

it('omits the route and link when the local development gate is disabled', () => {
  const fetcher = stubApi()
  vi.stubEnv('DEV', false)
  open()
  expect(screen.getByRole('heading', {name:'找不到此頁面'})).toBeTruthy()
  expect(document.querySelector(`a[href="${route}"]`)).toBeNull()
  expect(fetcher).not.toHaveBeenCalled()
})

it('authorizes only scheduler-demo calls and plots validated service intervals in both views', async () => {
  const fetcher = stubApi()
  open()
  await screen.findByRole('heading', {name:'排程演算法分析'}, {timeout:5_000})
  expect(fetcher).not.toHaveBeenCalled()
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(within(nav).queryByRole('link', {name:'排程演算法分析'})).toBeNull()
  const user = await connect()
  await user.click(await screen.findByRole('button', {name:'執行策略'}))
  const interval = await screen.findByRole('listitem', {name:/EXAM.*25.*75/})
  expect(parseFloat(interval.style.left)).toBeCloseTo(25 / 75 * 100)
  expect(parseFloat(interval.style.width)).toBeCloseTo((75 - 25) / 75 * 100)
  expect(within(screen.getByRole('region', {name:'受檢者排程時間軸'})).getByText('合成受檢者')).toBeTruthy()
  const visitTable = screen.getByRole('table', {name:'受檢者排程明細'})
  expect(within(visitTable).getByText('25')).toBeTruthy()
  expect(within(visitTable).getByText('75')).toBeTruthy()
  await user.click(screen.getByRole('button', {name:'依站點'}))
  expect(screen.getByText('合成站點')).toBeTruthy()
  const stationInterval = screen.getByRole('listitem', {name:/EXAM.*25.*75/})
  const bar = within(stationInterval).getByRole('button')
  await user.click(bar)
  const detail = screen.getByText(/EXAM · 25–75 秒 · 受檢者 V01 · 站點 S01/)
  expect(stationInterval.parentElement?.nextElementSibling).toBe(detail)
  const globalCss = readFileSync('src/index.css', 'utf8')
  const schedulerCss = readFileSync('src/pages/admin/v2SchedulerDemo.css', 'utf8')
  const globalButtonRule = globalCss.match(/^button \{.*\}/m)?.[0]
  const barButtonRule = schedulerCss.match(/\.scheduler-interval button\s*\{[^{}]+\}/)?.[0]
  expect(globalButtonRule).toBeDefined()
  expect(barButtonRule).toBeDefined()
  render(<style>{[globalButtonRule, barButtonRule].join('\n')}</style>)
  expect(getComputedStyle(screen.getByRole('button', {name:'依站點'})).minHeight).toBe('48px')
  expect(getComputedStyle(bar).minHeight).toBe('0px')

  const post = fetcher.mock.calls.find(([, init]) => init.method === 'POST')
  expect(post?.[0]).toBe(`${api}/scenarios/${scenarioId}/runs/MIN_TOTAL_WAITING_TIME`)
  expect(post?.[1].body).toBeUndefined()
  expect(new Headers(post?.[1].headers).get('X-HC-SCHEDULER-CSRF')).toBe('csrf-fixture')
  expect(fetcher.mock.calls.map(([url]) => url)).toEqual([
    `${api}/scenarios`, `${api}/strategies`, `${api}/csrf`, post?.[0], `${api}/jobs/${jobId}`,
  ])
  expect(fetcher.mock.calls.every(([, init]) => init.credentials === 'same-origin'
    && init.redirect === 'error' && new Headers(init.headers).get('Authorization') === 'Basic c2NoZWR1bGVyLWZpeHR1cmU6Zml4dHVyZS1wYXNzd29yZA==')).toBe(true)
})

it('shows all comparison strategies and hides rejected schedules when switching details', async () => {
  stubApi({[`/scenarios/${scenarioId}/comparisons`]: {...job, results:strategies.map((objectiveType, index) => index === 1
    ? {...result, objectiveType, solverStatus:'CHECK_FAILED', javaValidation:'REJECTED', errorCode:'VALIDATION_FAILED', metrics:null, byVisit:[], byStation:[]}
    : {...result, objectiveType})}})
  open()
  const user = await connect()
  await user.click(await screen.findByRole('button', {name:'比較四種策略'}))
  const table = await screen.findByRole('table', {name:'排程策略比較'})
  expect(within(table).getAllByRole('row')).toHaveLength(5)
  expect(within(table).getByRole('columnheader', {name:'求解時間（秒）'})).toBeTruthy()
  expect(within(table).getByRole('columnheader', {name:'相對差距'})).toBeTruthy()
  expect(within(table).getAllByText('0.051')).toHaveLength(4)
  expect(within(table).queryByText(result.runtimeSec)).toBeNull()
  await user.click(within(table).getByRole('button', {name:'最小化場次完工時間'}))
  expect(screen.getAllByText('VALIDATION_FAILED').length).toBeGreaterThan(0)
  expect(screen.queryByRole('listitem', {name:/EXAM/})).toBeNull()
  expect(screen.getByText(/此結果未通過 Java 驗證/)).toBeTruthy()
})

it('formats comparison gaps and keeps all strategy labels in the horizontal scroll container', async () => {
  const gaps = ['0.000000000000', '0.1742', '0.3529', null]
  stubApi({[`/scenarios/${scenarioId}/comparisons`]: {...job, results:strategies.map((objectiveType, index) => ({
    ...result, objectiveType, relativeGap:gaps[index],
  }))}})
  open()
  const user = await connect()
  await user.click(await screen.findByRole('button', {name:'比較四種策略'}))
  const table = await screen.findByRole('table', {name:'排程策略比較'})
  const rows = within(table).getAllByRole('row').slice(1)
  expect(rows.map(row => row.lastElementChild?.textContent)).toEqual(['0.00%', '17.42%', '35.29%', '—'])
  expect(screen.getByText(result.objectiveType)).toBeTruthy()
  expect(screen.getByText('0.000000000000')).toBeTruthy()
  const labels = ['最小化總等待時間', '最小化場次完工時間', '最小化最長等待時間', '最小化總逾期時間']
  const strategyButtons = rows.map((row, index) => within(row).getByRole('button', {name:labels[index]}))
  expect(strategyButtons.map(button => button.textContent)).toEqual(labels)

  render(<style>{readFileSync('src/pages/admin/v2SchedulerDemo.css', 'utf8')}</style>)
  const scrollContainer = table.parentElement!
  expect(getComputedStyle(scrollContainer).overflowX).toBe('auto')
  expect(getComputedStyle(scrollContainer).maxWidth).toBe('100%')
  expect(getComputedStyle(rows[0].firstElementChild!).minWidth).toBe('12rem')
  expect(getComputedStyle(strategyButtons[1]).whiteSpace).toBe('normal')
  expect(getComputedStyle(strategyButtons[1]).height).toBe('auto')
  expect(getComputedStyle(rows[0].lastElementChild!).whiteSpace).toBe('nowrap')
})

it('keeps whole solver status codes visible in the scrollable comparison table', async () => {
  const statuses = ['OPTIMAL', 'FEASIBLE', 'INFEASIBLE', 'SOLVER_ERROR']
  stubApi({[`/scenarios/${scenarioId}/comparisons`]: {...job, results:strategies.map((objectiveType, index) => ({
    ...result, objectiveType, solverStatus:statuses[index],
    ...(index >= 2 && {javaValidation:'NOT_RUN', metrics:null, byVisit:[], byStation:[]}),
    ...(index === 3 && {errorCode:'SOLVER_UNAVAILABLE'}),
  }))}})
  open()
  const user = await connect()
  await user.click(await screen.findByRole('button', {name:'比較四種策略'}))
  const table = await screen.findByRole('table', {name:'排程策略比較'})
  render(<style>{readFileSync('src/pages/admin/v2Readonly.css', 'utf8') + '\n' + readFileSync('src/pages/admin/v2SchedulerDemo.css', 'utf8')}</style>)
  for (const status of statuses) {
    const label = within(table).getByText(status)
    expect(getComputedStyle(label).whiteSpace).toBe('nowrap')
    expect(getComputedStyle(label).overflowWrap).toBe('normal')
    expect(getComputedStyle(label.closest('td')!).minWidth).toBe('8.5rem')
  }
  expect(getComputedStyle(within(table).getByRole('columnheader', {name:'求解狀態'})).minWidth).toBe('8.5rem')
  expect(getComputedStyle(table.parentElement!).overflowX).toBe('auto')
  expect(getComputedStyle(within(table).getByText('SOLVER_UNAVAILABLE')).display).toBe('block')
})

it.each([
  ['INFEASIBLE', null, '不適用', '沒有可行排程，無指派需要驗證。'],
  ['SOLVER_ERROR', 'SOLVER_UNAVAILABLE', '未執行', '求解器執行異常，無可展示的排程時段。'],
  ['TIMEOUT', 'SOLVER_TIMEOUT', '未執行', '求解逾時，無可展示的排程時段。'],
  ['UNKNOWN', null, '未執行', '求解器未能判定是否有可行排程。'],
])('explains %s without exposing assignments or treating it as a validation rejection', async (solverStatus, errorCode, validationLabel, message) => {
  stubApi({[`/jobs/${jobId}`]: {...job, results:[{
    ...result, solverStatus, javaValidation:'NOT_RUN', errorCode, metrics:null, byVisit:[], byStation:[],
  }]}})
  open()
  const user = await connect()
  await user.click(await screen.findByRole('button', {name:'執行策略'}))
  expect(await screen.findByText(message)).toBeTruthy()
  expect(screen.getByText(solverStatus)).toBeTruthy()
  if (errorCode) expect(screen.getByText(errorCode)).toBeTruthy()
  expect(screen.getByText('Java 驗證').nextElementSibling?.textContent).toBe(validationLabel)
  expect(screen.queryByText(/此結果未通過 Java 驗證/)).toBeNull()
  expect(screen.queryByRole('heading', {name:'排程時間軸'})).toBeNull()
  expect(screen.queryByRole('table', {name:'受檢者排程明細'})).toBeNull()
})

it('keeps the original Admin navigation and progress route available', async () => {
  stubApi()
  open()
  const user = userEvent.setup()
  await screen.findByRole('heading', {name:'排程演算法分析'}, {timeout:5_000})
  const admin = screen.getByRole('link', {name:'管理後台'})
  expect(admin.getAttribute('href')).toBe('/admin')
  await user.click(admin)
  expect(await screen.findByRole('heading', {name:'當日健檢進度'})).toBeTruthy()
  expect(await screen.findByText('當日沒有受檢者')).toBeTruthy()
})

it('rejects a comparison response spanning different input hashes', async () => {
  const path = '/scenarios/' + scenarioId + '/comparisons'
  stubApi({[path]: {...job, results:strategies.map((objectiveType, index) => ({
    ...result, objectiveType, inputHash: index === 3 ? 'b'.repeat(64) : result.inputHash,
  }))}})
  open()
  const user = await connect()
  await user.click(await screen.findByRole('button', {name:'比較四種策略'}))
  expect((await screen.findByRole('alert')).textContent).toMatch(/傳回無效的資料/)
  expect(screen.queryByRole('table', {name:'排程策略比較'})).toBeNull()
})

it('aborts an in-flight job request when leaving and clears credentials on reentry', async () => {
  const fetcher = stubApi()
  fetcher.mockImplementationOnce(async () => Response.json(scenarios))
    .mockImplementationOnce(async () => Response.json(strategies))
    .mockImplementationOnce(async () => Response.json({token:'csrf-fixture'}))
  const page = open()
  const user = await connect()
  fetcher.mockImplementationOnce(() => new Promise(() => {}))
  await user.click(await screen.findByRole('button', {name:'執行策略'}))
  await waitFor(() => expect(fetcher.mock.calls[3]).toBeDefined())
  expect(screen.getByText('正在求解並等待 Java 驗證…')).toBeTruthy()
  for (const name of ['執行策略', '比較四種策略']) {
    const button = screen.getByRole<HTMLButtonElement>('button', {name})
    expect(button.disabled).toBe(true)
    await user.click(button)
  }
  expect(fetcher.mock.calls.filter(([, init]) => init.method === 'POST')).toHaveLength(1)
  const signal = fetcher.mock.calls[3][1].signal
  expect(signal?.aborted).toBe(false)
  page.unmount()
  expect(signal?.aborted).toBe(true)
  open()
  expect((await screen.findByLabelText<HTMLInputElement>('測試帳號')).value).toBe('')
  expect((screen.getByLabelText<HTMLInputElement>('測試密碼')).value).toBe('')
})

it('keeps the solve action available after a busy response and a completed job with no results', async () => {
  const run = `/scenarios/${scenarioId}/runs/MIN_TOTAL_WAITING_TIME`
  const replies: Record<string, unknown> = {[run]: new Response(null, {status:429})}
  const fetcher = stubApi(replies)
  open()
  const user = await connect()
  const button = await screen.findByRole<HTMLButtonElement>('button', {name:'執行策略'})
  await user.click(button)
  expect((await screen.findByRole('alert')).textContent).toMatch(/排程服務正忙/)
  expect(button.disabled).toBe(false)
  fetcher.mockImplementationOnce(async () => Response.json({token:'new-token'}))
    .mockImplementationOnce(async () => Response.json({...job, results:[]}))
  await user.click(button)
  await screen.findByText('求解完成，服務未回傳策略結果。')
  expect(screen.queryByRole('alert')).toBeNull()
  expect(button.disabled).toBe(false)
})
