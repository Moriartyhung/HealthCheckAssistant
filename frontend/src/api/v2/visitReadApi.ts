/**
 * V2.1 W1：C02 Visit 列表（GET /api/v2/sessions/{sessionId}/visits）與 C04 Task 列表（GET /api/v2/visits/{visitId}/tasks）。
 * 後端由可信 scope（本機合成授權檔）決定能看哪些受檢者；沒有 scope 或不在 scope 內一律 403／404，Web 不自行補資料。
 * 帳密只存在呼叫端（頁面）的閉包，與 v2SessionApi 相同的本機限制與 fetch 設定。
 */
import type {Task, TaskPage, Visit, VisitPage} from '../../types/v2Visit'
import {TASK_FIELDS, VISIT_FIELDS} from '../../types/v2Visit'
import {v2LocalEnabled} from '../v2ReadonlyApi'
import {fromHttpStatus, V2ApiError} from './v2Errors'

const ID = /^[1-9][0-9]{0,18}$/
const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value)
const text = (value: unknown) => typeof value === 'string' && value.length > 0
const nullableText = (value: unknown) => value === null || typeof value === 'string'
const invalid = () => new V2ApiError('SERVER', 'V2 服務回傳的資料格式不正確，已停止處理。', 500, 'INVALID_RESPONSE')

function pageMeta(value: Record<string, unknown>, page: number, size: number) {
  if (!['sessionId', 'rulesetId', 'versionCode'].every(key => text(value[key])) || !Array.isArray(value.items)
    || !Number.isSafeInteger(value.total) || (value.total as number) < 0 || value.page !== page || value.size !== size
    || value.items.length > size) throw invalid()
}
function visit(value: unknown): Visit {
  if (!record(value) || !VISIT_FIELDS.every(key => key in value)
    || !['visitId', 'sessionId', 'rulesetId', 'patientId', 'occurrenceNo', 'flowMode', 'status', 'rowVersion'].every(key => text(value[key]))
    || !['arrivalSeq', 'checkedInAt', 'releaseAt', 'dueAt', 'mobilityProfile'].every(key => nullableText(value[key]))) throw invalid()
  return value as unknown as Visit
}
function task(value: unknown): Task {
  if (!record(value) || !TASK_FIELDS.every(key => key in value) || typeof value.required !== 'boolean'
    || !['taskId', 'visitId', 'sessionId', 'rulesetId', 'examDefId', 'examCode', 'examName', 'occurrenceNo', 'variantCode', 'status',
      'sourceKind', 'rowVersion'].every(key => text(value[key]))
    || !['earliestStartAt', 'latestEndAt', 'completedAt'].every(key => nullableText(value[key]))) throw invalid()
  return value as unknown as Task
}
function paging(page: number, size: number) {
  if (!Number.isInteger(page) || page < 0 || page > 2147483647 || !Number.isInteger(size) || size < 1 || size > 100)
    throw fromHttpStatus(400)
}

export function createV2VisitReader(username: string, password: string) {
  if (!v2LocalEnabled()) throw new V2ApiError('FORBIDDEN', '僅限本機 Vite 開發；正式建置不提供測試認證。', 403)
  const authorization = `Basic ${btoa(Array.from(new TextEncoder().encode(`${username}:${password}`), byte => String.fromCharCode(byte)).join(''))}`
  async function get(path: string, signal: AbortSignal): Promise<Record<string, unknown>> {
    if (!v2LocalEnabled()) throw new V2ApiError('FORBIDDEN', '僅限本機 Vite 開發；正式建置不提供測試認證。', 403)
    let response: Response
    try {
      response = await fetch(path, {method: 'GET', signal, redirect: 'error', credentials: 'omit', cache: 'no-store',
        referrerPolicy: 'no-referrer', headers: {Accept: 'application/json', Authorization: authorization}})
    } catch (error) {
      if (signal.aborted) throw error
      throw fromHttpStatus(0)
    }
    const body: unknown = await response.json().catch(() => null)
    if (!response.ok) throw fromHttpStatus(response.status, body)
    if (!record(body)) throw invalid()
    return body
  }
  return {
    /** C02：一頁受檢者；每一筆都必須屬於所要求的場次。 */
    async visits(sessionId: string, page = 0, size = 20, signal = new AbortController().signal): Promise<VisitPage> {
      if (!ID.test(sessionId)) throw fromHttpStatus(400)
      paging(page, size)
      const body = await get(`/api/v2/sessions/${sessionId}/visits?${new URLSearchParams({page: String(page), size: String(size)})}`, signal)
      pageMeta(body, page, size)
      if (body.sessionId !== sessionId) throw invalid()
      const items = (body.items as unknown[]).map(visit)
      if (items.some(item => item.sessionId !== sessionId)) throw invalid()
      return {...(body as unknown as VisitPage), items}
    },
    /** C04：一頁檢查項目；每一筆都必須屬於所要求的受檢者。 */
    async tasks(visitId: string, page = 0, size = 20, signal = new AbortController().signal): Promise<TaskPage> {
      if (!ID.test(visitId)) throw fromHttpStatus(400)
      paging(page, size)
      const body = await get(`/api/v2/visits/${visitId}/tasks?${new URLSearchParams({page: String(page), size: String(size)})}`, signal)
      pageMeta(body, page, size)
      if (body.visitId !== visitId) throw invalid()
      const items = (body.items as unknown[]).map(task)
      if (items.some(item => item.visitId !== visitId)) throw invalid()
      return {...(body as unknown as TaskPage), items}
    },
  }
}

export type V2VisitReader = ReturnType<typeof createV2VisitReader>
