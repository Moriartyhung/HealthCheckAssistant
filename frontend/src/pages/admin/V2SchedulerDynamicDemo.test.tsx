// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {readFileSync} from 'node:fs'
import {createSchedulerDemoApi, strategyLabels} from '../../api/v2SchedulerDemoApi'
import {V2SchedulerDynamicDemo} from './V2SchedulerDynamicDemo'

const scenarioId = 'routine'
const stepId = 'after-first'
const prefix = '/api/v2/scheduler-demo'
const jobId = '6b8222f0-85cf-48b4-9ca1-adb7112bf1f7'
const strategy = 'MIN_MAKESPAN'
const version = {baselineRunId:'SYN-BASE', baselineRevision:'1', snapshotHash:'a'.repeat(64)}
const context = {replanAtSec:40, horizonSec:180, epochAt:'2026-11-21T08:00:00+08:00', timezoneRegion:'Asia/Taipei'}
const revisions = {evidenceValidUntilSec:180, observationRevision:'1', policyRevision:'1'}
const publicationStatus = 'NOT_PUBLISHED'
const baseVersions = {...version, candidateRunId:null, candidateRevision:null}
const versions = {...version, candidateRunId:'candidate-1', candidateRevision:'rev-1'}
const step = {id:stepId, label:'完成一筆同類檢查', visitAliases:['SYN-V1', 'SYN-V2'], hasT11Evidence:true, ...version, ...context, ...revisions}
const catalog = [
  {id:scenarioId, label:'合成動態排程', steps:[step, {...step, id:'capacity-drop', label:'站點容量下降'}]},
  {id:'edge-cases', label:'合成拒絕案例', steps:[{...step, id:'missing-location', label:'缺少可信位置', visitAliases:['SYN-V3']}]},
]
const stop = {visitId:'V1', taskId:'T2', examDefId:'E1', occurrenceNo:2, offeringId:'O2',
  checkpointId:'S2', locationId:'L2', startSec:75, endSec:95, orderNo:2, lockKind:'NONE'}
const moved = {...stop, checkpointId:'S1', locationId:'L1', startSec:50, endSec:70, orderNo:1}
const locked = {...stop, visitId:'V2', taskId:'T3', lockKind:'MANUAL', occurrenceNo:1}
const actual = {...stop, taskId:'T4', lockKind:'ACTUAL', occurrenceNo:3, startSec:25, endSec:40}
const complete = {...stop, taskId:'T1', occurrenceNo:1, startSec:0, endSec:20, orderNo:1}
const metric = {visitCount:2, totalWaitingSec:18, averageWaitingSec:'9.00', maxWaitingSec:11, completionAtSec:95,
  makespanSec:55, totalTardinessSec:0, tardyVisits:0, objectiveScore:55}
function plan(id: string, revision: string, item: typeof stop) {
  return {runId:id, revision, feasible:true, issues:[], metrics:metric,
    byVisit:[{id:'V1', label:'V1', assignments:[item, actual]}, {id:'V2', label:'V2', assignments:[locked]}],
    byStation:[{id:item.checkpointId, label:item.checkpointId, assignments:[item]}, {id:'other', label:'其他站', assignments:[actual, locked]}],
  }
}
const baselineNext = {source:'BASELINE_PLAN', planKind:'BASELINE', status:'WAIT_TO_DEPART',
  visitId:'V1', stop, earliestDepartureSec:40, plannedDepartureSec:70, reason:'BASELINE_ORDER', versions:baseVersions, publicationStatus}
const candidateNext = {...baselineNext, source:'REPLAN_CANDIDATE', planKind:'CANDIDATE', status:'GO_NOW',
  stop:moved, plannedDepartureSec:40, reason:'CURRENT_SNAPSHOT_REPLAN', versions}
