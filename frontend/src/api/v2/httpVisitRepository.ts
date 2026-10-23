/**
 * VisitRepository 的正式實作。
 * - 場次（S01）與規則定義（A03／A05／A06）已有後端 API：透過既有、由頁面持有帳密的 reader 真的呼叫。
 * - Visit／Task／Execution／名冊尚無後端 API：呼叫前直接拋出 NOT_AVAILABLE，不送任何請求，也不會改用 Demo 資料。
 */
import type {createV2Reader} from '../v2ReadonlyApi'
import type {createV2SessionReader} from '../v2SessionApi'
import type {Checkpoint, ExamDefinition, Offering, V2Session} from '../../types/v2Visit'
import {V2_ENDPOINTS} from './plannedEndpoints'
import {fromHttpStatus, notAvailable, V2ApiError} from './v2Errors'
import type {VisitRepository} from './visitRepository'

type SessionReader = ReturnType<typeof createV2SessionReader>
type RulesReader = ReturnType<typeof createV2Reader>

const str = (value: unknown) => typeof value === 'string' ? value : null
const unavailable = (key: keyof typeof V2_ENDPOINTS) => {
  const endpoint = V2_ENDPOINTS[key]
  return Promise.reject(notAvailable(`${endpoint.id} ${endpoint.method} ${endpoint.path}`, endpoint.note))
}
/** 既有 reader 丟出的是 V2ReadError（只有 status）；統一轉成 V2ApiError。 */
function normalize(error: unknown): V2ApiError {
  if (error instanceof V2ApiError) return error
  if (error instanceof Error && error.name === 'AbortError') return fromHttpStatus(0)
  const status = error && typeof error === 'object' && 'status' in error && typeof (error as {status: unknown}).status === 'number'
    ? (error as {status: number}).status : 500
  return fromHttpStatus(status)
}

export function createHttpVisitRepository(sessions: SessionReader, rules: RulesReader): VisitRepository {
  let cache: V2Session[] = []
  async function versionOf(sessionId: string) {
    const found = cache.find(item => item.sessionId === sessionId)
    if (found) return found.versionCode
    try { return (await sessions.detail(sessionId, new AbortController().signal)).versionCode } catch (error) { throw normalize(error) }
  }
  async function collection(sessionId: string, name: 'exam-definitions' | 'checkpoints' | 'offerings') {
    const versionCode = await versionOf(sessionId)
    try { return (await rules.collection(versionCode, name, new AbortController().signal)).items } catch (error) { throw normalize(error) }
  }
  return {
    async listSessions() {
      try {
        const page = await sessions.list('', 0, new AbortController().signal)
        cache = page.items
        return page.items
      } catch (error) { throw normalize(error) }
    },
    async listExamDefinitions(sessionId) {
      return (await collection(sessionId, 'exam-definitions')).map(row => ({
        rulesetId: str(row.rulesetId) ?? '', examDefId: str(row.examDefId) ?? '', examCode: str(row.examCode) ?? '',
        examName: str(row.examName) ?? '', kind: str(row.kind) ?? 'EXAM', flowRole: str(row.flowRole) ?? 'NORMAL',
        fastingMode: str(row.fastingMode) ?? 'UNKNOWN', minFastSec: typeof row.minFastSec === 'number' ? row.minFastSec : null,
      }) as ExamDefinition)
    },
    async listCheckpoints(sessionId) {
      return (await collection(sessionId, 'checkpoints')).map(row => {
        const location = row.location && typeof row.location === 'object' ? row.location as Record<string, unknown> : null
        return {
          checkpointId: str(row.checkpointId) ?? '', checkpointCode: str(row.checkpointCode) ?? '',
          checkpointName: str(row.checkpointName) ?? '', locationName: location ? str(location.locationName) : null,
        } satisfies Checkpoint
      })
    },
    async listOfferings(sessionId) {
      return (await collection(sessionId, 'offerings')).map(row => ({
        offeringId: str(row.offeringId) ?? '', examDefId: str(row.examDefId) ?? '', checkpointId: str(row.checkpointId) ?? '',
        examCode: str(row.examCode) ?? '', checkpointCode: str(row.checkpointCode) ?? '',
      }) satisfies Offering)
    },
    listPatients: () => unavailable('patients'),
    listVisits: () => unavailable('listVisits'),
    getVisit: () => unavailable('getVisit'),
    listExecutions: () => unavailable('listExecutions'),
    createVisit: () => unavailable('createVisit'),
    checkIn: () => unavailable('checkIn'),
    queueTask: () => unavailable('queueTask'),
    startExecution: () => unavailable('startExecution'),
    completeExecution: () => unavailable('completeExecution'),
    abortExecution: () => unavailable('abortExecution'),
    finishVisit: () => unavailable('finishVisit'),
  }
}
