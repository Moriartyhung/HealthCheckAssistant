import goldenVisitsJson from '../../../../docs/v2/phase-02f/examples/phase02f2-visit-list.json'
import goldenTasksJson from '../../../../docs/v2/phase-02f/examples/phase02f2-task-list.json'
import goldenEmptyVisitsJson from '../../../../docs/v2/phase-02f/examples/phase02f2-empty-visit-list.json'
import goldenEmptyTasksJson from '../../../../docs/v2/phase-02f/examples/phase02f2-empty-task-list.json'
import {expect, it, vi} from 'vitest'
import {createDemoVisitRepository} from '../../demo/v2/demoVisitRepository'
import {demoSessions, demoVisits, demoTasks} from '../../demo/v2/demoData'
import {fromHttpStatus} from './v2Errors'
import {listVisitDetails, readVisitDetail, validateVisitPaging} from './visitReadAdapter'
import type {VisitRepository} from './visitRepository'
import type {TaskPage, VisitPage} from '../../types/v2Visit'

const session = demoSessions[1]
const visit = demoVisits[0]
const task = demoTasks[0]
const vp = (items = [visit], page = 0, total = items.length): VisitPage => ({sessionId: session.sessionId, rulesetId: session.rulesetId, versionCode: session.versionCode, items, total, page, size: 20})
const tp = (items = [task], page = 0, total = items.length): TaskPage => ({...vp([], page, total), visitId: visit.visitId, items})
function repo(overrides: Partial<VisitRepository> = {}): VisitRepository {
  return {...createDemoVisitRepository(), listVisits: async () => vp(), listTasks: async () => tp(), getVisit: async () => ({...visit}), ...overrides}
}

