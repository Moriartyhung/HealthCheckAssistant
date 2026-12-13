// @vitest-environment jsdom
/**
 * V2.2 product integration across the three roles: one-click sign-in per role, the admin compares strategies and applies
 * one, staff start／complete with P2／P3, and every role reads the same applied version.
 */
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, waitFor, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter, useLocation} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {App} from '../../App'
import {bearerFor, loginReply, resetSessions, signIn} from './oneClickTestSupport'

const SESSION = '904400101'
const first = {patientId:'P001', taskId:'1001', occurrenceNo:1, offeringId:'31', examId:'E1', examName:'胸部 X 光',
  stationId:'S002', stationName:'X 光站', startSec:30, endSec:50}
const second = {...first, taskId:'1002', offeringId:'32', examId:'E2', examName:'血液檢查',
  stationId:'S001', stationName:'抽血站', startSec:65, endSec:85}
const third = {...second, taskId:'1003', offeringId:'33', examId:'E3', examName:'心電圖', startSec:120, endSec:140}
const person = {patientId:'P001', patientName:'合成受檢甲', completedCount:0, totalCount:3,
  exams:[first, second, third].map(({taskId, examId, examName}) => ({taskId, examId, examName}))}
const fixture = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED',
  epochAt:'2026-11-21T08:00:00+08:00', status:'NEW', errorCode:null, planVersion:null, candidateVersion:null,
  completedCount:0, totalCount:3, stations:[{id:'S002', name:'X 光站'}, {id:'S001', name:'抽血站'}],
  patients:[person], assignments:[], candidate:[], completed:[], solverStatus:null, javaValidation:null, progress:null,
  sessionId:SESSION}
const prefix = '/api/v2/scheduler-demo'
const applied = {...fixture, status:'ACTIVE', planVersion:'CAND-MK', assignments:[first, second, third],
  solverStatus:'OPTIMAL', javaValidation:'PASSED'}
const completed = {...applied, planVersion:'SYN-2', completedCount:1, patients:[{...person, completedCount:1}],
  assignments:[{...second, startSec:95, endSec:115}, third], completed:[{assignment:first, completedSec:65}]}
const hash = 'c'.repeat(64)
// Shaped like the backend record: BigDecimal averages as numeric strings, utilization per station.
const metrics = (makespanSec: number, averageWaitingSec: number, maxWaitingSec: number) => ({makespanSec,
  averageWaitingSec:averageWaitingSec.toFixed(2), maxWaitingSec, totalWaitingSec:averageWaitingSec, tardyVisits:0,
  totalTardinessSec:0, averageVisitDurationSec:'600.00', totalTravelSec:60, averageTravelSec:'20.00',
  stationUtilizationPercent:{S001:'40.00', S002:'35.50'}})
const option = (strategy: string, version: string | null, measures: ReturnType<typeof metrics> | null, status = 'OPTIMAL') => ({
  candidateVersion:version, assignments:version ? [first, second, third] : [],
  result:{strategy, objective:strategy, status:measures ? status : 'SOLVER_ERROR', javaValidation:version ? 'PASSED' : 'NOT_RUN',
    errorCode:measures ? null : 'SOLVER_EXECUTION_FAILED', inputHash:hash, objectiveValue:null, bestBound:null, relativeGap:null,
    optimalityProven:status === 'OPTIMAL' && !!measures, elapsedMs:900, solverRuntimeSec:null, metrics:measures,
    makespanSavedSec:null, improvementPercent:{}}})
const notRequested = {status:'NOT_REQUESTED', errorCode:null, inputHash:null, progress:null, candidates:[]}
const running = {status:'RUNNING', errorCode:null, inputHash:hash, candidates:[],
  progress:{kind:'INITIAL_COMPARISON', phase:'SOLVING', startedAt:'2026-12-08T04:00:00Z', finishedAt:null, elapsedMs:18_000,
    serverTime:'2026-12-08T04:00:18Z', currentStrategy:'MIN_MAKESPAN', completedStrategies:2, totalStrategies:5}}
