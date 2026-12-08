import {readVisitDetail} from '../../api/v2/visitReadAdapter'
import {expect, it} from 'vitest'
import {VisitRuleError} from '../../api/v2/visitRepository'
import {canExecute, canRegisterVisit} from '../../api/v2/sessionGates'
import {computeProgress} from '../../api/v2/visitProgress'
import {demoSessions} from './demoData'
import {createDemoVisitRepository, toTaipeiIso} from './demoVisitRepository'

const fixedNow = () => new Date('2026-11-02T01:30:00Z')
const repo = () => createDemoVisitRepository({now: fixedNow})
const input = (patientId: string, examCodes: string[]) => ({
  patientId, occurrenceNo: '1', releaseAt: null, dueAt: null, mobilityProfile: null, demandSourceRef: null,
  examRequirements: examCodes.map(examCode => ({examCode, occurrenceNo: '1', variantCode: 'UNKNOWN' as const, required: true, earliestStartAt: null, latestEndAt: null})),
})
async function rejected(promise: Promise<unknown>) {
  try { await promise } catch (error) { expect(error).toBeInstanceOf(VisitRuleError); return (error as VisitRuleError).code }
  throw new Error('expected a VisitRuleError')
}

it('formats times as Asia/Taipei ISO-offset strings', () => {
  expect(toTaipeiIso(fixedNow())).toBe('2026-11-02T09:30:00+08:00')
})

it('never allows a DRAFT session to register or execute, even with contradictory readiness flags', async () => {
  const draft = structuredClone(demoSessions[0])
  draft.readiness.canRegisterVisit = true
  draft.readiness.canExecute = true
  expect(canRegisterVisit(draft)).toBe(false)
  expect(canExecute(draft)).toBe(false)
  expect(await rejected(repo().createVisit('DEMO-S1', input('DEMO-P01', ['DEMO-EX03'])))).toBe('SESSION_NOT_REGISTRABLE')
})

it('registers a PLANNED visit with provisional FIRST/LAST services and rejects duplicates', async () => {
  const r = repo()
  const visit = await r.createVisit('DEMO-S2', input('DEMO-P01', ['DEMO-EX03']))
  expect(visit.status).toBe('PLANNED')
  expect(visit.tasks.map(task => task.examCode)).toEqual(['DEMO-EX01', 'DEMO-EX03', 'DEMO-EX07'])
  expect(visit.tasks.every(task => task.status === 'PENDING' && task.completedAt === null)).toBe(true)
  expect(await rejected(r.createVisit('DEMO-S2', input('DEMO-P01', ['DEMO-EX02'])))).toBe('DUPLICATE_VISIT')
  expect(await rejected(r.createVisit('DEMO-S2', input('DEMO-P03', [])))).toBe('NO_EXAM_SELECTED')
  expect(await rejected(r.createVisit('DEMO-S2', input('DEMO-P03', ['DEMO-EX02', 'DEMO-EX02'])))).toBe('DUPLICATE_REQUIREMENT')
})

it('runs check-in, queue, start, complete with provisional ordering rules', async () => {
  const r = repo()
  const visit = await r.createVisit('DEMO-S2', input('DEMO-P01', ['DEMO-EX03']))
  const [first, blood, last] = visit.tasks
  expect(await rejected(r.queueTask(first.taskId, 'DEMO-O1'))).toBe('VISIT_NOT_CHECKED_IN')
  const arrived = await r.checkIn(visit.visitId)
  expect(arrived).toMatchObject({status: 'CHECKED_IN', arrivalSeq: '2', checkedInAt: '2026-11-02T09:30:00+08:00'})
  expect(await rejected(r.queueTask(blood.taskId, 'DEMO-O3'))).toBe('FLOW_ORDER')
  expect(await rejected(r.queueTask(first.taskId, 'DEMO-O3'))).toBe('OFFERING_MISMATCH')
  const queued = await r.queueTask(first.taskId, 'DEMO-O1')
  expect(queued).toMatchObject({status: 'QUEUED', attemptNo: '1', startedAt: null})
  expect(await rejected(r.queueTask(blood.taskId, 'DEMO-O3'))).toBe('VISIT_BUSY')
  await r.startExecution(queued.executionId)
  const done = await r.completeExecution(queued.executionId)
  expect(done.status).toBe('COMPLETED')
  expect((await readVisitDetail(r, visit.visitId)).tasks[0]).toMatchObject({status: 'COMPLETED', completedAt: done.endedAt})
  expect(await rejected(r.queueTask(last.taskId, 'DEMO-O7'))).toBe('FLOW_ORDER')
  expect(await rejected(r.finishVisit(visit.visitId))).toBe('REQUIRED_TASKS_PENDING')
})

