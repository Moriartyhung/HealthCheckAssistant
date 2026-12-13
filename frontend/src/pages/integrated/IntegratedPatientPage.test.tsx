// @vitest-environment jsdom
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {App} from '../../App'
import {bearerFor, loginReply, resetSessions} from './oneClickTestSupport'

// V2.2: each patient signs in with one click using its patient code and reads only `GET /integrated/me`.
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
  exams, declinedOptional:[], solverStatus:'OPTIMAL', javaValidation:'PASSED', progress:null,
  nextStationStatus:'CURRENT_PLAN', previousPlanVersion:null}
const unplaced = (exam: typeof exams[number]) => ({...exam, stationId:null, stationName:null, startSec:null, endSec:null})
const firstDone = [{...exams[0], state:'COMPLETED', completedSec:65}]
const failed = {...own, status:'REPLAN_FAILED', errorCode:'CHECK_FAILED', guidanceAvailable:false, next:null,
  solverStatus:null, javaValidation:null, completedCount:1, nextStationStatus:'FAILED_PLAN_RETAINED',
  exams:[...firstDone, unplaced(exams[1]), unplaced(exams[2])]}
const replanJob = {kind:'REPLAN', phase:'SOLVING', startedAt:'2026-11-21T00:00:00Z', finishedAt:null, elapsedMs:3_500,
  serverTime:'2026-11-21T00:00:03.500Z', solverStatus:null, javaValidation:null, outcome:null}
const waiting = {...own, completedCount:1, nextStationStatus:'WAITING_FOR_REPLAN',
  next:{...own.next, taskId:'T2', offeringId:'O2', examId:'E2', examName:'血液檢查', stationId:'S001', stationName:'抽血站', startSec:65, endSec:85},
  exams:[...firstDone, exams[1], exams[2]]}
const replanning = {...failed, status:'REPLANNING', errorCode:null, nextStationStatus:'REPLANNING', progress:replanJob}
const updated = {...waiting, planVersion:'version-2', previousPlanVersion:'version-1', nextStationStatus:'NEW_PLAN_ACTIVE',
  next:{...waiting.next, stationId:'S003', stationName:'心電圖站', startSec:95, endSec:115},
  exams:[...firstDone, {...exams[1], stationId:'S003', stationName:'心電圖站', startSec:95, endSec:115}, exams[2]],
  progress:{...replanJob, phase:'DONE', finishedAt:'2026-11-21T00:00:05Z', elapsedMs:5_000}}

afterEach(() => { cleanup(); resetSessions(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

function setup(body: unknown = own, status = 200) {
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  const state = {body, status}
  const requests = vi.fn(async (url: string, init?: RequestInit) => {
    const login = loginReply(url, init)
    if (login) {
      const patientId = JSON.parse(String(init?.body)).patientId
      return patientId === 'P404' ? Response.json({code:'PATIENT_NOT_FOUND'}, {status:404}) : login
    }
    expect(init?.method ?? 'GET').toBe('GET')
    if (url !== prefix + '/integrated/me') throw Error('Unexpected patient request ' + url)
    return state.status === 200 ? Response.json(state.body) : Response.json({code:'UNAUTHENTICATED'}, {status:state.status})
  })
  vi.stubGlobal('fetch', requests)
  const user = userEvent.setup()
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={['/patient']}><App/></MemoryRouter></QueryClientProvider>)
  async function login(account?: string) {
    const field = await screen.findByLabelText('受檢者代碼')
    if (account !== undefined) {
      await user.clear(field)
      await user.type(field, account)
    }
    await user.click(screen.getByRole('button', {name:'登入'}))
  }
  const authorization = () => new Headers(requests.mock.calls.at(-1)?.[1]?.headers).get('Authorization')
  return {user, requests, login, authorization, state}
}

it('signs a patient in with one click and shows only its own visit, without passwords or a roster', async () => {
  const {login, requests, authorization} = setup()
  expect(await screen.findByRole('heading', {name:'受檢者登入'})).toBeTruthy()
  expect(screen.queryByLabelText(/密碼/)).toBeNull()
  expect(screen.queryByRole('combobox')).toBeNull()
  expect(requests).not.toHaveBeenCalled()
  await login()
  expect(await screen.findByText('合成受檢甲')).toBeTruthy()
  expect(JSON.parse(String(requests.mock.calls[0][1]?.body))).toEqual({role:'PATIENT', patientId:'P001'})
  expect(authorization()).toBe(bearerFor('PATIENT', 'P001'))
  const next = within(screen.getByRole('region', {name:'下一站建議'}))
  expect(next.getByText('X 光站')).toBeTruthy()
  expect(next.getByText(/預計檢查時間 08:00:30–08:00:50/)).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'待完成項目'})).getByText('心電圖')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText('尚無已完成項目')).toBeTruthy()
  expect(document.body.textContent).not.toMatch(/version-1|SYNTHETIC|NOT_PUBLISHED|revision|P5|P6|Solver/)
})

