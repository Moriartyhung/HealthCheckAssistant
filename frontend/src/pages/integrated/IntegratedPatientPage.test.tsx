// @vitest-environment jsdom
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {App} from '../../App'

// V2.1 U1: each synthetic patient logs in with its own account and reads only `GET /integrated/me`.
const prefix = '/api/v2/scheduler-demo'
const placed = (taskId: string, examId: string, examName: string, stationId: string, stationName: string,
  startSec: number) => ({taskId, examId, examName, state:'PENDING', stationId, stationName, startSec, endSec:startSec + 20,
  completedSec:null})
const exams = [placed('T1', 'E1', '胸部 X 光', 'S002', 'X 光站', 30), placed('T2', 'E2', '血液檢查', 'S001', '抽血站', 65),
  placed('T3', 'E3', '心電圖', 'S001', '抽血站', 120)]
const own = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', epochAt:'2026-11-21T08:00:00+08:00',
  status:'ACTIVE', errorCode:null, planVersion:'version-1', guidanceAvailable:true, patientId:'P001',
  patientName:'合成受檢甲', completedCount:0, totalCount:3,
  next:{patientId:'P001', taskId:'T1', occurrenceNo:1, offeringId:'O1', examId:'E1', examName:'胸部 X 光',
    stationId:'S002', stationName:'X 光站', startSec:30, endSec:50},
  exams, declinedOptional:[], solverStatus:'OPTIMAL', javaValidation:'PASSED', progress:null}
const unplaced = (exam: typeof exams[number]) => ({...exam, stationId:null, stationName:null, startSec:null, endSec:null})
const failed = {...own, status:'REPLAN_FAILED', errorCode:'CHECK_FAILED', guidanceAvailable:false, next:null,
  solverStatus:null, javaValidation:null, completedCount:1,
  exams:[{...exams[0], state:'COMPLETED', completedSec:65}, unplaced(exams[1]), unplaced(exams[2])]}

afterEach(() => { cleanup(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

function setup(body: unknown = own, status = 200) {
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  const requests = vi.fn(async (url: string, init?: RequestInit) => {
    expect(init?.method ?? 'GET').toBe('GET')
    if (url !== prefix + '/integrated/me') throw Error('Unexpected patient request ' + url)
    return status === 200 ? Response.json(body) : Response.json({code:'UNAUTHORIZED'}, {status})
  })
  vi.stubGlobal('fetch', requests)
  const user = userEvent.setup()
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={['/patient']}><App/></MemoryRouter></QueryClientProvider>)
  async function login(account: string, password = 'shared-demo-pass') {
    await user.type(await screen.findByLabelText('受檢者代碼'), account)
    await user.type(screen.getByLabelText('展示密碼'), password)
    await user.click(screen.getByRole('button', {name:'登入'}))
  }
  const authorization = () => new Headers(requests.mock.calls.at(-1)?.[1]?.headers).get('Authorization')
  return {user, requests, login, authorization}
}

it('logs a patient in with its own account and shows only its own visit, without a roster', async () => {
  const {login, requests, authorization} = setup()
  expect(await screen.findByRole('heading', {name:'受檢者登入'})).toBeTruthy()
  expect(screen.queryByRole('combobox')).toBeNull()
  expect(requests).not.toHaveBeenCalled()
  await login('P001')
  expect(await screen.findByText('合成受檢甲')).toBeTruthy()
  expect(authorization()).toBe('Basic ' + btoa('P001:shared-demo-pass'))
  const next = within(screen.getByRole('region', {name:'下一站建議'}))
  expect(next.getByText('X 光站')).toBeTruthy()
  expect(next.getByText(/預計檢查時間 08:00:30–08:00:50/)).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'待完成項目'})).getByText('心電圖')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText('尚無已完成項目')).toBeTruthy()
  expect(screen.queryByLabelText('合成受檢者代碼')).toBeNull()
  expect(requests.mock.calls.every(([url]) => url === prefix + '/integrated/me')).toBe(true)
})

it('refuses anything that is not a synthetic patient id before sending', async () => {
  const {login, requests} = setup()
  await login('staff')
  expect((await screen.findByRole('alert')).textContent).toContain('受檢者代碼')
  expect(screen.getByRole('heading', {name:'受檢者登入'})).toBeTruthy()
  expect(requests).not.toHaveBeenCalled()
})

it('upper-cases the account before logging in', async () => {
  const {login, authorization} = setup()
  await login('p001')
  expect(await screen.findByText('合成受檢甲', {}, {timeout:3_000})).toBeTruthy()
  expect(authorization()).toBe('Basic ' + btoa('P001:shared-demo-pass'))
})

it('explains a wrong password without showing any visit', async () => {
  const {login} = setup(own, 401)
  await login('P001', 'wrong')
  expect((await screen.findByRole('alert')).textContent).toContain('受檢者代碼或展示密碼不正確')
  expect(screen.queryByText('合成受檢甲')).toBeNull()
})

it('rejects a response that belongs to another patient', async () => {
  const {login} = setup({...own, patientId:'P002'})
  await login('P001')
  expect((await screen.findByRole('alert')).textContent).toContain('排程服務傳回無效的資料')
  expect(screen.queryByText('合成受檢甲')).toBeNull()
})

it('pauses guidance after a failed replan and keeps completed exams', async () => {
  const {login} = setup(failed)
  await login('P001')
  await screen.findByText('合成受檢甲')
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText('排程暫停中，請依現場工作人員指示。')).toBeTruthy()
  expect(screen.queryByText(/預計檢查時間/)).toBeNull()
  const done = within(screen.getByRole('region', {name:'已完成項目'}))
  expect(done.getByText('胸部 X 光')).toBeTruthy()
  expect(done.getByText('完成於 08:01:05')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'待完成項目'})).getAllByText('尚未排入時段')).toHaveLength(2)
})

it('shows the server-reported scheduling progress and logs out', async () => {
  const progress = {kind:'REPLAN', phase:'SOLVING', startedAt:'2026-11-21T00:00:00Z', finishedAt:null, elapsedMs:1_500,
    serverTime:'2026-11-21T00:00:01.500Z', solverStatus:null, javaValidation:null, outcome:null}
  const {user, login} = setup({...failed, status:'REPLANNING', errorCode:null, progress})
  await login('P001')
  const status = await screen.findByRole('status', {name:'自動重排進度'})
  expect(status.textContent).toContain('1.5 秒')
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText(/排程重新計算中/)).toBeTruthy()
  await user.click(screen.getByRole('button', {name:'登出 P001'}))
  expect(await screen.findByRole('heading', {name:'受檢者登入'})).toBeTruthy()
  expect(screen.queryByText('合成受檢甲')).toBeNull()
})

it('keeps the V1 patient page when the integrated opt-in is off', async () => {
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', '')
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/exams')) return Response.json({patientId:'P001', patientName:'測試', completedCount:0, totalCount:0, exams:[]})
    return Response.json({message:'目前無下一站', nextExam:null})
  }))
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={['/patient']}><App/></MemoryRouter></QueryClientProvider>)
  expect(await screen.findByLabelText('病歷號')).toBeTruthy()
  expect(screen.queryByRole('heading', {name:'受檢者登入'})).toBeNull()
})
