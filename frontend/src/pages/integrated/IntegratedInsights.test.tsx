// @vitest-environment jsdom
// UI overview panels: station load, anomaly alerts, next-station column and staff step state.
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
  .filter(row => row.taskId !== 'T0' && row.patientId !== 'P100').sort((a, b) => a.startSec - b.startSec)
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

it('summarises station load and flags a visit with pending exams but no next station', async () => {
  const user = await open('/admin')
  await screen.findByRole('heading', {name:'當日健檢進度'})
  const load = screen.getByRole('region', {name:'站點負載'})
  expect(within(load).getAllByRole('listitem')).toHaveLength(5)
  expect(within(load).getByText('待檢 98 · 已完成 1')).toBeTruthy()
  expect(within(load).getAllByText('待檢 99 · 已完成 0')).toHaveLength(4)
  const alerts = screen.getByRole('region', {name:'異常提醒'})
  expect(within(alerts).getByText(/1 位受檢者尚有待檢項目但沒有排入下一站：P100/)).toBeTruthy()
  expect(screen.getByText('檢查完成率')).toBeTruthy()
  await user.selectOptions(screen.getByLabelText('進度'), 'UNSCHEDULED')
  const table = screen.getByRole('table')
  expect(within(table).getAllByRole('row')).toHaveLength(2)
  expect(within(table).getByText('未排入')).toBeTruthy()
})

it('orders the patient checklist by schedule and marks the next station once', async () => {
  await openPatient()
  const pending = await screen.findByRole('region', {name:'待完成項目'})
  const items = within(pending).getAllByRole('listitem')
  expect(items[0].textContent).toContain('下一站')
  expect(items[1].textContent).toContain('08:12:33 起')
  expect(screen.getAllByText(/08:02:33/)).toHaveLength(1)
})

it('highlights the current staff step and the selected patient in the station queue', async () => {
  const user = await open('/staff')
  await screen.findByRole('heading', {name:'工作人員作業'})
  const flow = screen.getByLabelText('操作流程')
  expect(flow.querySelector('[aria-current="step"]')?.textContent).toContain('判斷站點')
  await user.clear(screen.getByLabelText('病歷號'))
  await user.type(screen.getByLabelText('病歷號'), 'P002')
  await user.click(screen.getByRole('button', {name:'查詢'}))
  await user.type(screen.getByLabelText('站點代碼'), 'S001')
  const queue = await screen.findByRole('region', {name:'站點作業'})
  expect(queue.querySelector('[data-selected]')?.textContent).toContain('P002')
})
