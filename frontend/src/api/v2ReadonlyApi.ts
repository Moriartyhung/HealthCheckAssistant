import { USE_MSW } from '../config/runtime'

export type V2Status = 'APPROVED' | 'DRAFT' | 'RETIRED' | 'ARCHIVE'
export type V2Row = Record<string, unknown>
export interface V2Ruleset extends V2Row { rulesetId: string; versionCode: string; status: V2Status; previewOnly: boolean; operationallyUsable: boolean; schedulingReady: boolean }
export const collections = ['exam-definitions', 'checkpoints', 'locations', 'offerings', 'exam-rules', 'travel-times'] as const
export type Collection = typeof collections[number]
export interface V2List<T> { items: T[]; total: number }
export interface V2Collection extends V2List<V2Row> { versionCode: string; rulesetStatus: V2Status; previewOnly: boolean }
export function v2LocalEnabled() {
  return import.meta.env.DEV && !USE_MSW && typeof window !== 'undefined'
    && ['localhost', '127.0.0.1', '[::1]'].includes(window.location.hostname)
    && ['http:', 'https:'].includes(window.location.protocol)
}
export class V2ReadError extends Error {
  constructor(public readonly status: number, public readonly requestId?: string) {
    super(status === 401 ? '認證失敗或已失效，請重新輸入本機測試帳密。'
      : status === 403 ? '權限不足；查詢未發布版本需要 V2_READ 與 V2_PREVIEW。'
      : status === 0 ? '無法連線至 V2 服務，請確認本機 API 與代理設定。'
      : 'V2 服務暫時無法使用，請稍後重試。')
  }
}
function validateList<T>(value: unknown): V2List<T> {
  if (!value || typeof value !== 'object' || !('items' in value) || !Array.isArray(value.items)
    || !('total' in value) || value.total !== value.items.length) throw new V2ReadError(500)
  return value as V2List<T>
}
// This closure is owned by the mounted page only. Never put it in a global cache or storage.
export function createV2Reader(username: string, password: string) {
  if (!v2LocalEnabled()) throw new V2ReadError(403)
  const authorization = `Basic ${btoa(Array.from(new TextEncoder().encode(`${username}:${password}`), byte => String.fromCharCode(byte)).join(''))}`
  async function get(path: string, signal: AbortSignal): Promise<unknown> {
    if (!v2LocalEnabled()) throw new V2ReadError(403)
    let response: Response
    try {
      response = await fetch(`/api/v2/rulesets${path}`, {method: 'GET', signal, redirect: 'error',
        credentials: 'omit', cache: 'no-store', referrerPolicy: 'no-referrer', headers: {Accept: 'application/json', Authorization: authorization}})
    } catch (error) { if (signal.aborted) throw error; throw new V2ReadError(0) }
    let body: unknown
    try { body = await response.json() } catch { throw new V2ReadError(response.ok ? 500 : response.status) }
    if (!response.ok) {
      const id = body && typeof body === 'object' && 'requestId' in body && typeof body.requestId === 'string'
        && /^[0-9a-f-]{36}$/i.test(body.requestId) ? body.requestId : undefined
      throw new V2ReadError(response.status, id)
    }
    return body
  }
  return {
    async list(status: V2Status, signal: AbortSignal) {
      const result = validateList<V2Ruleset>(await get(`?status=${encodeURIComponent(status)}`, signal))
      if (result.items.some(item => !item || typeof item.versionCode !== 'string' || item.status !== status)) throw new V2ReadError(500)
      return result
    },
    async detail(version: string, signal: AbortSignal) {
      const result = await get(`/${encodeURIComponent(version)}`, signal) as V2Ruleset
      if (!result || result.versionCode !== version || typeof result.status !== 'string') throw new V2ReadError(500)
      return result
    },
    async collection(version: string, kind: Collection, signal: AbortSignal) {
      if (!collections.includes(kind)) throw new V2ReadError(400)
      const value = await get(`/${encodeURIComponent(version)}/${kind}`, signal)
      validateList<V2Row>(value)
      const result = value as V2Collection
      if (result.versionCode !== version || result.items.some(item => !item || typeof item !== 'object')) throw new V2ReadError(500)
      return result
    },
  }
}
