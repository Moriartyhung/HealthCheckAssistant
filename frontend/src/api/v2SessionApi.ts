import {v2LocalEnabled, V2ReadError} from './v2ReadonlyApi'

export type SessionStatus = '' | 'DRAFT' | 'OPEN' | 'CLOSED' | 'ARCHIVED'
export interface SessionReadiness {
  sessionId: string; rulesetStatus: string; stateRev: string; rowVersion: string; activeCalRev: string | null
  evaluatedAt: string; canSaveDraft: boolean; canRegisterVisit: boolean; canOpen: boolean; canExecute: boolean
  schedulingReady: boolean; assessmentStatus: string
  blockers: {code: string; feature: string; field: string; severity: string}[]
}
export interface V2Session {
  sessionId: string; sessionCode: string; rulesetId: string; versionCode: string; mode: string; status: string
  startsAt: string | null; endsAt: string | null; timezoneRegion: string; localDate: string | null
  activeCalRev: string | null; stateRev: string; rowVersion: string; readiness: SessionReadiness
}
export interface SessionPage {items: V2Session[]; total: number; page: number; size: number}
/** 02F-1 已實作：GET /api/v2/sessions/{sessionId}/preparation-report。status 未知時畫面保守呈現，不視為 PASS。 */
export interface PreparationCheck {code: string; feature: string; field: string; status: string; reasonCode: string; sourceRef: string | null}
export interface PreparationReport {
  sessionId: string; versionCode: string; rulesetRowVersion: string | null; sessionRowVersion: string; stateRev: string
  activeCalRev: string | null; evaluatedAt: string; assessmentStatus: string; readiness: SessionReadiness; checks: PreparationCheck[]
}
const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value)
const id = (value: unknown): value is string => typeof value === 'string' && /^[1-9][0-9]{0,18}$/.test(value)
const revision = (value: unknown) => typeof value === 'string' && /^(0|[1-9][0-9]{0,18})$/.test(value)
const nullable = (value: unknown) => value === null || typeof value === 'string'
function readiness(value: unknown, expectedId: string): SessionReadiness {
  if (!record(value) || value.sessionId !== expectedId || !revision(value.stateRev) || !revision(value.rowVersion)
    || !nullable(value.activeCalRev) || typeof value.rulesetStatus !== 'string' || typeof value.evaluatedAt !== 'string'
    || typeof value.assessmentStatus !== 'string'
    || ['canSaveDraft','canRegisterVisit','canOpen','canExecute','schedulingReady'].some(key=>typeof value[key] !== 'boolean')
    || !Array.isArray(value.blockers) || value.blockers.some(b=>!record(b) || ['code','feature','field','severity'].some(key=>typeof b[key] !== 'string'))) throw new V2ReadError(500)
  return value as unknown as SessionReadiness
}
function session(value: unknown): V2Session {
  if (!record(value) || !id(value.sessionId) || !id(value.rulesetId) || !revision(value.stateRev) || !revision(value.rowVersion)
    || ['sessionCode','versionCode','mode','status','timezoneRegion'].some(key=>typeof value[key] !== 'string')
    || ['startsAt','endsAt','activeCalRev','localDate'].some(key=>!nullable(value[key]))) throw new V2ReadError(500)
  readiness(value.readiness, value.sessionId)
  return value as unknown as V2Session
}
// Page-owned credential closure, separate from the rules page and all global query caches.
export function createV2SessionReader(username: string, password: string) {
  if (!v2LocalEnabled()) throw new V2ReadError(403)
  const authorization = `Basic ${btoa(Array.from(new TextEncoder().encode(`${username}:${password}`), byte=>String.fromCharCode(byte)).join(''))}`
  async function get(path: string, signal: AbortSignal): Promise<unknown> {
    if (!v2LocalEnabled()) throw new V2ReadError(403)
    let response: Response
    try {
      response = await fetch(`/api/v2/sessions${path}`, {method:'GET', signal, redirect:'error', credentials:'omit',
        cache:'no-store', referrerPolicy:'no-referrer', headers:{Accept:'application/json', Authorization:authorization}})
    } catch (error) {if (signal.aborted) throw error; throw new V2ReadError(0)}
    let body: unknown
    try {body=await response.json()} catch {throw new V2ReadError(response.ok ? 500 : response.status)}
    if (!response.ok) throw new V2ReadError(response.status)
    return body
  }
  return {
    async list(status: SessionStatus, page: number, signal: AbortSignal): Promise<SessionPage> {
      if (!['','DRAFT','OPEN','CLOSED','ARCHIVED'].includes(status) || !Number.isInteger(page) || page<0 || page>2147483647) throw new V2ReadError(400)
      const query = new URLSearchParams({...(status ? {status} : {}),page:String(page),size:'20'})
      const body=await get(`?${query}`, signal)
      if (!record(body) || !Array.isArray(body.items) || !Number.isSafeInteger(body.total) || (body.total as number)<body.items.length
        || body.page !== page || body.size !== 20 || body.items.length>20) throw new V2ReadError(500)
      body.items.forEach(session)
      return body as unknown as SessionPage
    },
    async detail(sessionId: string, signal: AbortSignal) {
      if (!id(sessionId)) throw new V2ReadError(400)
      const value=session(await get(`/${sessionId}`, signal))
      if (value.sessionId !== sessionId) throw new V2ReadError(500)
      return value
    },
    async readiness(sessionId: string, signal: AbortSignal) {
      if (!id(sessionId)) throw new V2ReadError(400)
      return readiness(await get(`/${sessionId}/readiness`, signal), sessionId)
    },
    async preparationReport(sessionId: string, signal: AbortSignal): Promise<PreparationReport> {
      if (!id(sessionId)) throw new V2ReadError(400)
      const body = await get(`/${sessionId}/preparation-report`, signal)
      if (!record(body) || body.sessionId !== sessionId || typeof body.versionCode !== 'string' || !nullable(body.rulesetRowVersion)
        || !revision(body.sessionRowVersion) || !revision(body.stateRev) || !nullable(body.activeCalRev)
        || typeof body.evaluatedAt !== 'string' || typeof body.assessmentStatus !== 'string' || !Array.isArray(body.checks)
        || body.checks.some(c => !record(c) || ['code','feature','field','status','reasonCode'].some(key => typeof c[key] !== 'string') || !nullable(c.sourceRef))) throw new V2ReadError(500)
      readiness(body.readiness, sessionId)
      return body as unknown as PreparationReport
    },
  }
}
