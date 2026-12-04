/**
 * VisitRepository 的正式實作。
 * - 場次（S01）與規則定義（A03／A05／A06）已有後端 API：透過既有、由頁面持有帳密的 reader 真的呼叫。
 * - Visit／Task（C02／C04）：V2.1 W1 起，提供 V2VisitReader 時真的呼叫後端唯讀 API；沒有 reader 時不送請求。
 * - 開始／完成（P2／P3）：若提供 PlanStoreClient 會轉交給它；這個頁面目前不提供（正式 Oracle 場次沒有 P1 guard 來源），
 *   三角色工作人員頁另以 P1–P3 操作。執行紀錄維持 Demo 草案格式，正式 P4 格式由 planStoreApi.taskExecutions 提供。
 * - 報到、排入、中止、登記、結束受檢、名冊屬 V2.1 待完成：呼叫前直接拋出 NOT_AVAILABLE，不送任何請求，也不會改用 Demo 資料。
 */
import type {createV2Reader} from '../v2ReadonlyApi'
import type {createV2SessionReader} from '../v2SessionApi'
import type {Checkpoint, ExamDefinition, Offering, V2Session} from '../../types/v2Visit'
import {V2_ENDPOINTS} from './plannedEndpoints'
import type {PlanStoreClient} from './planStoreApi'
import type {V2VisitReader} from './visitReadApi'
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

export function createHttpVisitRepository(sessions: SessionReader, rules: RulesReader, planStore?: PlanStoreClient,
  visits?: V2VisitReader): VisitRepository {
  // 已讀過的場次（任何頁面或單筆查詢）；只用來取 versionCode，不作為選取依據。
  const cache = new Map<string, V2Session>()
  async function getSession(sessionId: string) {
    const found = cache.get(sessionId)
    if (found) return found
    try {
      const value = await sessions.detail(sessionId, new AbortController().signal)
      cache.set(value.sessionId, value)
      return value
    } catch (error) { throw normalize(error) }
  }
  const versionOf = async (sessionId: string) => (await getSession(sessionId)).versionCode
  async function collection(sessionId: string, name: 'exam-definitions' | 'checkpoints' | 'offerings') {
    const versionCode = await versionOf(sessionId)
    try { return (await rules.collection(versionCode, name, new AbortController().signal)).items } catch (error) { throw normalize(error) }
  }
  return {
    async listSessions(page) {
      try {
        const result = await sessions.list('', page, new AbortController().signal)
        result.items.forEach(item => cache.set(item.sessionId, item))
        return {items: result.items, total: result.total, page: result.page, size: result.size}
      } catch (error) { throw normalize(error) }
    },
    getSession,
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
    listVisits: (sessionId, page, size) => visits ? visits.visits(sessionId, page, size) : unavailable('listVisits'),
    getVisit: () => unavailable('getVisit'),
    listTasks: (visitId, page, size) => visits ? visits.tasks(visitId, page, size) : unavailable('listTasks'),
    listExecutions: () => unavailable('listExecutions'),
    createVisit: () => unavailable('createVisit'),
    checkIn: () => unavailable('checkIn'),
    queueTask: () => unavailable('queueTask'),
    startTask: command => planStore ? planStore.startTask(command) : unavailable('startTask'),
    completeTask: command => planStore ? planStore.completeTask(command) : unavailable('completeTask'),
    abortExecution: () => unavailable('abortExecution'),
    finishVisit: () => unavailable('finishVisit'),
  }
}
