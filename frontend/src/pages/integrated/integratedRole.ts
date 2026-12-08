
import {useOutletContext} from 'react-router-dom'
import type {IntegratedDemoApi, IntegratedDemoView} from '../../api/v2SchedulerIntegratedDemoApi'
import type {PlanState, PlanStoreClient} from '../../api/v2/planStoreApi'
import {V2ApiError} from '../../api/v2/v2Errors'
import type {OneClickClient} from '../../api/v2OneClickApi'

/**
 * V2.2: the plan-store connection of one signed-in role. Admin and staff each use their own one-click Bearer token;
 * the server decides what each role may read or change. reader and writer are the same client.
 */
export interface IntegratedPlanStore {
  sessionId: string
  reader: PlanStoreClient
  writer: PlanStoreClient
  /** Latest P1; undefined until the first read, or after a failed read (never an outdated revision). */
  state: PlanState | undefined
  stateError: Error | null
  refreshState: () => Promise<void>
}

export interface IntegratedRoleContext {
  api: IntegratedDemoApi
  view: IntegratedDemoView
  refresh: () => Promise<void>
  fetching: boolean
  fetchedAt: number
  /** Present once the server names its session. */
  planStore?: IntegratedPlanStore | null
  /** V2.2: the signed-in role of this workspace. */
  role?: 'ADMIN' | 'STAFF'
  /** V2.2: initial schedule comparison (admin only). */
  scheduling?: OneClickClient | null
}

export function useIntegratedRole() {
  return useOutletContext<IntegratedRoleContext | null>()
}

const clock = new Intl.DateTimeFormat('zh-TW', {
  timeZone:'Asia/Taipei', hour:'2-digit', minute:'2-digit', second:'2-digit', hourCycle:'h23',
})

export function integratedTime(epochAt: string, seconds: number) {
  return clock.format(Date.parse(epochAt) + seconds * 1_000)
}

export function integratedCommandError(error: Error | null) {
  if (!error || !('code' in error)) return error
  if (error.code === 'STALE_PLAN') return new Error('排程已更新，請重新查詢後再操作。')
  if (error.code === 'CODE_ALREADY_USED') return new Error('確認碼已使用。')
  return error
}

/** Plain-language text for P2／P3／P5／P6 refusals; the code stays visible in parentheses for testing. */
const planStoreText: Record<string, string> = {
  STALE_PLAN: '排程狀態已更新（可能剛重排或有人操作過），已重新讀取，請再確認一次。',
  PLAN_NOT_ACTIVE: '排程正在重排或尚未套用，暫停開始／完成。',
  ALREADY_STARTED: '這項檢查已經開始，不會重複記錄。',
  ALREADY_COMPLETED: '這項檢查已經完成，不會重複記錄。',
  NOT_STARTED: '這項檢查尚未開始，不能直接完成。',
  NOT_IN_PLAN: '這項檢查不在目前的排程中，請重新讀取排程。',
  IDEMPOTENCY_KEY_REUSED: '這個操作識別已用於不同的操作，請重新讀取後再操作一次。',
  INVALID_TIME: '伺服器記錄的實際時間不合法，這次操作沒有寫入。',
  NOTHING_TO_REPLAN: '還沒有任何完成紀錄，沒有可以重排的依據。',
  WORK_IN_PROGRESS: '還有檢查進行中，請等進行中的檢查完成後再重排。',
  SCHEDULER_BUSY: '求解器正在處理另一個排程工作，請稍後再試。',
  CANDIDATE_NOT_FOUND: '這個重排候選已失效（可能有新的完成紀錄或已被取代），請重新產生。',
  SESSION_NOT_FOUND: '找不到今日健檢場次，請重新登入。',
  PREREQUISITES_NOT_MET: '這項檢查的前置檢查尚未完成，暫時不能開始。',
  PLAN_STATE_CHANGED: '排程狀態已變更，已重新讀取，請再確認一次。',
}

export function planStoreCommandError(error: Error | null): Error | null {
  if (!(error instanceof V2ApiError)) return error
  if (error.kind === 'NETWORK') return new Error('網路中斷，無法確認是否送達。可以按「重送」，系統會用同一個操作識別，不會重複記錄。')
  if (error.status === 429) return new Error(planStoreText.SCHEDULER_BUSY + '（SCHEDULER_BUSY）')
  if (error.code && planStoreText[error.code]) return new Error(`${planStoreText[error.code]}（${error.code}）`)
  if (error.status === 422) return new Error(`求解或 Java 驗算沒有產生可用的候選，原有排程維持不變。（${error.code ?? 'UNPROCESSABLE'}）`)
  if (error.kind === 'FORBIDDEN') return new Error('目前的登入身分無法執行此操作。（FORBIDDEN）')
  if (error.kind === 'UNAUTHENTICATED') return new Error('登入已逾時，請重新登入。（UNAUTHENTICATED）')
  return error
}
