// @vitest-environment jsdom
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {App} from '../../App'
import {loginReply, resetSessions, signIn} from './oneClickTestSupport'

const prefix = '/api/v2/scheduler-demo'
const exams = ['抽血', '視力', '身高體重', '血壓', '心電圖']
const id = (n: number) => 'P' + String(n).padStart(3, '0')
const patients = Array.from({length:100}, (_, i) => ({
  patientId:id(i + 1), patientName:'合成受檢者 ' + String(i + 1).padStart(3, '0'),
  completedCount:i === 0 ? 1 : 0, totalCount:5,
  exams:exams.map((examName, k) => ({taskId:'T' + (i * 10 + k), examId:'E00' + (k + 1), examName})),
  declinedOptional:[{taskId:'T' + (i * 10 + 9), examId:'E010', examName:'骨密度'}],
}))
const slot = (i: number, k: number) => ({patientId:id(i + 1), taskId:'T' + (i * 10 + k), occurrenceNo:1,
  offeringId:'O' + k, examId:'E00' + (k + 1), examName:exams[k], stationId:'S00' + (k + 1),
  stationName:'合成' + exams[k] + '站', startSec:600 * k + 3 * i + 30, endSec:600 * k + 3 * i + 60})
const done = {assignment:slot(0, 0), completedSec:60}
const assignments = patients.flatMap((_, i) => exams.map((__, k) => slot(i, k)))
  .filter(row => row.taskId !== 'T0').sort((a, b) => a.startSec - b.startSec)
const view = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', epochAt:'2026-11-21T08:00:00+08:00',
  status:'ACTIVE', errorCode:null, planVersion:'version-7', candidateVersion:null, completedCount:1, totalCount:500, sessionId:'904400101',
  stations:exams.map((examName, k) => ({id:'S00' + (k + 1), name:'合成' + examName + '站'})),
  patients, assignments, candidate:[], completed:[done], solverStatus:'FEASIBLE', javaValidation:'PASSED'}

const comparison = {status:'NOT_REQUESTED', errorCode:null, inputHash:null, progress:null, candidates:[]}
const planState = {sessionId:'904400101', revision:3, epochAt:'2026-11-21T08:00:00+08:00',
  active:{version:'version-7', parentVersion:null, runId:'run-1', solverStatus:'FEASIBLE', javaValidation:'PASSED', slots:[]},
  planBasis:1, replanPending:false, completed:[], inProgress:[]}

afterEach(() => { cleanup(); resetSessions(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

// V2.1 U1: the patient reads only its own visit from /integrated/me after logging in as itself.
const own42 = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', epochAt:view.epochAt, status:'ACTIVE',
  errorCode:null, planVersion:'version-7', guidanceAvailable:true, patientId:'P042', patientName:'合成受檢者 042',
  completedCount:0, totalCount:5, next:slot(41, 0),
  exams:exams.map((_, k) => ({...patients[41].exams[k], state:'PENDING', stationId:slot(41, k).stationId,
    stationName:slot(41, k).stationName, startSec:slot(41, k).startSec, endSec:slot(41, k).endSec, completedSec:null})),
  declinedOptional:patients[41].declinedOptional, solverStatus:'FEASIBLE', javaValidation:'PASSED', progress:null}

async function openPatient() {
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const login = loginReply(url, init)
    if (login) return login
    if (url === prefix + '/integrated/me') return Response.json(own42)
    throw Error('Unexpected request ' + url)
  }))
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={['/patient']}><App/></MemoryRouter></QueryClientProvider>)
  const user = userEvent.setup()
  await user.clear(await screen.findByLabelText('受檢者代碼'))
  await user.type(screen.getByLabelText('受檢者代碼'), 'P042')
  await user.click(screen.getByRole('button', {name:'登入'}))
  return user
}

async function open(path: string) {
  vi.stubEnv('DEV', true)
  vi.stubEnv('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true')
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const login = loginReply(url, init)
    if (login) return login
    if (url === prefix + '/csrf') return Response.json({token:'fixture-csrf'})
    if (url === prefix + '/integrated') return Response.json(view)
    if (url === prefix + '/integrated/initial-comparison') return Response.json(comparison)
    if (url === '/api/v2/sessions/904400101/plan-state') return Response.json(planState)
    throw Error('Unexpected request ' + url)
  }))
  const client = new QueryClient({defaultOptions:{queries:{retry:false}}})
  render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}><App/></MemoryRouter></QueryClientProvider>)
  const user = userEvent.setup()
  await signIn(user)
  return user
}

it('pages and filters 100 synthetic visits and lists the applied schedule', async () => {
  const user = await open('/admin')
  await screen.findByRole('heading', {name:'當日健檢進度'})
  const table = screen.getByRole('table')
  expect(within(table).getAllByRole('row')).toHaveLength(21)
  expect(screen.getByRole('navigation', {name:'受檢者一覽分頁'}).textContent).toContain('第 1 / 5 頁')
  await user.type(screen.getByLabelText('搜尋受檢者'), 'P042')
  expect(within(table).getAllByRole('row')).toHaveLength(2)
  expect(within(table).getByText('合成受檢者 042')).toBeTruthy()
  expect(screen.getByText('今日排程已套用；後續調整請使用「動態排程調整」。')).toBeTruthy()
  const schedule = screen.getByRole('navigation', {name:'排程安排分頁'})
  expect(schedule.textContent).toContain('共 499 筆')
  await user.selectOptions(screen.getByLabelText('篩選受檢者'), 'P042')
  expect(screen.queryByRole('navigation', {name:'排程安排分頁'})).toBeNull()
})

it('shows only the selected visit, its next station and its declined optional exam', async () => {
  await openPatient()
  expect(await screen.findByText('合成受檢者 042')).toBeTruthy()
  const next = screen.getByRole('region', {name:'下一站建議'})
  expect(within(next).getByText('合成抽血站')).toBeTruthy()
  expect(within(next).getByText(/08:02:33/)).toBeTruthy()
  expect(screen.getByText(/選做項目（未選，不排入）/).textContent).toContain('骨密度')
  const pending = screen.getByRole('region', {name:'待完成項目'})
  expect(within(pending).getAllByRole('listitem')).toHaveLength(5)
  expect(within(screen.getByRole('region', {name:'已完成項目'})).queryAllByRole('listitem')).toHaveLength(0)
})