it('refuses anything that is not a patient code before sending', async () => {
  const {login, requests} = setup()
  await login('staff')
  expect((await screen.findByRole('alert')).textContent).toContain('受檢者代碼')
  expect(requests).not.toHaveBeenCalled()
})

it('upper-cases the patient code before signing in', async () => {
  const {login, authorization} = setup()
  await login('p001')
  expect(await screen.findByText('合成受檢甲', {}, {timeout:3_000})).toBeTruthy()
  expect(authorization()).toBe(bearerFor('PATIENT', 'P001'))
})

it('explains an unknown patient code without showing any visit', async () => {
  const {login} = setup()
  await login('P404')
  expect((await screen.findByRole('alert')).textContent).toContain('找不到這位受檢者')
  expect(screen.queryByText('合成受檢甲')).toBeNull()
})

it('rejects a response that belongs to another patient', async () => {
  const {login} = setup({...own, patientId:'P002'})
  await login()
  expect((await screen.findByRole('alert')).textContent).toContain('無法辨識的資料')
  expect(screen.queryByText('合成受檢甲')).toBeNull()
})

it('pauses guidance after a failed replan and keeps completed exams', async () => {
  const {login} = setup(failed)
  await login()
  await screen.findByText('合成受檢甲')
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText('下一站暫時無法更新，請依現場工作人員指示。')).toBeTruthy()
  expect(screen.queryByText(/預計檢查時間/)).toBeNull()
  const done = within(screen.getByRole('region', {name:'已完成項目'}))
  expect(done.getByText('胸部 X 光')).toBeTruthy()
  expect(done.getByText('完成於 08:01:05')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'待完成項目'})).getAllByText('尚未排入時段')).toHaveLength(2)
})

it('shows the next-station update progress and switches to the new station when the new plan is active', async () => {
  const {login, state} = setup(own)
  await login()
  await screen.findByText('合成受檢甲')
  expect(screen.queryByRole('region', {name:'下一站更新進度'})).toBeNull()

  state.body = waiting
  const progress = await screen.findByRole('region', {name:'下一站更新進度'}, {timeout:3_000})
  expect(progress.textContent).toContain('正在為您更新下一站')
  expect(progress.textContent).toContain('檢查已完成，等待排程調整')

  state.body = replanning
  expect(await screen.findByText(/正在重新安排下一站/, {}, {timeout:3_000})).toBeTruthy()
  expect(screen.getByText('健檢整體完成進度')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText('胸部 X 光')).toBeTruthy()

  state.body = updated
  expect(await screen.findByText('下一站已更新。', {}, {timeout:3_000})).toBeTruthy()
  expect(screen.queryByRole('region', {name:'下一站更新進度'})).toBeNull()
  expect(within(screen.getByRole('region', {name:'下一站建議'})).getByText('心電圖站')).toBeTruthy()
  expect(within(screen.getByRole('region', {name:'已完成項目'})).getByText('胸部 X 光')).toBeTruthy()
  expect(document.body.textContent).not.toMatch(/version-2|revision|Solver|P5|P6/)
}, 15_000)

it('returns to sign-in when the token expires, and logs out', async () => {
  const {user, login, state} = setup(own)
  await login()
  await screen.findByText('合成受檢甲')
  await user.click(screen.getByRole('button', {name:'登出'}))
  expect(await screen.findByRole('heading', {name:'受檢者登入'})).toBeTruthy()
  state.status = 401
  await login()
  expect((await screen.findByRole('alert', {}, {timeout:3_000})).textContent).toContain('登入已逾時')
  expect(screen.getByRole('heading', {name:'受檢者登入'})).toBeTruthy()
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