it('Demo returns separate envelopes, defaults, empty and later pages without embedded tasks', async () => {
  const r = createDemoVisitRepository()
  expect(await r.listVisits(session.sessionId)).toEqual({...vp(), items: [visit]})
  expect(await r.getVisit(visit.visitId)).not.toHaveProperty('tasks')
  expect(await r.listVisits(session.sessionId, 1, 1)).toMatchObject({items: [], total: 1, page: 1, size: 1})
  expect(await r.listVisits(demoSessions[0].sessionId)).toMatchObject({items: [], total: 0})
  expect(await r.listTasks(visit.visitId, 1, 2)).toMatchObject({visitId: visit.visitId, items: demoTasks.slice(2, 4), total: 5, page: 1, size: 2})
})
it('composes complete detail through separate task pages, preserving selected patient', async () => {
  const tasks = Array.from({length: 21}, (_, n) => ({...task, taskId: `T${n}`}))
  const listTasks = vi.fn(async (_id: string, page = 0) => tp(tasks.slice(page * 20, (page + 1) * 20), page, 21))
  const result = await readVisitDetail(repo({listTasks}), visit.visitId, session)
  expect(result.patientId).toBe('DEMO-P02')
  expect(result.tasks.map(t => t.taskId)).toEqual(Array.from({length: 21}, (_, n) => `T${n}`))
  expect(listTasks.mock.calls.map(c => c.slice(0, 2))).toEqual([[visit.visitId, 0], [visit.visitId, 1]])
})
it('collects all visit pages before composing progress and handles empty task lists', async () => {
  const visits = Array.from({length: 21}, (_, n) => ({...visit, visitId: `V${n}`}))
  const r = repo({listVisits: async (_id, page = 0) => vp(visits.slice(page * 20, (page + 1) * 20), page, 21), listTasks: async id => ({...tp([]), visitId: id})})
  const result = await listVisitDetails(r, session)
  expect(result).toHaveLength(21)
  expect(result[20]).toMatchObject({visitId: 'V20', tasks: []})
  expect(await listVisitDetails(repo({listVisits: async () => vp([])}), session)).toEqual([])
})
it.each([-1, 2147483648, 0.5, NaN, Infinity])('rejects invalid page %s', page => {
  expect(() => validateVisitPaging(page, 20)).toThrow()
})
it.each([0, 101, 1.5, NaN, Infinity])('rejects invalid size %s', size => {
  expect(() => validateVisitPaging(0, size)).toThrow()
})
it('accepts paging edges', () => {
  expect(() => validateVisitPaging(0, 1)).not.toThrow()
  expect(() => validateVisitPaging(2147483647, 100)).not.toThrow()
})
it.each(['sessionId', 'rulesetId', 'versionCode'] as const)('rejects visit envelope %s mismatch including empty pages', async key => {
  await expect(listVisitDetails(repo({listVisits: async () => ({...vp([]), [key]: 'wrong'})}), session)).rejects.toMatchObject({kind: 'CONFLICT'})
})
it.each(['visitId', 'sessionId', 'rulesetId', 'versionCode'] as const)('rejects task envelope %s mismatch including empty pages', async key => {
  await expect(readVisitDetail(repo({listTasks: async () => ({...tp([]), [key]: 'wrong'})}), visit.visitId, session)).rejects.toMatchObject({kind: 'CONFLICT'})
})
it.each(['sessionId', 'rulesetId'] as const)('rejects visit item %s mismatch', async key => {
  await expect(listVisitDetails(repo({listVisits: async () => vp([{...visit, [key]: 'wrong'}])}), session)).rejects.toMatchObject({kind: 'CONFLICT'})
})
it.each(['visitId', 'sessionId', 'rulesetId'] as const)('rejects task item %s mismatch', async key => {
  await expect(readVisitDetail(repo({listTasks: async () => tp([{...task, [key]: 'wrong'}])}), visit.visitId, session)).rejects.toMatchObject({kind: 'CONFLICT'})
})
it('rejects another selected visit before reading its tasks', async () => {
  const listTasks = vi.fn(async () => tp())
  await expect(readVisitDetail(repo({getVisit: async () => ({...visit, visitId: 'OTHER', patientId: 'OTHER-PATIENT'}), listTasks}), visit.visitId)).rejects.toMatchObject({kind: 'CONFLICT'})
  expect(listTasks).not.toHaveBeenCalled()
})
it('binds composed tasks to the validated selected Visit, never a second patient lookup', async () => {
  const getVisit = vi.fn(async () => ({...visit, patientId: 'OTHER-PATIENT'}))
  expect((await listVisitDetails(repo({getVisit}), session))[0].patientId).toBe('DEMO-P02')
  expect(getVisit).not.toHaveBeenCalled()
})
it.each([401, 403, 404, 409])('propagates %s without partial success', async status => {
  const error = fromHttpStatus(status)
  await expect(readVisitDetail(repo({listTasks: async () => {throw error}}), visit.visitId, session)).rejects.toBe(error)
})
it.each(['total', 'duplicate', 'empty', 'context'] as const)('rejects unstable pagination: %s', async fault => {
  const first = Array.from({length: 20}, (_, n) => ({...visit, visitId: `V${n}`}))
  const r = repo({listVisits: async (_id, page = 0) => page === 0 ? vp(first, 0, 21) : {...vp(fault === 'empty' ? [] : [{...visit, visitId: fault === 'duplicate' ? 'V0' : 'V20'}], 1, fault === 'total' ? 22 : 21), ...(fault === 'context' ? {versionCode: 'changed'} : {})}})
  await expect(listVisitDetails(r, session)).rejects.toMatchObject({kind: 'CONFLICT'})
})
it.each(['page', 'size', 'total'] as const)('rejects malformed response metadata %s', async key => {
  await expect(listVisitDetails(repo({listVisits: async () => ({...vp(), [key]: -1})}), session)).rejects.toMatchObject({kind: 'CONFLICT'})
})

it('resolves supplied-session detail from Visit pages without the unavailable detail endpoint', async () => {
  const getVisit = vi.fn(async (): Promise<never> => {throw fromHttpStatus(501)})
  expect(await readVisitDetail(repo({getVisit}), visit.visitId, session)).toMatchObject({patientId: 'DEMO-P02', tasks: [task]})
  expect(getVisit).not.toHaveBeenCalled()
})
it('returns 404 for an absent selected Visit, without loading tasks or another patient', async () => {
  const listTasks = vi.fn(async () => tp())
  await expect(readVisitDetail(repo({listTasks}), 'absent', session)).rejects.toMatchObject({kind: 'NOT_FOUND'})
  expect(listTasks).not.toHaveBeenCalled()
})

