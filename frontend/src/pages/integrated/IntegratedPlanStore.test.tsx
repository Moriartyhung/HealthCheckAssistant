// @vitest-environment jsdom
/**
 * V2.1 W1: the integrated three-role demo connected with the dedicated write account. Staff start／complete go through
 * P2／P3 with the P1 guard; admin produces a P5 candidate and applies it with P6; refusals keep the applied plan.
 */
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, waitFor, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {App} from '../../App'

const SESSION = '9007199254740993'
const xray = {patientId:'P001', taskId:'2001', occurrenceNo:1, offeringId:'31', examId:'E1', examName:'胸部 X 光',
  stationId:'S002', stationName:'X 光站', startSec:30, endSec:50}
const blood = {...xray, taskId:'2002', offeringId:'32', examId:'E2', examName:'血液檢查', stationId:'S001', stationName:'抽血站', startSec:65, endSec:85}
const other = {...xray, patientId:'P002', taskId:'2101', startSec:60, endSec:80}
const exams = (rows: typeof xray[]) => rows.map(({taskId, examId, examName}) => ({taskId, examId, examName}))
const view = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', epochAt:'2026-11-21T08:00:00+08:00', status:'ACTIVE',
  errorCode:null, planVersion:'SYN-1', candidateVersion:null, completedCount:0, totalCount:3,
  stations:[{id:'S002', name:'X 光站'}, {id:'S001', name:'抽血站'}],
  patients:[{patientId:'P001', patientName:'合成受檢甲', completedCount:0, totalCount:2, exams:exams([xray, blood])},
    {patientId:'P002', patientName:'合成受檢乙', completedCount:0, totalCount:1, exams:exams([other])}],
  assignments:[xray, other, blood], candidate:[], completed:[], solverStatus:'OPTIMAL', javaValidation:'PASSED', progress:null,
  sessionId:SESSION}
const slotOf = (row: typeof xray) => ({taskId:row.taskId, offeringId:row.offeringId, startSec:row.startSec, endSec:row.endSec})
const READ = 'Basic ' + btoa('synthetic:test-secret')
const WRITE = 'Basic ' + btoa('executor:writer-secret-1')
const error = (status: number, code: string) =>
  Response.json({code, message:'x', requestId:'00000000-0000-4000-8000-000000000000', details:[]}, {status})