const success = {outcome:'CANDIDATE_READY', errorCode:null, solverStatus:'OPTIMAL', javaValidation:'PASSED',
  terminationReason:null, capacityConflict:null, publicationStatus, baselineNext, candidateNext,
  comparison:{versions, strategy, replanAtSec:40, epochAt:context.epochAt, changedCount:2, metricsComparable:true,
    baseline:plan(version.baselineRunId, '1', stop),
    candidate:{...plan(versions.candidateRunId, versions.candidateRevision, moved), metrics:{...metric, objectiveScore:30}},
    changes:[
      {...stop, before:stop, after:moved, fields:['STATION','TIME','ORDER'], reason:'CURRENT_SNAPSHOT_REPLAN', status:'MOVED'},
      {...complete, before:complete, after:null, fields:['REMOVED'], reason:'COMPLETED', status:'COMPLETED_SINCE_BASELINE'},
      {...locked, before:locked, after:locked, fields:[], reason:'MANUAL_LOCK', status:'UNCHANGED'},
      {...actual, before:actual, after:actual, fields:[], reason:'FIXED_EXECUTION_OBSERVATION', status:'UNCHANGED'},
    ]},
  t11:{versions, publicationStatus, outcome:'POLICY_UNRESOLVED', findings:[
    {visitId:'V1', taskId:'T2', occurrenceNo:2, applicability:'APPLICABLE', evidence:'FOOD_INTAKE_OBSERVED',
      foodIntakeAtSec:35, strength:'SOFT', dynamicScoring:'POLICY_UNRESOLVED'},
  ]},
}
const job = {id:jobId, status:'RUNNING', scenarioId, stepId, visitAlias:'SYN-V1', strategy,
  version, ...context, ...revisions, publicationStatus, result:null}
const postPath = `/scenarios/${scenarioId}/replans/${stepId}/${strategy}`
const pollPath = `/dynamic/jobs/${jobId}`
const basePath = `/scenarios/${scenarioId}/steps/${stepId}/baseline-next/SYN-V1`

beforeEach(() => vi.stubEnv('DEV', true))
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs()})

function mockApi(overrides: Record<string, unknown | (() => Promise<Response>)> = {}) {
  const values = {
    '/dynamic/scenarios':catalog, '/csrf':{token:'fixture-csrf'}, [postPath]:job,
    [basePath]:{...context, scenarioId, stepId, visitAlias:'SYN-V1', next:baselineNext},
    [pollPath]:{...job, status:'COMPLETED', result:success},
    ...overrides,
  } as Record<string, unknown>
  const spy = vi.fn(async (url: string, init: RequestInit) => {
    const path = url.slice(prefix.length)
    if (!url.startsWith(prefix) || !(path in values)) throw Error(`Unexpected endpoint ${url}`)
    const item = values[path]
    return typeof item === 'function' ? item(init) : item instanceof Response ? item : Response.json(item)
  })
  vi.stubGlobal('fetch', spy)
  return spy
}

async function open() {
  const user = userEvent.setup()
  render(<V2SchedulerDynamicDemo api={createSchedulerDemoApi('synthetic', 'fixture').dynamic}
    strategies={Object.keys(strategyLabels) as (keyof typeof strategyLabels)[]} expire={vi.fn()}/>)
  await user.click(screen.getByRole('button', {name:'開啟動態重排'}))
  await screen.findByRole('option', {name:'合成動態排程'})
  await user.selectOptions(screen.getByLabelText('動態最佳化策略'), strategy)
  return user
}

const submit = () => screen.getByRole<HTMLButtonElement>('button', {name:'執行動態重排'})
function deferredPoll() {
  let finish!: (response: Response) => void
  const response = new Promise<Response>(resolve => {finish = resolve})
  return {response, finish}
}

it('derives steps and Visit aliases from the catalog and GETs the baseline without solving', async () => {
  const fetcher = mockApi()
  const user = await open()
  await user.selectOptions(screen.getByLabelText('Visit alias'), 'SYN-V2')
  expect(screen.getByLabelText<HTMLSelectElement>('Visit alias').value).toBe('SYN-V2')
  await user.selectOptions(screen.getByLabelText('Visit alias'), 'SYN-V1')
  await user.click(screen.getByRole('button', {name:'查看基準下一站'}))
  await screen.findByRole('heading', {name:'基準計畫下一站'})
  expect(screen.getByText(/尚未到可出發時間/)).toBeTruthy()
  expect(screen.getByText('S2 / L2')).toBeTruthy()
  expect(fetcher.mock.calls.map(([url]) => url)).toEqual([prefix + '/dynamic/scenarios', prefix + basePath])
  expect(new Headers(fetcher.mock.calls[1][1].headers).get('X-HC-Scheduler-Snapshot')).toBe(version.snapshotHash)
  await user.selectOptions(screen.getByLabelText('動態合成情境'), 'edge-cases')
  expect(screen.getByLabelText<HTMLSelectElement>('Visit alias').value).toBe('SYN-V3')
  expect(screen.getByLabelText<HTMLSelectElement>('現場事件步驟').value).toBe('missing-location')
  expect(screen.queryByRole('heading', {name:'基準計畫下一站'})).toBeNull()
})