it.each([[-1, 20], [2147483648, 20], [0, 0], [0, 101]])('Demo enforces paging bounds %s/%s on both collections', async (page, size) => {
  const r = createDemoVisitRepository()
  await expect(r.listVisits(session.sessionId, page, size)).rejects.toMatchObject({kind: 'INVALID'})
  await expect(r.listTasks(visit.visitId, page, size)).rejects.toMatchObject({kind: 'INVALID'})
})
it('rejects a cross-patient Task page even when the task envelope matches the selected Visit', async () => {
  await expect(readVisitDetail(repo({listTasks: async () => tp([{...task, visitId: 'OTHER-VISIT'}])}), visit.visitId, session)).rejects.toMatchObject({kind: 'CONFLICT'})
})
it('finds selected Visit on a later page without loading other patients tasks', async () => {
  const items = Array.from({length: 20}, (_, n) => ({...visit, visitId: `V${n}`}))
  const listTasks = vi.fn(async () => tp())
  const r = repo({listVisits: async (_id, page = 0) => vp(page === 0 ? items : [visit], page, 21), listTasks})
  expect((await readVisitDetail(r, visit.visitId, session)).patientId).toBe('DEMO-P02')
  expect(listTasks).toHaveBeenCalledExactlyOnceWith(visit.visitId, 0, 20)
})

// Authoritative examples remain unchanged; only the test repository supplies their pages.
const goldenVisits = goldenVisitsJson as VisitPage
const goldenTasks = goldenTasksJson as TaskPage
const goldenEmptyVisits = goldenEmptyVisitsJson as VisitPage
const goldenEmptyTasks = goldenEmptyTasksJson as TaskPage
const goldenSession = {...session, sessionId: goldenVisits.sessionId, rulesetId: goldenVisits.rulesetId, versionCode: goldenVisits.versionCode}

it('adapts authoritative Visit/Task examples without rounding IDs or losing booleans and null times', async () => {
  const getVisit = vi.fn(async (): Promise<never> => {throw fromHttpStatus(501)})
  const r = repo({listVisits: async () => goldenVisits, listTasks: async () => goldenTasks, getVisit})
  const details = await listVisitDetails(r, goldenSession)
  expect(details).toHaveLength(1)
  expect(details[0]).toMatchObject({
    visitId: '9007199254740995', sessionId: '9007199254740993', rulesetId: '9007199254740994',
    patientId: 'SYNTHETIC-A', occurrenceNo: '9999999999', rowVersion: '9999999999999999998',
    arrivalSeq: null, checkedInAt: null, releaseAt: null, dueAt: null, mobilityProfile: null,
    tasks: [{taskId: '9999999999999999999', visitId: '9007199254740995',
      sessionId: '9007199254740993', rulesetId: '9007199254740994', examDefId: '9007199254740996',
      occurrenceNo: '9999999999', rowVersion: '9999999999999999998', required: true,
      earliestStartAt: null, latestEndAt: null, completedAt: null}],
  })
  expect(await readVisitDetail(r, '9007199254740995', goldenSession)).toEqual(details[0])
  expect(getVisit).not.toHaveBeenCalled()
})
it('adapts authoritative empty envelopes while enforcing selected parent and requested Visit binding', async () => {
  const listTasks = vi.fn(async () => goldenEmptyTasks)
  const empty = repo({listVisits: async () => goldenEmptyVisits, listTasks})
  expect(await listVisitDetails(empty, goldenSession)).toEqual([])
  await expect(readVisitDetail(empty, '9007199254740995', goldenSession)).rejects.toMatchObject({kind: 'NOT_FOUND'})
  expect(listTasks).not.toHaveBeenCalled()
  const noTasks = repo({listVisits: async () => goldenVisits, listTasks})
  expect(await readVisitDetail(noTasks, '9007199254740995', goldenSession)).toMatchObject({patientId: 'SYNTHETIC-A', tasks: []})
  await expect(listVisitDetails(empty, {...goldenSession, rulesetId: 'other'})).rejects.toMatchObject({kind: 'CONFLICT'})
  await expect(readVisitDetail(repo({listVisits: async () => goldenVisits, listTasks: async () => ({...goldenEmptyTasks, visitId: 'other'})}),
    '9007199254740995', goldenSession)).rejects.toMatchObject({kind: 'CONFLICT'})
})
