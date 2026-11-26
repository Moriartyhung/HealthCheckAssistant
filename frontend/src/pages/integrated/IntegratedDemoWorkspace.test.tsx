// @vitest-environment jsdom
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, waitFor, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter, useLocation} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {App} from '../../App'

const first = {patientId:'P001', taskId:'T1', occurrenceNo:1, offeringId:'O1', examId:'E1', examName:'胸部 X 光',
  stationId:'S002', stationName:'X 光站', startSec:30, endSec:50}
const second = {...first, taskId:'T2', offeringId:'O2', examId:'E2', examName:'血液檢查',
  stationId:'S001', stationName:'抽血站', startSec:65, endSec:85}
const third = {...second, taskId:'T3', offeringId:'O3', examId:'E3', examName:'心電圖', startSec:120, endSec:140}
const person = {patientId:'P001', patientName:'合成受檢甲', completedCount:0, totalCount:3,
  exams:[first, second, third].map(({taskId, examId, examName}) => ({taskId, examId, examName}))}
const fixture = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED',
  epochAt:'2026-11-21T08:00:00+08:00', status:'NEW', errorCode:null, planVersion:null, candidateVersion:null,
  completedCount:0, totalCount:3, stations:[{id:'S002', name:'X 光站'}, {id:'S001', name:'抽血站'}],
  patients:[person], assignments:[], candidate:[], completed:[], solverStatus:null, javaValidation:null}
const prefix = '/api/v2/scheduler-demo'
const initial = {...fixture, status:'INITIAL_READY', candidateVersion:'version-1', candidate:[first, second, third],
  solverStatus:'OPTIMAL', javaValidation:'PASSED'}
const applied = {...initial, status:'ACTIVE', planVersion:'version-1', candidateVersion:null,
  assignments:[first, second, third], candidate:[]}
const completed = {...applied, planVersion:'version-2', completedCount:1, patients:[{...person, completedCount:1}], assignments:[{...second, startSec:95, endSec:115}, third],
  completed:[{assignment:first, completedSec:65}]}