const ready = {status:'READY', errorCode:null, inputHash:hash, progress:null, candidates:[
  option('GENERAL_DISPATCH', 'CAND-BASE', metrics(4485, 600, 1800), 'COMPLETE'),
  option('MIN_TOTAL_WAITING_TIME', 'CAND-TW', metrics(4600, 300, 900)),
  option('MIN_MAKESPAN', 'CAND-MK', metrics(4410, 700, 1500)),
  option('MIN_MAX_WAITING_TIME', 'CAND-MW', metrics(4500, 420, 800), 'FEASIBLE'),
  option('MIN_TOTAL_TARDINESS', null, null)]}

afterEach(() => { cleanup(); resetSessions(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

function CurrentPath() {
  return <output aria-label="目前網址">{useLocation().pathname}</output>
}

function renderApp(path: string) {
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>
    <App/><CurrentPath/>
  </MemoryRouter></QueryClientProvider>)
}

function setup() {
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  const state: {view: unknown; comparison: unknown; afterComplete: unknown; revision: number; inProgress: string[]} =
    {view:fixture, comparison:notRequested, afterComplete:completed, revision:1, inProgress:[]}
  const commands: {url: string; headers: Headers}[] = []
  const requests = vi.fn(async (url: string, init?: RequestInit) => {
    const login = loginReply(url, init)
    if (login) return login
    const headers = new Headers(init?.headers)
    const token = headers.get('Authorization')
    const admin = token === bearerFor('ADMIN')
    // Every request after the one-click login carries the role's token, the CSRF reads included.
    expect([bearerFor('ADMIN'), bearerFor('STAFF')]).toContain(token)
    const post = init?.method === 'POST'
    if (post) commands.push({url, headers})
    switch (url) {
      case prefix + '/csrf': return Response.json({token:'scheduler-csrf'})
      case prefix + '/integrated': return Response.json(state.view)
      case prefix + '/integrated/initial-comparison':
        expect(admin).toBe(true)
        if (post) {
          expect(headers.get('X-HC-SCHEDULER-CSRF')).toBe('scheduler-csrf')
          state.comparison = running
          state.view = {...fixture, status:'INITIAL_RUNNING', progress:running.progress}
        }
        return Response.json(state.comparison, {status:post ? 202 : 200})
      case prefix + '/integrated/apply':
        expect(admin).toBe(true)
        expect(headers.get('X-HC-Demo-Plan-Version')).toBe('CAND-MK')
        state.view = applied
        state.comparison = {...ready, status:'APPLIED'}
        return Response.json(applied)
      case '/api/v2/plan-store/csrf': return Response.json({headerName:'X-HC-V2-CSRF', token:'planstore-csrf'})
      case `/api/v2/sessions/${SESSION}/plan-state`: {
        const view = state.view as typeof applied
        const slots = view.assignments.map(({taskId, offeringId, startSec, endSec}) => ({taskId, offeringId, startSec, endSec}))
        return Response.json({sessionId:SESSION, revision:state.revision, epochAt:fixture.epochAt, planBasis:0, replanPending:false,
          completed:[], active:view.planVersion ? {version:view.planVersion, parentVersion:null, runId:null, solverStatus:'OPTIMAL',
            javaValidation:'PASSED', slots} : null,
          inProgress:state.inProgress.map(taskId => ({taskId, status:'IN_PROGRESS', planVersion:view.planVersion,
            plannedSlot:slots.find(slot => slot.taskId === taskId), startedSec:30, completedSec:null}))})
      }
    }
    const task = url.match(/^\/api\/v2\/sessions\/(\d+)\/tasks\/(\d+)\/(start|complete)$/)
    if (task) {
      expect(token).toBe(bearerFor('STAFF'))
      expect(headers.get('X-HC-V2-CSRF')).toBe('planstore-csrf')
      state.revision += 1
      if (task[3] === 'start') state.inProgress = [task[2]]
      else {
        state.inProgress = []
        state.view = state.afterComplete
      }
      return Response.json({sessionId:SESSION, taskId:task[2], outcome:'APPLIED', revision:state.revision, actualSec:30})
    }
    throw Error('Unexpected request ' + url)
  })
  vi.stubGlobal('fetch', requests)
  const user = userEvent.setup()
  return {user, requests, commands, state, go:(name: string) =>
    user.click(within(screen.getByRole('navigation', {name:'工作空間導覽'})).getByRole('link', {name}))}
}

it('compares strategies, applies the chosen one, and shares it with staff and patients', async () => {
  const {user, state, commands, requests, go} = setup()
  renderApp('/admin')
  expect(await screen.findByRole('heading', {name:'登入健檢管理系統'})).toBeTruthy()
  expect(screen.queryByLabelText(/密碼|帳號/)).toBeNull()
  expect(screen.queryByText(/V1|V2|WS1|WS2|SYNTHETIC|NOT_PUBLISHED|Demo|展示/)).toBeNull()
  await signIn(user)
  await screen.findByRole('heading', {name:'當日健檢進度'})
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(within(nav).getAllByRole('link').map(link => link.getAttribute('href'))).toEqual(['/staff', '/patient', '/admin'])
  const tools = screen.getByRole('region', {name:'進階工具'})
  expect(within(tools).getByRole('link', {name:'排程成效分析（進階）'}).getAttribute('href')).toBe('/admin/v2/scheduler-demo')

  const schedule = await screen.findByRole('region', {name:'健檢排程'})
  await user.click(await within(schedule).findByRole('button', {name:'產生健檢排程'}))
  const progress = await within(schedule).findByRole('region', {name:'健檢排程產生進度'})
  expect(progress.textContent).toContain('已完成策略：2 / 5')
  expect(progress.textContent).toContain('最小化整批完成時間')
  expect(within(schedule).queryByRole('button', {name:'產生健檢排程'})).toBeNull()

  state.comparison = ready
  state.view = {...fixture, status:'INITIAL_READY'}
  const card = await within(schedule).findByRole('article', {name:'最小化整批完成時間'}, {timeout:4_000})
  expect(within(card).getByText('整體完成最快')).toBeTruthy()
  expect(card.textContent).toContain('整批完成：節省 1.3 分鐘')
  expect(card.textContent).toContain('平均等待：增加 1.7 分鐘')
  expect(within(schedule).getByRole('article', {name:'最小化總等待時間'}).textContent).toContain('平均等待最短')
  expect(within(schedule).getByRole('article', {name:'最小化最長等待時間'}).textContent).toContain('最長等待最短')
  const failed = within(schedule).getByRole('article', {name:'最小化總逾時時間'})
  expect((within(failed).getByRole('button', {name:'選擇此方案'}) as HTMLButtonElement).disabled).toBe(true)
  const apply = within(schedule).getByRole('button', {name:'套用排程'}) as HTMLButtonElement
  expect(apply.disabled).toBe(true)
  await user.click(within(card).getByRole('button', {name:'選擇此方案'}))
  expect(within(schedule).getByText('目前選擇：最小化整批完成時間')).toBeTruthy()
  expect(within(schedule).getByRole('region', {name:'關鍵效益'}).textContent).toContain('節省 1.3 分鐘')
  expect(within(schedule).getByRole('group', {name:'排程時間軸比較'}).textContent).toContain('節省')
  expect(within(schedule).getByRole('table', {name: '各策略主要指標比較'}).textContent).toContain('最小化總逾時時間')
  await user.click(apply)
  await within(schedule).findByText('目前已套用：最小化整批完成時間', {}, {timeout:4_000})
  expect(commands.filter(item => item.url.endsWith('/integrated/apply'))).toHaveLength(1)
  await screen.findByText('健檢排程進行中', {}, {timeout:3_000})

  // Staff sign in on their own; the admin token is never used for P2／P3.
  await go('工作人員')
  expect(screen.getByLabelText('目前網址').textContent).toBe('/staff')
  await signIn(user)
  await user.type(await screen.findByLabelText('站點代碼'), 'S002')
  const station = await screen.findByRole('region', {name:'站點作業'})
  const row = async () => (await within(station).findAllByRole('listitem')).find(item => item.textContent?.includes('胸部 X 光'))!
  await waitFor(async () => expect((within(await row()).getByRole('button', {name:/開始檢查/}) as HTMLButtonElement).disabled).toBe(false))
  await user.click(within(await row()).getByRole('button', {name:/開始檢查/}))
  await within(station).findByText(/已開始檢查/)
  await user.click(await within(await row()).findByRole('button', {name:/完成檢查/}, {timeout:3_000}))
  await within(station).findByText(/檢查完成。系統正在為受檢者更新下一站/)
  const tasks = commands.filter(item => /\/tasks\//.test(item.url))
  expect(tasks.map(item => item.url.split('/').at(-1))).toEqual(['start', 'complete'])
  expect(tasks.every(item => item.headers.get('Authorization') === bearerFor('STAFF'))).toBe(true)
  expect(new Set(tasks.map(item => item.headers.get('Idempotency-Key'))).size).toBe(2)

  // Back to the admin: still signed in, the completion is visible.
  await go('管理後台')
  const patientRow = await screen.findByRole('row', {name:/P001/}, {timeout:3_000})
  await waitFor(() => expect(patientRow.textContent).toContain('1 / 3'))
  expect(screen.queryByRole('heading', {name:'登入健檢管理系統'})).toBeNull()

  await go('受檢者')
  expect(await screen.findByRole('heading', {name:'受檢者登入'}, {timeout:3_000})).toBeTruthy()
  expect(screen.queryByRole('table')).toBeNull()
  expect(requests.mock.calls.every(([url]) => !/\/ws[12]$/.test(String(url)))).toBe(true)
}, 30_000)

it('opens the advanced analysis page from the admin tools', async () => {
  const {user} = setup()
  renderApp('/admin')
  await signIn(user)
  const tools = await screen.findByRole('region', {name:'進階工具'})
  await user.click(within(tools).getByRole('link', {name:'排程成效分析（進階）'}))
  expect(await screen.findByRole('heading', {name:'排程演算法分析'})).toBeTruthy()
  expect(screen.getByLabelText('目前網址').textContent).toBe('/admin/v2/scheduler-demo')
})

it('redirects the previous integrated link to its canonical role', async () => {
  setup()
  renderApp('/demo/integrated/staff')
  await screen.findByRole('heading', {name:'登入工作人員工作站'})
  expect(screen.getByLabelText('目前網址').textContent).toBe('/staff')
})

it('keeps the integrated mode disabled unless the opt-in exactly matches', () => {
  const {requests} = setup()
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', '')
  renderApp('/demo/integrated/admin')
  expect(screen.getByRole('heading', {name:'找不到此頁面'})).toBeTruthy()
  expect(requests).not.toHaveBeenCalled()
})

it('refuses a response that claims publication', async () => {
  const {user, state} = setup()
  state.view = {...applied, publicationStatus:'PUBLISHED'}
  renderApp('/admin')
  await signIn(user)
  expect((await screen.findByRole('alert')).textContent).toContain('無法辨識的資料')
  expect(screen.queryByRole('table')).toBeNull()
})

it('returns to sign-in when the token has expired', async () => {
  const {user, requests} = setup()
  renderApp('/admin')
  await signIn(user)
  await screen.findByRole('heading', {name:'當日健檢進度'})
  requests.mockImplementation(async () => Response.json({code:'UNAUTHENTICATED'}, {status:401}))
  expect((await screen.findByRole('alert', {}, {timeout:3_000})).textContent).toContain('登入已逾時')
  expect(screen.getByRole('heading', {name:'登入健檢管理系統'})).toBeTruthy()
})

it('shows a shared station queue to staff and the same progress to the admin', async () => {
  const {user, state, go} = setup()
  const otherFirst = {...second, patientId:'P002', taskId:'2001', examName:'合成聽力檢查', startSec:65, endSec:85}
  const other = {...person, patientId:'P002', patientName:'合成受檢乙', totalCount:1,
    exams:[{taskId:'2001', examId:'E2', examName:'合成聽力檢查'}]}
  state.view = {...completed, patients:[completed.patients[0], other], totalCount:4,
    assignments:[otherFirst, ...completed.assignments]}
  renderApp('/staff')
  await signIn(user)
  await user.type(await screen.findByLabelText('站點代碼'), 'S001')
  const queue = within(await screen.findByRole('region', {name:'站點作業'}))
  expect(queue.getAllByText('P001').length).toBeGreaterThan(0)
  expect(queue.getAllByText('P002').length).toBeGreaterThan(0)
  await go('管理後台')
  await signIn(user)
  expect((await screen.findByRole('row', {name:/P001/})).textContent).toContain('1 / 3')
  expect(screen.getByRole('row', {name:/P002/}).textContent).toContain('0 / 1')
})

it('rejects an assignment attributed to the wrong patient', async () => {
  const {user, state} = setup()
  state.view = {...applied, assignments:[{...first, patientId:'P002'}, second, third]}
  renderApp('/admin')
  await signIn(user)
  expect((await screen.findByRole('alert')).textContent).toContain('無法辨識的資料')
})

it.each([
  ['/patient', ['/api/patients/P001/exams', '/api/patients/P001/next']],
  ['/staff', ['/api/patients/P001/exams']],
  ['/admin', ['/api/admin/progress']],
])('uses existing HTTP paths for %s when the opt-in is off', async (path, expected) => {
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'false')
  const requests = vi.fn(async (url: string) => {
    if (url.endsWith('/next')) return Response.json({nextExam:null, message:'暫無下一站'})
    if (url.endsWith('/progress')) return Response.json([])
    if (url.endsWith('/exams')) return Response.json({patientId:'P001', patientName:'測試', completedCount:0, totalCount:0, exams:[]})
    return Response.json([])
  })
  vi.stubGlobal('fetch', requests)
  renderApp(path)
  await waitFor(() => {for (const url of expected) expect(requests.mock.calls.some(([called]) => called === url)).toBe(true)})
  expect(requests.mock.calls.every(([url]) => !url.includes('/scheduler-demo/integrated'))).toBe(true)
  expect(screen.queryByRole('button', {name:'登入'})).toBeNull()
})


it('keeps the existing staff WS1 and WS2 endpoints and request bodies when the opt-in is off', async () => {
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'false')
  const requests = vi.fn(async (url: string, options?: RequestInit) => {
    if (url.endsWith('/exams')) return Response.json({
      patientId:'P001', patientName:'測試', completedCount:0, totalCount:5, exams:[],
    })
    if (url === '/api/ws1/check') {
      expect(JSON.parse(String(options?.body))).toEqual({patientId:'P001', stationId:'S002'})
      return Response.json({allowed:true, message:'可以進行檢查', remainingExams:[], code1:'LEGACY-CODE'})
    }
    if (url === '/api/ws2/complete') {
      expect(JSON.parse(String(options?.body))).toEqual({code1:'LEGACY-CODE'})
      return Response.json({success:true, message:'已完成'})
    }
    throw new Error('Unexpected request ' + url)
  })
  vi.stubGlobal('fetch', requests)
  const user = userEvent.setup()
  renderApp('/staff')
  await screen.findByText('P001 · 已完成 0 / 5 項')
  await user.click(screen.getByRole('button', {name:'判斷是否可進行檢查'}))
  await user.click(await screen.findByRole('button', {name:'確定完成此站點'}))
  await screen.findByText('已完成，可繼續判斷下一站。')
  expect(requests.mock.calls.filter(([, options]) => options?.method === 'POST').map(([path]) => path))
    .toEqual(['/api/ws1/check', '/api/ws2/complete'])
})

// Opt in against a freshly started, isolated synthetic backend started with -OneClick. The bridge emulates Vite's
// same-origin proxy and the browser cookie jar for Node's fetch. Not run unless HC_SYNTHETIC_ROLES_PORT is set.
it.skipIf(!process.env.HC_SYNTHETIC_ROLES_PORT)('runs the V2.2 flow against the real backend', async () => {
  const port = process.env.HC_SYNTHETIC_ROLES_PORT
  if (!port || !/^[0-9]{2,5}$/.test(port)) throw new Error('Missing loopback demo settings')
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  const origin = 'http://127.0.0.1:5173'
  const nativeFetch = globalThis.fetch
  const cookies = new Map<string, string>()
  const failedRequests: string[] = []
  const live = async (path: string, init?: RequestInit) => {
    if (!path.startsWith('/api/v2/')) throw new Error('Unexpected API request ' + path)
    const headers = new Headers(init?.headers)
    if ((init?.method ?? 'GET') === 'POST') headers.set('Origin', origin)
    if (cookies.size) headers.set('Cookie', [...cookies.values()].join('; '))
    const response = await nativeFetch('http://127.0.0.1:' + port + path, {...init, headers})
    for (const setCookie of response.headers.getSetCookie()) {
      const [cookie] = setCookie.split(';', 1)
      const name = cookie.split('=', 1)[0]
      if (cookie.endsWith('=')) cookies.delete(name)
      else cookies.set(name, cookie)
    }
    if (!response.ok) {
      const failure = await response.clone().json().catch(() => null)
      failedRequests.push((init?.method ?? 'GET') + ' ' + path + ' ' + response.status + ' ' + (failure?.code ?? ''))
    }
    return response
  }
  vi.stubGlobal('fetch', live)
  function reportFailure(error: unknown): never {
    if (failedRequests.length) throw new Error(failedRequests.join('; '), {cause:error})
    throw error
  }
  async function own(id: string) {
    const login = await (await nativeFetch('http://127.0.0.1:' + port + prefix + '/integrated/login', {method:'POST',
      headers:{'Content-Type':'application/json', 'X-HC-Demo-Login':'synthetic', Origin:origin},
      body:JSON.stringify({role:'PATIENT', patientId:id})})).json()
    const response = await nativeFetch('http://127.0.0.1:' + port + prefix + '/integrated/me',
      {headers:{Accept:'application/json', Authorization:'Bearer ' + login.accessToken}})
    if (!response.ok) throw new Error('Patient ' + id + ' read failed ' + response.status)
    return await response.json() as {planVersion: string | null; nextStationStatus: string;
      next: {stationId: string; examName: string} | null; exams: {state: string}[]}
  }

  const user = userEvent.setup()
  renderApp('/admin')
  await signIn(user)
  const schedule = await screen.findByRole('region', {name:'健檢排程'}, {timeout:10_000})
  await user.click(await within(schedule).findByRole('button', {name:'產生健檢排程'}, {timeout:10_000}).catch(reportFailure))
  const card = await within(schedule).findByRole('article', {name:'最小化整批完成時間'}, {timeout:400_000}).catch(reportFailure)
  await user.click(within(card).getByRole('button', {name:'選擇此方案'}))
  await user.click(within(schedule).getByRole('button', {name:'套用排程'}))
  await within(schedule).findByText('目前已套用：最小化整批完成時間', {}, {timeout:10_000}).catch(reportFailure)

  const before = await own('P001')
  const next = before.next
  if (!next || !/^S[0-9]{3}$/.test(next.stationId)) throw new Error('Missing next station for P001')
  const go = (name: string) => user.click(within(screen.getByRole('navigation', {name:'工作空間導覽'})).getByRole('link', {name}))
  await go('工作人員')
  await signIn(user)
  await user.type(await screen.findByLabelText('站點代碼'), next.stationId)
  const station = await screen.findByRole('region', {name:'站點作業'})
  const row = async () => (await within(station).findAllByRole('listitem'))
    .find(item => item.textContent?.includes('P001') && item.textContent.includes(next.examName))!
  await user.click(await within(await row()).findByRole('button', {name:/開始檢查/}, {timeout:10_000}).catch(reportFailure))
  await user.click(await within(await row()).findByRole('button', {name:/完成檢查/}, {timeout:10_000}).catch(reportFailure))
  await waitFor(async () => {
    const after = await own('P001')
    expect(after.exams.filter(exam => exam.state === 'COMPLETED')).toHaveLength(1)
    expect(after.planVersion).not.toBe(before.planVersion)
    expect(after.nextStationStatus).toBe('NEW_PLAN_ACTIVE')
  }, {timeout:120_000}).catch(reportFailure)
}, 600_000)
