import type {V2Session} from '../../types/v2Visit'

/**
 * 前端按鈕的保守開關；最終裁決永遠在伺服器。
 * DRAFT 場次、規則未核可，或 readiness 未回報可用時，一律不可登記或執行，
 * 即使 readiness 旗標與狀態互相矛盾也一樣。
 */
export function canRegisterVisit(session: V2Session): boolean {
  return session.status === 'OPEN' && session.readiness.rulesetStatus === 'APPROVED' && session.readiness.canRegisterVisit
}
export function canExecute(session: V2Session): boolean {
  return session.status === 'OPEN' && session.readiness.rulesetStatus === 'APPROVED' && session.readiness.canExecute
}