afterEach(() => { cleanup(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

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
  let view: unknown = fixture
  let afterComplete: unknown = completed
  const requests = vi.fn(async (url: string, init?: RequestInit) => {
    const headers = new Headers(init?.headers)
    expect(headers.get('Authorization')).toBe('Basic ' + btoa('synthetic:test-secret'))
    if (init?.method === 'POST') expect(headers.get('X-HC-SCHEDULER-CSRF')).toBe('fixture-csrf')
    switch (url) {
      case prefix + '/csrf': return Response.json({token:'fixture-csrf'})
      case prefix + '/integrated': return Response.json(view)
      case prefix + '/integrated/initial':
        view = initial
        return Response.json(view)
      case prefix + '/integrated/apply':
        expect(headers.get('X-HC-Demo-Plan-Version')).toBe('version-1')
        view = applied
        return Response.json(view)
      case prefix + '/integrated/ws1':
        expect(headers.get('X-HC-Demo-Plan-Version')).toBe('version-1')
        expect(headers.get('X-HC-Demo-Patient')).toBe('P001')
        expect(headers.get('X-HC-Demo-Station')).toBe('S002')
        return Response.json({allowed:true, message:'可以進行檢查', examName:'胸部 X 光', remainingExams:[], code1:'CODE-ONE'})
      case prefix + '/integrated/ws2':
        expect(headers.get('X-HC-Demo-Code')).toBe('CODE-ONE')
        expect(headers.get('X-HC-Demo-Patient')).toBe('P001')
        expect(headers.get('X-HC-Demo-Station')).toBe('S002')
        expect(headers.get('X-HC-Demo-Plan-Version')).toBe('version-1')
        view = afterComplete
        return Response.json({success:true, message:'已完成'})
      default: throw Error('Unexpected integrated demo request ' + url)
    }
  })
  vi.stubGlobal('fetch', requests)
  const user = userEvent.setup()
  function open(path: string) {
    renderApp(path)
  }
  async function connect() {
    await user.type(await screen.findByLabelText('測試帳號'), 'synthetic')
    await user.type(screen.getByLabelText('測試密碼'), 'test-secret')
    await user.click(screen.getByRole('button', {name:'連線至展示服務'}))
  }
  return {
    user, open, connect, requests,
    setView: (next: unknown) => { view = next },
    setAfterComplete: (next: unknown) => { afterComplete = next },
  }
}

it('shares an applied version across roles and shows the replan after WS2', async () => {
  const {user, open, connect, setView, setAfterComplete} = setup()
  setAfterComplete({...completed, status:'REPLANNING', planVersion:'version-1', assignments:[]})
  open('/admin')
  await connect()
  await screen.findByRole('heading', {name:'當日健檢進度'})
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(nav.tabIndex).toBe(0)
  expect(within(nav).getAllByRole('link').map(link => link.getAttribute('href'))).toEqual(['/staff', '/patient', '/admin'])
  const tools = screen.getByRole('region', {name:'進階工具'})
  expect(within(tools).getByRole('link', {name:'排程演算法分析'}).getAttribute('href')).toBe('/admin/v2/scheduler-demo')
  expect(screen.getAllByRole('link', {name:'管理後台'})).toHaveLength(1)
  expect(within(nav).getByRole('link', {name:'管理後台'}).getAttribute('aria-current')).toBe('page')
  expect(within(nav).getByRole('link', {name:'管理後台'}).getAttribute('href')).toBe('/admin')
  await user.click(await screen.findByRole('button', {name:'產生初始排程'}))
  await user.click(await screen.findByRole('button', {name:'套用於本次展示'}))
  await screen.findByText('version-1')

  await user.click(within(screen.getByRole('navigation', {name:'工作空間導覽'})).getByRole('link', {name:'受檢者'}))
  expect(screen.getByLabelText('目前網址').textContent).toBe('/patient')
  expect(within(nav).getByRole('link', {name:'受檢者'}).getAttribute('aria-current')).toBe('page')
  expect(within(nav).getByRole('link', {name:'管理後台'}).hasAttribute('aria-current')).toBe(false)
  expect(screen.getByRole('heading', {name:'我的健檢進度'})).toBeTruthy()
  expect(screen.getByRole('region', {name:'待完成項目'})).toBeTruthy()
  expect(screen.getByRole('region', {name:'已完成項目'})).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText('X 光站')).toBeTruthy()
  expect(screen.getByText(/08:00:30/)).toBeTruthy()
  expect(screen.queryByRole('button', {name:'產生初始排程'})).toBeNull()

  await user.click(within(screen.getByRole('navigation', {name:'工作空間導覽'})).getByRole('link', {name:'工作人員'}))
  expect(screen.getByLabelText('目前網址').textContent).toBe('/staff')
  expect(screen.getByRole('heading', {name:'工作人員作業'})).toBeTruthy()
  await user.clear(screen.getByLabelText('站點代碼'))
  await user.type(screen.getByLabelText('站點代碼'), 'S002')
  expect(within(screen.getByRole('region', {name:'站點安排'})).getByText('胸部 X 光')).toBeTruthy()
  await user.click(screen.getByRole('button', {name:'判斷是否可進行檢查'}))
  await user.click(await screen.findByRole('button', {name:'確定完成此站點'}))
  await screen.findByText('正在重排，暫停下一站指引。')

  await user.click(within(screen.getByRole('navigation', {name:'工作空間導覽'})).getByRole('link', {name:'受檢者'}))
  expect(screen.queryByText(/預計檢查時間/)).toBeNull()
  const pending = screen.getByRole('region', {name:'待完成項目'})
  expect(within(pending).getByText('血液檢查')).toBeTruthy()
  expect(within(pending).getByText('心電圖')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText('胸部 X 光')).toBeTruthy()
  setView(completed)
  await screen.findByText('version-2', {}, {timeout:2_500})
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText('抽血站')).toBeTruthy()
  expect(screen.getByText(/08:01:35/)).toBeTruthy()
  await user.click(within(screen.getByRole('navigation', {name:'工作空間導覽'})).getByRole('link', {name:'管理後台'}))
  const row = within(screen.getByRole('table')).getByRole('row', {name:/P001/})
  expect(row.textContent).toContain('1 / 3')
  expect(screen.getByText('version-2')).toBeTruthy()
  expect(screen.getByText(/SYNTHETIC \/ NOT_PUBLISHED/)).toBeTruthy()
}, 15_000)

it('opens the existing analysis page from the admin advanced tools', async () => {
  const {user, open, connect} = setup()
  open('/admin')
  await connect()
  const tools = await screen.findByRole('region', {name:'進階工具'})
  await user.click(within(tools).getByRole('link', {name:'排程演算法分析'}))
  expect(await screen.findByRole('heading', {name:'排程演算法分析'})).toBeTruthy()
  expect(screen.getByLabelText('目前網址').textContent).toBe('/admin/v2/scheduler-demo')
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(within(nav).getByRole('link', {name:'管理後台'}).getAttribute('aria-current')).toBe('page')
})

