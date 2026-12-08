// @vitest-environment jsdom
import {afterEach, expect, it} from 'vitest'
import {cleanup, render, screen, within} from '@testing-library/react'
import {createIntegratedDemoApi, readProgress, type IntegratedProgress} from '../../api/v2SchedulerIntegratedDemoApi'
import {formatElapsed, SchedulingProgress} from './SchedulingProgress'

afterEach(cleanup)

const invalid = () => new Error('invalid')
const running: IntegratedProgress = {kind:'REPLAN', phase:'SOLVING', startedAt:'2026-12-02T12:00:00Z', finishedAt:null,
  elapsedMs:4_250, serverTime:'2026-12-02T12:00:04.250Z', solverStatus:null, javaValidation:null, outcome:null}
const done: IntegratedProgress = {...running, kind:'INITIAL', phase:'DONE', finishedAt:'2026-12-02T12:00:12Z', elapsedMs:12_000,
  serverTime:'2026-12-02T12:00:20Z', solverStatus:'OPTIMAL', javaValidation:'PASSED', outcome:'CANDIDATE_READY'}

it('shows the real phase and the server elapsed time while a job runs, without a percentage', () => {
  render(<SchedulingProgress progress={running}/>)
  const status = screen.getByRole('status', {name:'自動重排進度'})
  expect(status.textContent).toContain('自動重排：求解中 · 已經過 4.3 秒（伺服器計時）')
  expect(within(status).getByText('求解中').getAttribute('aria-current')).toBe('step')
  expect(within(status).getByText('已送出').getAttribute('data-done')).toBe('true')
  expect(status.textContent).not.toMatch(/%/)
})

it('shows the solver status, Java verification, outcome and total time of a finished job', () => {
  render(<SchedulingProgress progress={done}/>)
  const status = screen.getByRole('status', {name:'初始排程進度'})
  expect(status.textContent).toContain('初始排程：完成 · 共 12.0 秒（伺服器計時）')
  expect(status.textContent).toContain('求解 OPTIMAL · Java 驗算 PASSED · 結果 CANDIDATE_READY')
  expect(within(status).queryByText('完成', {selector:'li'})?.getAttribute('aria-current')).toBeNull()
})

it('shows a failure with its reason', () => {
  render(<SchedulingProgress progress={{...running, kind:'CANDIDATE', phase:'FAILED', finishedAt:'2026-12-02T12:01:00Z',
    elapsedMs:60_000, outcome:'SOLVER_TIMEOUT'}}/>)
  const status = screen.getByRole('status', {name:'重排候選（P5）進度'})
  expect(status.textContent).toContain('重排候選（P5）：失敗 · 共 1 分 0 秒')
  expect(status.textContent).toContain('結果 SOLVER_TIMEOUT')
})

it('renders nothing before the first job', () => {
  const {container} = render(<SchedulingProgress progress={null}/>)
  expect(container.innerHTML).toBe('')
})

it('formats server milliseconds', () => {
  expect([formatElapsed(0), formatElapsed(950), formatElapsed(59_949), formatElapsed(61_000), formatElapsed(3_600_000)])
    .toEqual(['0.0 秒', '0.9 秒', '59.9 秒', '1 分 1 秒', '60 分 0 秒'])
})

it('validates progress strictly and treats an absent field as no job', () => {
  expect(readProgress(undefined, invalid)).toBeNull()
  expect(readProgress(null, invalid)).toBeNull()
  expect(readProgress(done, invalid)).toEqual(done)
  for (const bad of [{...done, kind:'OTHER'}, {...done, phase:'QUEUED'}, {...done, elapsedMs:-1}, {...done, elapsedMs:'12'},
    {...done, finishedAt:null}, {...running, finishedAt:'2026-12-02T12:00:05Z'}, {...done, startedAt:'yesterday'}, [done]])
    expect(() => readProgress(bad, invalid)).toThrow('invalid')
})

it('carries the progress through the integrated view and accepts servers older than U2', async () => {
  const base = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', epochAt:'2026-12-02T08:00:00+08:00', status:'INITIAL_RUNNING',
    errorCode:null, planVersion:null, candidateVersion:null, completedCount:0, totalCount:1,
    patients:[{patientId:'P001', patientName:'合成受檢者', completedCount:0, totalCount:1, exams:[{taskId:'T1', examId:'E1', examName:'抽血'}]}],
    stations:[], assignments:[], candidate:[], completed:[], solverStatus:null, javaValidation:null}
  const fetchView = (body: unknown) => createIntegratedDemoApi(async () => body, async () => body, invalid).view(new AbortController().signal)
  expect((await fetchView({...base, progress:running})).progress).toEqual(running)
  expect((await fetchView(base)).progress).toBeNull()
  await expect(fetchView({...base, progress:{...running, phase:'QUEUED'}})).rejects.toThrow('invalid')
})
