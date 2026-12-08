// @vitest-environment jsdom
import {afterEach, expect, it} from 'vitest'
import {cleanup, render, screen} from '@testing-library/react'
import {createIntegratedDemoApi, readProgress, type IntegratedProgress} from '../../api/v2SchedulerIntegratedDemoApi'
import {formatElapsed, SchedulingProgress} from './SchedulingProgress'

afterEach(cleanup)

const invalid = () => new Error('invalid')
const running: IntegratedProgress = {kind:'REPLAN', phase:'SOLVING', startedAt:'2026-12-02T12:00:00Z', finishedAt:null,
  elapsedMs:4_250, serverTime:'2026-12-02T12:00:04.250Z', solverStatus:null, javaValidation:null, outcome:null}
const done: IntegratedProgress = {...running, kind:'INITIAL', phase:'DONE', finishedAt:'2026-12-02T12:00:12Z', elapsedMs:12_000,
  serverTime:'2026-12-02T12:00:20Z', solverStatus:'OPTIMAL', javaValidation:'PASSED', outcome:'CANDIDATE_READY'}
const comparing: IntegratedProgress = {...running, kind:'INITIAL_COMPARISON', phase:'SOLVING', currentStrategy:'MIN_MAKESPAN',
  completedStrategies:2, totalStrategies:5, elapsedMs:18_000}

it('shows the real stage and server elapsed time of a running replan with an indeterminate bar', () => {
  render(<SchedulingProgress progress={running}/>)
  const region = screen.getByRole('region', {name:'正在進行動態排程調整'})
  expect(region.textContent).toContain('目前階段：正在計算排程')
  expect(region.textContent).toContain('已經過時間：4 秒')
  const bar = screen.getByRole('progressbar')
  expect(bar.className).toContain('is-indeterminate')
  expect(bar.getAttribute('aria-valuenow')).toBeNull()
  expect(region.textContent).not.toMatch(/%|P5|Java|revision/)
})

it('shows completed strategies out of the total for a comparison job', () => {
  render(<SchedulingProgress progress={comparing}/>)
  expect(screen.getByText('目前階段：正在計算排程：最小化整批完成時間')).toBeTruthy()
  expect(screen.getByText('已完成策略：2 / 5')).toBeTruthy()
  expect(screen.getByRole('progressbar').getAttribute('aria-valuenow')).toBe('2')
})

it('summarizes a finished job in one line', () => {
  render(<SchedulingProgress progress={done}/>)
  expect(screen.getByRole('status').textContent).toBe('健檢排程已完成 · 用時 12.0 秒')
})

it('says the current plan stays when a job fails', () => {
  render(<SchedulingProgress progress={{...running, kind:'CANDIDATE', phase:'FAILED', finishedAt:'2026-12-02T12:01:00Z',
    elapsedMs:60_000, outcome:'SOLVER_TIMEOUT'}}/>)
  expect(screen.getByRole('status').textContent).toBe('重新規劃排程未完成，現行排程維持不變 · 用時 1 分 0 秒')
})

it('renders nothing before the first job', () => {
  const {container} = render(<SchedulingProgress progress={null}/>)
  expect(container.innerHTML).toBe('')
})

it('formats server milliseconds', () => {
  expect([formatElapsed(0), formatElapsed(950), formatElapsed(59_949), formatElapsed(61_000), formatElapsed(3_600_000)])
    .toEqual(['0.0 秒', '0.9 秒', '59.9 秒', '1 分 1 秒', '60 分 0 秒'])
})

it('validates progress strictly, including the V2.2 comparison kind and preparing phase', () => {
  expect(readProgress(undefined, invalid)).toBeNull()
  expect(readProgress(null, invalid)).toBeNull()
  expect(readProgress(done, invalid)).toEqual(done)
  expect(readProgress(comparing, invalid)).toEqual(comparing)
  expect(readProgress({...comparing, phase:'PREPARING'}, invalid)?.phase).toBe('PREPARING')
  for (const bad of [{...done, kind:'OTHER'}, {...done, phase:'QUEUED'}, {...done, elapsedMs:-1}, {...done, elapsedMs:'12'},
    {...done, finishedAt:null}, {...running, finishedAt:'2026-12-02T12:00:05Z'}, {...done, startedAt:'yesterday'}, [done],
    {...comparing, completedStrategies:-1}, {...comparing, currentStrategy:7}])
    expect(() => readProgress(bad, invalid)).toThrow('invalid')
})

it('carries the progress through the integrated view and accepts servers older than U2', async () => {
  const base = {dataClass:'SYNTHETIC', publicationStatus:'NOT_PUBLISHED', epochAt:'2026-12-02T08:00:00+08:00', status:'INITIAL_RUNNING',
    errorCode:null, planVersion:null, candidateVersion:null, completedCount:0, totalCount:1,
    patients:[{patientId:'P001', patientName:'合成受檢者', completedCount:0, totalCount:1, exams:[{taskId:'T1', examId:'E1', examName:'抽血'}]}],
    stations:[], assignments:[], candidate:[], completed:[], solverStatus:null, javaValidation:null}
  const fetchView = (body: unknown) => createIntegratedDemoApi(async () => body, async () => body, invalid).view(new AbortController().signal)
  expect((await fetchView({...base, progress:running})).progress).toEqual(running)
  expect((await fetchView({...base, progress:comparing})).progress).toEqual(comparing)
  expect((await fetchView(base)).progress).toBeNull()
  await expect(fetchView({...base, progress:{...running, phase:'QUEUED'}})).rejects.toThrow('invalid')
})