it('submits a bodyless request, disables repeats, polls, and shows verified occurrence differences and next stations', async () => {
  const poll = deferredPoll()
  let count = 0
  const fetcher = mockApi({[pollPath]:async () => ++count === 1 ? Response.json(job) : poll.response})
  const user = await open()
  await user.click(submit())
  await screen.findByText(/工作執行中/)
  expect(submit().disabled).toBe(true)
  poll.finish(Response.json({...job, status:'COMPLETED', result:success}))
  await screen.findByRole('heading', {name:'動態候選下一站'})
  expect(submit().disabled).toBe(false)
  expect(screen.getByText('S1 / L1')).toBeTruthy()
  expect(screen.getByText(/可出發，請依預計時段/)).toBeTruthy()
  expect(screen.getByText(/Java 驗算通過.*NOT_PUBLISHED/)).toBeTruthy()
  const table = screen.getByRole('table', {name:'Task occurrence 路線差異'})
  expect(within(table).getByText('V1 · E1 · 第 1 次')).toBeTruthy()
  expect(within(table).getByText('V1 · E1 · 第 2 次')).toBeTruthy()
  expect(within(table).getByText('已完成')).toBeTruthy()
  expect(within(table).getAllByText('人工鎖定').length).toBeGreaterThan(0)
  expect(within(table).getAllByText('執行中固定').length).toBeGreaterThan(0)
  expect(within(table).getByText('站點、時段、順序')).toBeTruthy()
  expect(screen.getByText('候選 − 基準')).toBeTruthy()
  expect(screen.getByText(/FOOD_INTAKE_OBSERVED/)).toBeTruthy()
  expect(screen.getByText(/Objective Score 尚未納入 T11/)).toBeTruthy()
  expect(screen.getByRole('region', {name:'路線差異表捲動區'}).tabIndex).toBe(0)
  const css = readFileSync('src/pages/admin/v2SchedulerDemo.css', 'utf8')
  expect(css).toMatch(/\.scheduler-dynamic-table\s*\{[^}]*overflow-x:\s*auto/)
  expect(screen.getByRole('region', {name:'受檢者・原始排程時間軸'})).toBeTruthy()
  await user.click(screen.getAllByRole('button', {name:'依站點'})[1])
  expect(screen.getByRole('region', {name:'站點・動態候選排程時間軸'})).toBeTruthy()
  const post = fetcher.mock.calls.find(([, request]) => request.method === 'POST')!
  expect(post[0]).toBe(prefix + postPath)
  expect(post[1].body).toBeUndefined()
  expect(new Headers(post[1].headers).get('X-HC-Scheduler-Visit')).toBe('SYN-V1')
  expect(fetcher.mock.calls.filter(([url]) => url.endsWith(pollPath))).toHaveLength(2)
})

it('keeps the baseline diagnosis and hides deltas for a non-comparable result', async () => {
  mockApi({[pollPath]:{...job, status:'COMPLETED', result:{...success,
    baselineNext:{...baselineNext, status:'BASELINE_INVALID', stop:null, earliestDepartureSec:null, plannedDepartureSec:null},
    comparison:{...success.comparison, metricsComparable:false, baseline:{...success.comparison.baseline, feasible:false,
      issues:[{code:'CAPACITY_EXCEEDED', checkpointId:'S1', taskId:null, relatedTaskId:null, startSec:60, endSec:70}]}},
  }}})
  const user = await open()
  await user.click(submit())
  await screen.findByText('CAPACITY_EXCEEDED')
  expect(screen.getByText(/基準數值僅供診斷/)).toBeTruthy()
  expect(screen.queryByText('候選 − 基準')).toBeNull()
  expect(screen.getByRole('heading', {name:'原始排程時間軸'})).toBeTruthy()
  expect(screen.getByText('30')).toBeTruthy()
})

it('shows a stale baseline refusal even when the server could not bind a version', async () => {
  const fetcher = mockApi({[basePath]:{...context, scenarioId, stepId, visitAlias:'SYN-V1',
    next:{...baselineNext, status:'STALE_SNAPSHOT', reason:'STALE_SNAPSHOT', planKind:null, versions:null,
      stop:null, earliestDepartureSec:null, plannedDepartureSec:null}}})
  const user = await open()
  await user.click(screen.getByRole('button', {name:'查看基準下一站'}))
  await screen.findByText('尚未通過版本驗證')
  expect(screen.getAllByText(/快照版本已過期/).length).toBeGreaterThan(0)
  expect(screen.queryByText('站點／位置')).toBeNull()
  expect(submit().disabled).toBe(true)
  expect(fetcher.mock.calls.every(([, request]) => request.method === 'GET')).toBe(true)
})

