// @vitest-environment jsdom
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {App} from '../../App'

const first = {taskId:'T1', occurrenceNo:1, offeringId:'O1', examId:'E1', examName:'胸部 X 光',
  stationId:'S002', stationName:'X 光站', startSec:30, endSec:50}
const second = {...first, taskId:'T2', offeringId:'O2', examId:'E2', examName:'血液檢查',
  stationId:'S001', stationName:'抽血站', startSec:65, endSec:85}
const third = {...second, taskId:'T3', offeringId:'O3', examId:'E3', examName:'心電圖', startSec:120, endSec:140}
const fixture = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', patientId:'P001', patientName:'合成受檢甲',
  epochAt:'2026-11-21T08:00:00+08:00', status:'NEW', errorCode:null, planVersion:null, candidateVersion:null,
  completedCount:0, totalCount:3, stations:[{id:'S002', name:'X 光站'}, {id:'S001', name:'抽血站'}],
  assignments:[], candidate:[], completed:[], solverStatus:null, javaValidation:null}
const prefix = '/api/v2/scheduler-demo'
const initial = {...fixture, status:'INITIAL_READY', candidateVersion:'version-1', candidate:[first, second, third],
  solverStatus:'OPTIMAL', javaValidation:'PASSED'}
const applied = {...initial, status:'ACTIVE', planVersion:'version-1', candidateVersion:null,
  assignments:[first, second, third], candidate:[]}
const completed = {...applied, planVersion:'version-2', completedCount:1, assignments:[{...second, startSec:95, endSec:115}, third],
  completed:[{assignment:first, completedSec:65}]}

afterEach(() => { cleanup(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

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
        view = afterComplete
        return Response.json({success:true, message:'已完成'})
      default: throw Error('Unexpected integrated demo request ' + url)
    }
  })
  vi.stubGlobal('fetch', requests)
  const user = userEvent.setup()
  function open(path: string) {
    render(<MemoryRouter initialEntries={['/demo/integrated/' + path]}>
      <App/>
    </MemoryRouter>)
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
  open('admin')
  await connect()
  await user.click(await screen.findByRole('button', {name:'產生初始排程'}))
  await user.click(await screen.findByRole('button', {name:'套用於本次展示'}))
  await screen.findByText('version-1')

  await user.click(within(screen.getByRole('navigation', {name:'展示角色'})).getByRole('link', {name:'受檢者'}))
  expect(within(screen.getByRole('region', {name:'下一站'})).getByText('X 光站 (S002)')).toBeTruthy()
  expect(screen.getByText(/08:00:30/)).toBeTruthy()
  expect(screen.queryByRole('button', {name:'產生初始排程'})).toBeNull()

  await user.click(within(screen.getByRole('navigation', {name:'展示角色'})).getByRole('link', {name:'工作人員'}))
  await user.type(screen.getByLabelText('站點代碼'), 'S002')
  expect(within(screen.getByRole('region', {name:'站點安排'})).getByText('胸部 X 光')).toBeTruthy()
  await user.click(screen.getByRole('button', {name:'判斷是否可進行檢查'}))
  await user.click(await screen.findByRole('button', {name:'確認完成'}))
  await screen.findByText('正在重排，暫停下一站指引。')

  await user.click(within(screen.getByRole('navigation', {name:'展示角色'})).getByRole('link', {name:'受檢者'}))
  expect(screen.queryByText(/預計檢查時間/)).toBeNull()
  setView(completed)
  await screen.findByText('version-2', {}, {timeout:2_500})
  expect(within(screen.getByRole('region', {name:'下一站'})).getByText('抽血站 (S001)')).toBeTruthy()
  expect(screen.getByText(/08:01:35/)).toBeTruthy()
  await user.click(within(screen.getByRole('navigation', {name:'展示角色'})).getByRole('link', {name:'管理後台'}))
  const progress = screen.getByRole('region', {name:'共同進度'})
  expect(progress.textContent).toContain('version-2')
  expect(progress.textContent).toContain('1 / 3')
  expect(progress.textContent).toContain('SYNTHETIC / NOT_PUBLISHED')
})

it('hides previous assignments after a failed replan and preserves completion', async () => {
  const {open, connect, setView} = setup()
  setView({...completed, status:'REPLAN_FAILED', errorCode:'CHECK_FAILED', assignments:[]})
  open('patient')
  await connect()
  expect(await screen.findByText('重排失敗，暫停下一站指引。')).toBeTruthy()
  expect(screen.getByRole('region', {name:'共同進度'}).textContent).toContain('1 / 3')
  expect(screen.queryByText(/08:01:35/)).toBeNull()
  expect(screen.queryByRole('button', {name:'重試重排'})).toBeNull()
})

it('keeps the demo disabled unless the opt-in exactly matches', () => {
  const {open, requests} = setup()
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', '')
  open('admin')
  expect(screen.getByRole('heading', {name:'找不到此頁面'})).toBeTruthy()
  expect(requests).not.toHaveBeenCalled()
})

it('refuses a response that claims publication', async () => {
  const {open, connect, setView} = setup()
  setView({...applied, publicationStatus:'PUBLISHED'})
  open('patient')
  await connect()
  expect((await screen.findByRole('alert')).textContent).toContain('排程服務傳回無效的資料')
  expect(screen.queryByText('version-1')).toBeNull()
})
