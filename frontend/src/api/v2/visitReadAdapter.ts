import type {Task, TaskPage, V2Session, Visit, VisitDetail, VisitPage} from '../../types/v2Visit'
import type {VisitRepository} from './visitRepository'
import {fromHttpStatus} from './v2Errors'

/** Defaults belong to the repository; this validates explicit paging inputs. */
export function validateVisitPaging(page = 0, size = 20): void {
  if (!Number.isInteger(page) || page < 0 || page > 2147483647 || !Number.isInteger(size) || size < 1 || size > 100)
    throw fromHttpStatus(400)
}
const conflict = (): never => { throw fromHttpStatus(409) }
const identifier = (value: string) => typeof value === 'string' && value.length > 0
function context(value: {sessionId: string; rulesetId: string; versionCode: string}, session: V2Session) {
  if (!identifier(session.sessionId) || !identifier(session.rulesetId) || !identifier(session.versionCode)
    || value.sessionId !== session.sessionId || value.rulesetId !== session.rulesetId || value.versionCode !== session.versionCode) conflict()
}
function bindVisit(visit: Visit, session: V2Session, visitId = visit.visitId) {
  if (!identifier(visitId) || visit.visitId !== visitId || !identifier(visit.patientId)
    || visit.sessionId !== session.sessionId || visit.rulesetId !== session.rulesetId) conflict()
}
/** Each response is a backend page snapshot. Cross-page atomicity is not promised;
 * observed context/total changes, duplicates and incomplete pages reject the whole read. */
async function collect<T>(read: (page: number, size: number) => Promise<{items: T[]; total: number; page: number; size: number}>,
  check: (value: {items: T[]; total: number; page: number; size: number}) => void, id: (item: T) => string): Promise<T[]> {
  const items: T[] = [], seen = new Set<string>()
  let total: number | undefined
  for (let page = 0; ; page++) {
    validateVisitPaging(page, 20)
    const response = await read(page, 20)
    check(response)
    if (!Number.isSafeInteger(response.total) || response.total < 0 || response.page !== page || response.size !== 20
      || !Array.isArray(response.items) || (total !== undefined && total !== response.total)) conflict()
    total = response.total
    if (response.items.length !== Math.min(20, Math.max(0, total - page * 20))) conflict()
    for (const item of response.items) {
      const key = id(item)
      if (!identifier(key) || seen.has(key)) conflict()
      seen.add(key); items.push(item)
    }
    if (items.length === total) return items
  }
}
async function compose(repository: VisitRepository, visit: Visit, session: V2Session): Promise<VisitDetail> {
  bindVisit(visit, session)
  const tasks = await collect<Task>((page, size) => repository.listTasks(visit.visitId, page, size), value => {
    const response = value as TaskPage
    context(response, session)
    if (response.visitId !== visit.visitId) conflict()
  }, item => {
    if (item.visitId !== visit.visitId || item.sessionId !== visit.sessionId || item.rulesetId !== visit.rulesetId) conflict()
    return item.taskId
  })
  return {...visit, tasks}
}
async function readVisits(repository: VisitRepository, session: V2Session): Promise<Visit[]> {
  return collect<Visit>((page, size) => repository.listVisits(session.sessionId, page, size),
    value => context(value as VisitPage, session), item => {bindVisit(item, session); return item.visitId})
}
/** The selected Visit binds patient identity; tasks have no patientId. No second Visit lookup. */
export async function listVisitDetails(repository: VisitRepository, session: V2Session): Promise<VisitDetail[]> {
  return Promise.all((await readVisits(repository, session)).map(visit => compose(repository, visit, session)))
}
export async function readVisitDetail(repository: VisitRepository, visitId: string, selectedSession?: V2Session): Promise<VisitDetail> {
  // Supplied parent context uses only the two implemented paged read contracts.
  // Without parent context, legacy Demo links can still resolve their in-memory Visit.
  // The formal repository keeps getVisit unavailable and never sends a request.
  const visit = selectedSession
    ? (await readVisits(repository, selectedSession)).find(item => item.visitId === visitId)
    : await repository.getVisit(visitId)
  if (!visit) throw fromHttpStatus(404)
  const session = selectedSession ?? await repository.getSession(visit.sessionId)
  bindVisit(visit, session, visitId)
  return compose(repository, visit, session)
}