it.each(['DATA_INCOMPLETE', 'POLICY_UNRESOLVED', 'STALE_SNAPSHOT', 'INFEASIBLE', 'FIXED_ASSIGNMENT_CONFLICT', 'UNKNOWN', 'SOLVER_TIMEOUT', 'SOLVER_ERROR', 'CHECK_FAILED'])(
  'shows %s without an actionable recommendation', async outcome => {
    mockApi({[pollPath]:{...job, status:'COMPLETED', result:{...success, outcome, errorCode:outcome,
      solverStatus:null, baselineNext:null, candidateNext:null, comparison:null, t11:null}}})
    const user = await open()
    await user.click(submit())
    await screen.findByText(new RegExp(outcome))
    expect(screen.queryByRole('heading', {name:'動態候選下一站'})).toBeNull()
    expect(screen.queryByRole('table', {name:'Task occurrence 路線差異'})).toBeNull()
    expect(submit().disabled).toBe(outcome === 'STALE_SNAPSHOT')
  })

it.each([403, 409, 429])('shows HTTP %s at submission without retrying', async status => {
  const fetcher = mockApi({[postPath]:Response.json({}, {status})})
  const user = await open()
  await user.click(submit())
  const message = await screen.findByRole('alert')
  expect(message.textContent).toMatch(status === 403 ? /CSRF/ : status === 409 ? /STALE_SNAPSHOT/ : /429 SCHEDULER_BUSY/)
  expect(fetcher.mock.calls.filter(([, request]) => request.method === 'POST')).toHaveLength(1)
  expect(screen.queryByRole('heading', {name:'動態候選下一站'})).toBeNull()
})

it('requires a fresh catalog if a polled job has expired', async () => {
  mockApi({[pollPath]:Response.json({code:'JOB_NOT_FOUND'}, {status:404})})
  const user = await open()
  await user.click(submit())
  expect((await screen.findByRole('alert')).textContent).toMatch(/到期/)
  expect(submit().disabled).toBe(true)
  await user.click(screen.getByRole('button', {name:'重新載入動態情境'}))
  await screen.findByRole('option', {name:'合成動態排程'})
  expect(submit().disabled).toBe(false)
})

it.each([
  ['expired evidence', () => Response.json({...job, status:'COMPLETED',
    result:{...success, outcome:'STALE_SNAPSHOT', errorCode:'STALE_SNAPSHOT',
      baselineNext:null, candidateNext:null, comparison:null, t11:null},
  }), /觀測或政策版本已過期/],
  ['expired job TTL', () => Response.json({code:'JOB_NOT_FOUND'}, {status:404}), /工作可能已到期/],
] as const)('withdraws a displayed candidate after %s', async (_scenario, expired, message) => {
  let first = true
  mockApi({[pollPath]:async () => {
    if (!first) return expired()
    first = false
    return Response.json({...job, status:'COMPLETED', result:success})
  }})
  const user = await open()
  await user.click(submit())
  await screen.findByRole('heading', {name:'動態候選下一站'})
  await screen.findByText(message, {}, {timeout:7000})
  expect(screen.queryByRole('heading', {name:'動態候選下一站'})).toBeNull()
  expect(submit().disabled).toBe(true)
}, 9000)

it.each(['switch', 'unmount'])('ignores pending results on %s', async action => {
  const poll = deferredPoll()
  const fetcher = mockApi({[pollPath]:() => poll.response})
  const user = await open()
  await user.click(submit())
  let request: RequestInit | undefined
  await vi.waitFor(() => {
    request = fetcher.mock.calls.find(([url]) => url.endsWith(pollPath))?.[1]
    expect(request).toBeDefined()
  })
  if (action === 'switch') await user.selectOptions(screen.getByLabelText('動態合成情境'), 'edge-cases')
  else await user.click(screen.getByRole('button', {name:'收合動態重排'}))
  expect(request?.signal?.aborted).toBe(true)
  poll.finish(Response.json({...job, status:'COMPLETED', result:success}))
  await poll.response
  expect(screen.queryByRole('heading', {name:'動態候選下一站'})).toBeNull()
})

it.each([
  {result:{...success, publicationStatus:'PUBLISHED'}},
  {result:{...success, javaValidation:'FAILED'}},
  {result:{...success, candidateNext:{...candidateNext, plannedDepartureSec:65}}},
  {version:{...version, snapshotHash:'b'.repeat(64)}},
])('rejects mismatched versions, invalid next states or unverified candidates', async override => {
  mockApi({[pollPath]:{...job, status:'COMPLETED', result:success, ...override}})
  const user = await open()
  await user.click(submit())
  expect((await screen.findByRole('alert')).textContent).toMatch(/無效的資料/)
  expect(screen.queryByRole('heading', {name:'動態候選下一站'})).toBeNull()
})