afterEach(() => { cleanup(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

function setup() {
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  let revision = 4
  let version = 'SYN-1'
  let inProgress: string[] = []
  const queue: (Response | 'network')[] = []
  const commands: {path: string; headers: Headers}[] = []
  const requests = vi.fn(async (url: string, init?: RequestInit) => {
    const headers = new Headers(init?.headers)
    if (url.startsWith('/api/v2/scheduler-demo/')) {
      expect(headers.get('Authorization')).toBe(READ)
      if (url === '/api/v2/scheduler-demo/integrated') return Response.json({...view, planVersion:version})
      throw Error('Unexpected demo request ' + url)
    }
    if (url === `/api/v2/sessions/${SESSION}/plan-state`) {
      expect(headers.get('Authorization')).toBe(READ)
      const slots = view.assignments.map(slotOf)
      return Response.json({sessionId:SESSION, revision, epochAt:view.epochAt, planBasis:0, replanPending:false, completed:[],
        active:{version, parentVersion:null, runId:null, solverStatus:'OPTIMAL', javaValidation:'PASSED', slots},
        inProgress:inProgress.map(taskId => ({taskId, status:'IN_PROGRESS', planVersion:version, plannedSlot:slots.find(s => s.taskId === taskId), startedSec:30, completedSec:null}))})
    }
    if (url.startsWith('/api/v2/tasks/')) {
      expect(headers.get('Authorization')).toBe(READ)
      return Response.json({taskId:'2001', sessionId:SESSION, revision, status:'IN_PROGRESS',
        executions:[{taskId:'2001', status:'IN_PROGRESS', planVersion:version, plannedSlot:slotOf(xray), startedSec:30, completedSec:null}]})
    }
    expect(headers.get('Authorization')).toBe(WRITE)
    if (url === '/api/v2/plan-store/csrf') return Response.json({headerName:'X-HC-V2-CSRF', token:'planstore-csrf'})
    expect(init?.method).toBe('POST')
    expect(init?.body).toBeUndefined()
    expect(headers.get('X-HC-V2-CSRF')).toBe('planstore-csrf')
    commands.push({path:url, headers})
    const next = queue.shift()
    if (next === 'network') throw new TypeError('network')
    if (next) return next
    const task = url.match(/tasks\/(\d+)\/(start|complete)$/)
    if (task) {
      revision += 1
      inProgress = task[2] === 'start' ? [...inProgress, task[1]] : inProgress.filter(id => id !== task[1])
      return Response.json({sessionId:SESSION, taskId:task[1], outcome:'APPLIED', revision, actualSec:30})
    }
    if (url.endsWith('/replans')) return Response.json({dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', sessionId:SESSION,
      outcome:'CANDIDATE_READY', baseRevision:revision, baseVersion:version, candidateVersion:'SYN-2', solverStatus:'FEASIBLE',
      javaValidation:'PASSED', slots:[slotOf(xray), {...slotOf(blood), startSec:95, endSec:115}, slotOf(other)]})
    if (url.endsWith('/plans/SYN-2/activate')) {
      revision += 1; version = 'SYN-2'
      return Response.json({dataClass:'SYNTHETIC', sessionId:SESSION, outcome:'ACTIVATED', version:'SYN-2', parentVersion:'SYN-1', revision})
    }
    throw Error('Unexpected request ' + url)
  })
  vi.stubGlobal('fetch', requests)
  const user = userEvent.setup()
  async function connect(path: string, writer = true) {
    const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
    render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}><App/></MemoryRouter></QueryClientProvider>)
    await user.type(await screen.findByLabelText('測試帳號'), 'synthetic')
    await user.type(screen.getByLabelText('測試密碼'), 'test-secret')
    if (writer) {
      await user.type(screen.getByLabelText('寫入帳號'), 'executor')
      await user.type(screen.getByLabelText('寫入密碼'), 'writer-secret-1')
    }
    await user.click(screen.getByRole('button', {name:'連線至展示服務'}))
  }
  return {user, connect, requests, commands, queue, revision: () => revision}
}

async function chooseStation(user: ReturnType<typeof userEvent.setup>, station: string) {
  const input = await screen.findByLabelText('站點代碼')
  await user.clear(input)
  await user.type(input, station)
}

it('starts and completes the next task with P2／P3 guarded by P1, and never offers a task that is not next', async () => {
  const {user, connect, commands} = setup()
  await connect('/staff')
  await screen.findByText(/V2 寫入帳號已連線：P1 revision 4/)
  expect(screen.queryByRole('button', {name:/判斷是否可進行檢查/})).toBeNull()
  await chooseStation(user, 'S002')
  const panel = await screen.findByRole('region', {name:'V2 站點作業（P2／P3）'})
  const rows = () => within(panel).getAllByRole('listitem').filter(item => item.querySelector('button'))
  await waitFor(() => expect(rows()).toHaveLength(2))
  // P001's X-ray and P002's X-ray are both next for their visits; blood (S001) is not at this station.
  const [xrayRow, otherRow] = rows()
  expect(within(otherRow).getByRole('button', {name:/開始/}).matches(':disabled')).toBe(false)
  await user.click(within(xrayRow).getByRole('button', {name:/開始/}))
  await within(panel).findByText(/P001 胸部 X 光：已開始/)
  const start = commands[0]
  expect(start.path).toBe(`/api/v2/sessions/${SESSION}/tasks/2001/start`)
  expect([start.headers.get('X-HC-State-Rev'), start.headers.get('X-HC-Plan-Version')]).toEqual(['4', 'SYN-1'])
  expect(start.headers.get('Idempotency-Key')).toMatch(/^[A-Za-z0-9._:-]{1,64}$/)
  await waitFor(() => expect(within(rows()[0]).getByRole('button', {name:/完成/})).toBeTruthy())
  await user.click(within(rows()[0]).getByRole('button', {name:/完成/}))
  await within(panel).findByText(/P001 胸部 X 光：已完成/)
  expect(commands[1].path).toBe(`/api/v2/sessions/${SESSION}/tasks/2001/complete`)
  expect(commands[1].headers.get('X-HC-State-Rev')).toBe('5')
  expect(commands[1].headers.get('Idempotency-Key')).not.toBe(start.headers.get('Idempotency-Key'))
}, 30_000)

it('shows P4 records, explains a stale plan in plain words and resends after a network failure with the same key', async () => {
  const {user, connect, commands, queue} = setup()
  await connect('/staff')
  await screen.findByText(/V2 寫入帳號已連線：P1 revision 4/)
  await chooseStation(user, 'S002')
  const panel = await screen.findByRole('region', {name:'V2 站點作業（P2／P3）'})
  const first = async () => (await within(panel).findAllByRole('listitem')).filter(item => item.querySelector('button'))[0]
  await user.click(within(await first()).getByRole('button', {name:/紀錄/}))
  await within(panel).findByText(/進行中 · 版本 SYN-1/)

  queue.push(error(409, 'STALE_PLAN'))
  await user.click(within(await first()).getByRole('button', {name:/開始/}))
  expect(await within(panel).findByRole('alert')).toHaveProperty('textContent', expect.stringContaining('排程狀態已更新'))

  queue.push('network') // the next command never reaches the server
  await user.click(within(await first()).getByRole('button', {name:/開始/}))
  const resend = await within(panel).findByRole('button', {name:/重送（P001 開始）/})
  expect(within(panel).getByRole('alert').textContent).toContain('網路中斷')
  await user.click(resend)
  await within(panel).findByText(/P001 胸部 X 光：已開始/)
  const keys = commands.slice(-2).map(item => item.headers.get('Idempotency-Key'))
  expect(keys[0]).toBe(keys[1])
}, 30_000)

it('produces a P5 candidate, shows what changes and applies it with P6', async () => {
  const {user, connect, commands} = setup()
  await connect('/admin')
  const panel = await screen.findByRole('region', {name:'動態重排（P5／P6）'})
  await waitFor(() => expect(within(panel).getByRole('button', {name:/產生重排候選/}).matches(':disabled')).toBe(false))
  await user.click(within(panel).getByRole('button', {name:/產生重排候選/}))
  const candidate = await within(panel).findByLabelText('重排候選')
  expect(candidate.textContent).toContain('候選 SYN-2')
  expect(candidate.textContent).toContain('FEASIBLE（可行解，未證明最佳）')
  expect(candidate.textContent).toContain('其中 1 項與目前排程不同')
  expect(candidate.textContent).toContain('P001 血液檢查：08:01:05 → 08:01:35')
  expect(commands[0].headers.get('X-HC-State-Rev')).toBe('4')
  await user.click(within(panel).getByRole('button', {name:/套用此候選/}))
  await within(panel).findByText(/已套用版本 SYN-2（前一版 SYN-1）/)
  expect(commands[1].path).toBe(`/api/v2/sessions/${SESSION}/plans/SYN-2/activate`)
}, 30_000)

it('explains a failed solve without touching the applied plan, and a busy solver', async () => {
  const {user, connect, queue, commands} = setup()
  await connect('/admin')
  const panel = await screen.findByRole('region', {name:'動態重排（P5／P6）'})
  await waitFor(() => expect(within(panel).getByRole('button', {name:/產生重排候選/}).matches(':disabled')).toBe(false))
  queue.push(error(422, 'SOLVER_TIMEOUT'))
  await user.click(within(panel).getByRole('button', {name:/產生重排候選/}))
  expect((await within(panel).findByRole('alert')).textContent).toContain('原有排程維持不變。（SOLVER_TIMEOUT）')
  expect(within(panel).queryByLabelText('重排候選')).toBeNull()
  queue.push(new Response(JSON.stringify({code:'SCHEDULER_BUSY'}), {status:429}))
  await user.click(within(panel).getByRole('button', {name:/產生重排候選/}))
  await waitFor(() => expect(within(panel).getByRole('alert').textContent).toContain('SCHEDULER_BUSY'))
  expect(commands.every(item => !item.path.includes('/activate'))).toBe(true)
}, 30_000)

it('keeps the WS1／WS2 flow and offers no P5／P6 without a write account', async () => {
  const {connect, requests} = setup()
  await connect('/staff', false)
  expect(await screen.findByRole('button', {name:/判斷是否可進行檢查/})).toBeTruthy()
  expect(screen.queryByRole('region', {name:'V2 站點作業（P2／P3）'})).toBeNull()
  expect(requests.mock.calls.some(([url]) => String(url).includes('/plan-state'))).toBe(false)
})

it('refuses a write account that is incomplete or the same as the read account', async () => {
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  vi.stubGlobal('fetch', vi.fn())
  const user = userEvent.setup()
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/staff']}><App/></MemoryRouter></QueryClientProvider>)
  await user.type(await screen.findByLabelText('測試帳號'), 'synthetic')
  await user.type(screen.getByLabelText('測試密碼'), 'test-secret')
  await user.type(screen.getByLabelText('寫入帳號'), 'Synthetic')
  await user.type(screen.getByLabelText('寫入密碼'), 'writer-secret-1')
  await user.click(screen.getByRole('button', {name:'連線至展示服務'}))
  expect((await screen.findByRole('alert')).textContent).toContain('不能與展示帳號相同')
  expect(fetch).not.toHaveBeenCalled()
})
