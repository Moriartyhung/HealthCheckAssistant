import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {sessionFixture} from '../../test/sessionFixture'
import {createHttpVisitRepository} from './httpVisitRepository'
import {V2_ENDPOINTS} from './plannedEndpoints'
import {V2ApiError} from './v2Errors'

type Readers = Parameters<typeof createHttpVisitRepository>
const fetchSpy = vi.fn()
beforeEach(() => {fetchSpy.mockReset(); vi.stubGlobal('fetch', fetchSpy)})
afterEach(() => vi.unstubAllGlobals())

function readers(overrides: {list?: () => Promise<unknown>; collection?: (v: string, kind: string) => Promise<unknown>} = {}) {
  const listImpl: () => Promise<unknown> = overrides.list ?? (async () => ({items: [sessionFixture], total: 1, page: 0, size: 20}))
  const collectionImpl: (v: string, kind: string) => Promise<unknown> = overrides.collection ?? (async (_v: string, kind: string) => ({versionCode: 'FIXTURE-RULESET', rulesetStatus: 'DRAFT', previewOnly: true, total: 1, items: kind === 'exam-definitions'
    ? [{rulesetId: '99', examDefId: '7', examCode: 'REGISTRATION', examName: '櫃檯', kind: 'SERVICE', flowRole: 'FIRST', fastingMode: 'NONE', minFastSec: null}]
    : kind === 'checkpoints' ? [{checkpointId: '11', checkpointCode: '101', checkpointName: '一樓櫃檯', location: {locationName: '本館'}}]
    : [{offeringId: '21', examDefId: '7', checkpointId: '11', examCode: 'REGISTRATION', checkpointCode: '101'}]}))
  const sessions = {
    list: vi.fn(listImpl),
    detail: vi.fn(async () => sessionFixture),
    readiness: vi.fn(), preparationReport: vi.fn(),
  }
  const rules = {
    list: vi.fn(), detail: vi.fn(),
    collection: vi.fn(collectionImpl),
  }
  return [sessions, rules] as unknown as Readers
}

it('reads sessions and ruleset definitions through the existing implemented GET readers', async () => {
  const repo = createHttpVisitRepository(...readers())
  expect((await repo.listSessions()).map(item => item.sessionCode)).toEqual(['FIXTURE-DRAFT'])
  expect(await repo.listExamDefinitions(sessionFixture.sessionId)).toEqual([{rulesetId: '99', examDefId: '7', examCode: 'REGISTRATION', examName: '櫃檯', kind: 'SERVICE', flowRole: 'FIRST', fastingMode: 'NONE', minFastSec: null}])
  expect(await repo.listCheckpoints(sessionFixture.sessionId)).toEqual([{checkpointId: '11', checkpointCode: '101', checkpointName: '一樓櫃檯', locationName: '本館'}])
  expect((await repo.listOfferings(sessionFixture.sessionId))[0].offeringId).toBe('21')
})

it('rejects every not-yet-implemented Visit／Task／Execution call without sending a request or faking success', async () => {
  const repo = createHttpVisitRepository(...readers())
  const calls: [string, () => Promise<unknown>][] = [
    ['patients', () => repo.listPatients()], ['listVisits', () => repo.listVisits('1')], ['getVisit', () => repo.getVisit('1')],
    ['listExecutions', () => repo.listExecutions('1')], ['createVisit', () => repo.createVisit('1', {patientId: 'X', occurrenceNo: '1', releaseAt: null, dueAt: null, mobilityProfile: null, demandSourceRef: null, examRequirements: []})],
    ['checkIn', () => repo.checkIn('1')], ['queueTask', () => repo.queueTask('1', '2')], ['startExecution', () => repo.startExecution('1')],
    ['completeExecution', () => repo.completeExecution('1')], ['abortExecution', () => repo.abortExecution('1', 'x')], ['finishVisit', () => repo.finishVisit('1')],
  ]
  for (const [key, call] of calls) {
    const error = await call().then(() => null, (e: unknown) => e)
    expect(error).toBeInstanceOf(V2ApiError)
    expect((error as V2ApiError).kind).toBe('NOT_AVAILABLE')
    expect(V2_ENDPOINTS[key as keyof typeof V2_ENDPOINTS].implemented).toBe(false)
  }
  expect(fetchSpy).not.toHaveBeenCalled()
})

it.each([[403, 'FORBIDDEN'], [404, 'NOT_FOUND'], [500, 'SERVER'], [0, 'NETWORK']])('normalizes reader status %s to %s', async (status, kind) => {
  const repo = createHttpVisitRepository(...readers({list: async () => {throw Object.assign(new Error('x'), {status})}}))
  const error = await repo.listSessions().then(() => null, (e: unknown) => e)
  expect((error as V2ApiError).kind).toBe(kind)
})

it('marks only the backend endpoints that really exist as implemented', () => {
  const implemented = Object.entries(V2_ENDPOINTS).filter(([, value]) => value.implemented).map(([key]) => key)
  expect(implemented).toEqual(['rulesets', 'sessions', 'sessionDetail', 'readiness', 'preparationReport'])
})