it('hides previous assignments after a failed replan and preserves completion', async () => {
  const {open, connect, setView} = setup()
  setView({...completed, status:'REPLAN_FAILED', errorCode:'CHECK_FAILED', assignments:[]})
  open('/patient')
  await connect()
  expect(await screen.findByText('重排失敗，暫停下一站指引。')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText('胸部 X 光')).toBeTruthy()
  expect(screen.queryByText(/08:01:35/)).toBeNull()
  expect(screen.queryByRole('button', {name:'重試重排'})).toBeNull()
})

it('redirects the previous integrated link to its canonical role', async () => {
  const {open} = setup()
  open('/demo/integrated/staff')
  await screen.findByLabelText('測試帳號')
  expect(screen.getByLabelText('目前網址').textContent).toBe('/staff')
})

it('keeps the demo disabled unless the opt-in exactly matches', () => {
  const {open, requests} = setup()
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', '')
  open('/demo/integrated/admin')
  expect(screen.getByRole('heading', {name:'找不到此頁面'})).toBeTruthy()
  expect(requests).not.toHaveBeenCalled()
})

it('refuses a response that claims publication', async () => {
  const {open, connect, setView} = setup()
  setView({...applied, publicationStatus:'PUBLISHED'})
  open('/patient')
  await connect()
  expect((await screen.findByRole('alert')).textContent).toContain('排程服務傳回無效的資料')
  expect(screen.queryByText('version-1')).toBeNull()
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
  expect(screen.queryByLabelText('測試帳號')).toBeNull()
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

// Opt in against a freshly started, isolated synthetic backend. The bridge emulates
// Vite's same-origin proxy and the browser cookie jar for Node's fetch.
it.skipIf(!process.env.HC_SYNTHETIC_ROLES_PORT)('reads the real Python replan on all three canonical routes', async () => {
  const port = process.env.HC_SYNTHETIC_ROLES_PORT
  const username = process.env.HC_SYNTHETIC_ROLES_USER
  const password = process.env.HC_SYNTHETIC_ROLES_PASSWORD
  if (!port || !/^[0-9]{2,5}$/.test(port) || !username || !password) throw new Error('Missing loopback demo settings')
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')

  const nativeFetch = globalThis.fetch
  let csrfCookie = ''
  const failedRequests: string[] = []
  vi.stubGlobal('fetch', async (path: string, init?: RequestInit) => {
    if (path !== prefix + '/csrf' && !path.startsWith(prefix + '/integrated')) {
      throw new Error('Unexpected API request ' + path)
    }
    const headers = new Headers(init?.headers)
    headers.set('Origin', 'http://127.0.0.1:5173')
    if (csrfCookie) headers.set('Cookie', csrfCookie)
    const response = await nativeFetch('http://127.0.0.1:' + port + path, {...init, headers})
    for (const setCookie of response.headers.getSetCookie()) {
      const [cookie] = setCookie.split(';', 1)
      if (cookie.startsWith('HC_V2_SCHEDULER_CSRF=')) {
        csrfCookie = cookie === 'HC_V2_SCHEDULER_CSRF=' ? '' : cookie
      }
    }
    if (!response.ok) {
      const failure = await response.clone().json().catch(() => null)
      failedRequests.push((init?.method ?? 'GET') + ' ' + path + ' ' + response.status + ' ' + (failure?.code ?? ''))
    }
    return response
  })

  function reportFailure(error: unknown): never {
    if (failedRequests.length) throw new Error(failedRequests.join('; '), {cause:error})
    const alert = screen.queryByRole('alert')
    if (alert?.textContent) throw new Error(alert.textContent, {cause:error})
    throw error
  }

  const user = userEvent.setup()
  renderApp('/admin')
  await user.type(await screen.findByLabelText('測試帳號'), username)
  await user.type(screen.getByLabelText('測試密碼'), password)
  await user.click(screen.getByRole('button', {name:'連線至展示服務'}))
  await user.click(await screen.findByRole('button', {name:'產生初始排程'}, {timeout:10_000}).catch(reportFailure))
  const apply = await screen.findByRole<HTMLButtonElement>('button', {name:'套用於本次展示'}, {timeout:18_000}).catch(reportFailure)
  await waitFor(() => expect(apply.disabled).toBe(false), {timeout:5_000})
  await user.click(apply)
  await screen.findByText('展示排程已套用', {}, {timeout:8_000}).catch(reportFailure)
  const version = () => screen.getByText(/目前排程版本/).querySelector('code')?.textContent
  const initialVersion = version()
  const go = (name: string) => user.click(within(screen.getByRole('navigation', {name:'工作空間導覽'})).getByRole('link', {name}))

  expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(11)
  const next = () => screen.getByRole('region', {name:'下一站建議'})
  async function selectPatient(id: string) {
    await user.selectOptions(screen.getByLabelText('合成受檢者代碼'), id)
    await user.click(screen.getByRole('button', {name:'查看進度'}))
  }
  async function runVisit(id: string, fromVersion: string | undefined) {
    await go('受檢者')
    await selectPatient(id)
    const detail = await within(next()).findByText(/· S[0-9]{3}$/, {}, {timeout:8_000})
    const station = detail.textContent?.match(/S[0-9]{3}$/)?.[0]
    if (!station) throw new Error('Missing verified station')
    expect(version()).toBe(fromVersion)
    await go('工作人員')
    await user.clear(screen.getByLabelText('病歷號'))
    await user.type(screen.getByLabelText('病歷號'), id)
    await user.click(screen.getByRole('button', {name:'查詢'}))
    await user.type(screen.getByLabelText('站點代碼'), station)
    expect(within(screen.getByRole('region', {name:'站點安排'})).getAllByText(id).length).toBeGreaterThan(0)
    await user.click(screen.getByRole('button', {name:'判斷是否可進行檢查'}))
    await user.click(await screen.findByRole('button', {name:'確定完成此站點'}, {timeout:12_000}).catch(reportFailure))
    await waitFor(() => expect(version()).not.toBe(fromVersion), {timeout:18_000}).catch(reportFailure)
    return version()
  }

  const firstRevision = await runVisit('P001', initialVersion)
  await go('管理後台')
  const patientRow = (id: string) => within(screen.getByRole('table')).getByRole('row', {name:new RegExp(id)})
  expect(patientRow('P001').textContent).toContain('1 / 3')
  expect(patientRow('P002').textContent).toContain('0 / 4')
  const secondRevision = await runVisit('P002', firstRevision)
  await go('受檢者')
  await selectPatient('P002')
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText(/完成於/)).toBeTruthy()
  await go('管理後台')
  expect(patientRow('P001').textContent).toContain('1 / 3')
  expect(patientRow('P002').textContent).toContain('1 / 4')
  expect(patientRow('P003').textContent).toContain('0 / 5')
  expect(screen.getByText(/Java 驗算 PASSED · Solver (OPTIMAL|FEASIBLE)/)).toBeTruthy()
  expect(version()).toBe(secondRevision)
}, 45_000)

it('keeps the selected patient’s next station and completed exams separate while showing a shared station queue', async () => {
  const {user, open, connect, setView} = setup()
  const otherFirst = {...first, patientId:'P002', taskId:'B1', examName:'合成聽力檢查', startSec:65, endSec:85}
  const otherSecond = {...second, patientId:'P002', taskId:'B2', examName:'合成視力檢查', startSec:140, endSec:160}
  const otherThird = {...third, patientId:'P002', taskId:'B3', examName:'合成血壓檢查', startSec:190, endSec:210}
  const other = {...person, patientId:'P002', patientName:'合成受檢乙', exams:[otherFirst, otherSecond, otherThird]}
  setView({...completed, patients:[completed.patients[0], other], totalCount:6,
    assignments:[otherFirst, ...completed.assignments, otherSecond, otherThird]})
  open('/patient')
  await connect()
  await screen.findByText('合成受檢甲')
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText('抽血站')).toBeTruthy()
  expect(screen.queryByText('合成聽力檢查')).toBeNull()
  await user.selectOptions(screen.getByLabelText('合成受檢者代碼'), 'P002')
  await user.click(screen.getByRole('button', {name:'查看進度'}))
  expect(await screen.findByText('合成受檢乙')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText(/合成聽力檢查/)).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText('尚無已完成項目')).toBeTruthy()
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  await user.click(within(nav).getByRole('link', {name:'工作人員'}))
  await user.type(screen.getByLabelText('站點代碼'), 'S001')
  const queue = within(screen.getByRole('region', {name:'站點安排'}))
  expect(queue.getAllByText('P001').length).toBeGreaterThan(0)
  expect(queue.getAllByText('P002').length).toBeGreaterThan(0)
  await user.click(within(nav).getByRole('link', {name:'管理後台'}))
  expect(screen.getByRole('row', {name:/P001/}).textContent).toContain('1 / 3')
  expect(screen.getByRole('row', {name:/P002/}).textContent).toContain('0 / 3')
})

it('rejects an assignment attributed to the wrong patient', async () => {
  const {open, connect, setView} = setup()
  setView({...applied, assignments:[{...first, patientId:'P002'}, second, third]})
  open('/patient')
  await connect()
  expect((await screen.findByRole('alert')).textContent).toContain('排程服務傳回無效的資料')
  expect(screen.queryByText('version-1')).toBeNull()
})