it('returns an aborted task to PENDING (provisional) and numbers the retry as a new attempt', async () => {
  const r = repo()
  const queued = await r.queueTask('DEMO-T3', 'DEMO-O3')
  expect(await rejected(r.abortExecution(queued.executionId, '  '))).toBe('ABORT_REASON_REQUIRED')
  const aborted = await r.abortExecution(queued.executionId, '受檢者暫離')
  expect(aborted.status).toBe('ABORTED')
  expect((await readVisitDetail(r, 'DEMO-V1')).tasks.find(task => task.taskId === 'DEMO-T3')?.status).toBe('PENDING')
  const retry = await r.queueTask('DEMO-T3', 'DEMO-O3')
  expect(retry.attemptNo).toBe('2')
  expect(await rejected(r.completeExecution(retry.executionId))).toBe('EXECUTION_NOT_IN_PROGRESS')
})

it('finishes a visit only after every required task is completed, never automatically', async () => {
  const r = repo()
  for (const [taskId, offeringId] of [['DEMO-T3', 'DEMO-O3'], ['DEMO-T4', 'DEMO-O4'], ['DEMO-T5', 'DEMO-O7']]) {
    const queued = await r.queueTask(taskId, offeringId)
    await r.startExecution(queued.executionId)
    await r.completeExecution(queued.executionId)
  }
  const before = await readVisitDetail(r, 'DEMO-V1')
  expect(before.status).toBe('CHECKED_IN')
  expect(computeProgress(before.tasks)).toEqual({requiredCompleted: 5, requiredTotal: 5, percent: 100})
  expect((await r.finishVisit('DEMO-V1')).status).toBe('FINISHED')
})

it('keeps each repository instance isolated and returns copies', async () => {
  const a = repo(), b = repo()
  const visit = await readVisitDetail(a, 'DEMO-V1')
  visit.tasks[0].status = 'CANCELLED'
  expect((await readVisitDetail(a, 'DEMO-V1')).tasks[0].status).toBe('COMPLETED')
  await a.createVisit('DEMO-S2', input('DEMO-P01', ['DEMO-EX02']))
  expect((await b.listVisits('DEMO-S2')).items).toHaveLength(1)
  expect(computeProgress((await readVisitDetail(b, 'DEMO-V1')).tasks)).toEqual({requiredCompleted: 2, requiredTotal: 5, percent: 40})
})

it('lists executions per task (D01 shape) and never stores patient names on visits', async () => {
  const r = repo()
  const executions = await r.listExecutions('DEMO-T1')
  expect(executions.map(item => item.attemptNo)).toEqual(['1'])
  expect(await r.listExecutions('DEMO-T3')).toEqual([])
  expect(Object.keys(await readVisitDetail(r, 'DEMO-V1'))).not.toContain('patientName')
  expect(await rejected(r.createVisit('DEMO-S2', {...input('DEMO-P03', ['DEMO-EX02']), occurrenceNo: '0'}))).toBe('INVALID_OCCURRENCE')
})

it('starts and completes by taskId like P2／P3, refusing the wrong state or another session', async () => {
  const r = repo()
  const command = {sessionId: 'DEMO-S2', taskId: 'DEMO-T3', guard: null}
  expect(await rejected(r.startTask(command))).toBe('EXECUTION_NOT_QUEUED')
  await r.queueTask('DEMO-T3', 'DEMO-O3')
  expect(await rejected(r.completeTask(command))).toBe('EXECUTION_NOT_IN_PROGRESS')
  expect(await rejected(r.startTask({...command, sessionId: 'DEMO-S1'}))).toBe('TASK_NOT_IN_SESSION')
  const started = await r.startTask(command)
  expect([started.taskId, started.outcome]).toEqual(['DEMO-T3', 'APPLIED'])
  expect((await readVisitDetail(r, 'DEMO-V1')).tasks.find(task => task.taskId === 'DEMO-T3')?.status).toBe('IN_PROGRESS')
  const done = await r.completeTask(command)
  expect(done.revision).toBeGreaterThan(started.revision)
  expect((await readVisitDetail(r, 'DEMO-V1')).tasks.find(task => task.taskId === 'DEMO-T3')?.status).toBe('COMPLETED')
})
