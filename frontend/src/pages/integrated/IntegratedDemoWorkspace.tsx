import {useEffect, useMemo, useState} from 'react'
import {QueryClient, QueryClientProvider, useQuery} from '@tanstack/react-query'
import {Outlet} from 'react-router-dom'
import {createPlanStoreClientWithAuthorization} from '../../api/v2/planStoreApi'
import type {IntegratedDemoStatus} from '../../api/v2SchedulerIntegratedDemoApi'
import {
  bearerAuthorization, createBearerIntegratedApi, createOneClickClient, oneClickLogin, sessionExpired, type OneClickSession,
} from '../../api/v2OneClickApi'
import {storedSession, storeSession} from '../../api/oneClickSessions'
import type {IntegratedPlanStore, IntegratedRoleContext} from './integratedRole'
import {Feedback} from '../../components/Feedback'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {SchedulingProgress} from './SchedulingProgress'
import './integratedDemo.css'

type WorkspaceRole = 'ADMIN' | 'STAFF'

const statusTone: Record<IntegratedDemoStatus, 'idle' | 'busy' | 'ok' | 'error'> = {
  NEW:'idle', INITIAL_RUNNING:'busy', INITIAL_FAILED:'error', INITIAL_READY:'idle',
  ACTIVE:'ok', REPLANNING:'busy', REPLAN_FAILED:'error', COMPLETE:'ok',
}

export const statusLabel: Record<IntegratedDemoStatus, string> = {
  NEW:'今日健檢排程尚未產生',
  INITIAL_RUNNING:'正在產生健檢排程',
  INITIAL_FAILED:'健檢排程產生失敗',
  INITIAL_READY:'排程方案已產生，等待管理者選擇套用',
  ACTIVE:'健檢排程進行中',
  REPLANNING:'正在進行動態排程調整，暫停下一站指引',
  REPLAN_FAILED:'動態排程調整失敗，暫停下一站指引',
  COMPLETE:'今日所有檢查已完成',
}

/** V2.3: tells the administrator why an on-time completion did not reroute anyone. */
export function replanPolicyText(view: {status: IntegratedDemoStatus; replanPolicy: string | null;
  replanThresholdSec: number | null; replansSkipped: number}): string | null {
  if (view.replanPolicy !== 'DEVIATION' || view.replanThresholdSec === null
    || !['ACTIVE', 'REPLANNING', 'REPLAN_FAILED'].includes(view.status)) return null
  const minutes = view.replanThresholdSec % 60 === 0 ? `${view.replanThresholdSec / 60} 分鐘` : `${view.replanThresholdSec} 秒`
  return `動態重排：檢查完成時間與排程相差 ${minutes}以上才重新排程；目前已有 ${view.replansSkipped} 次完成與排程相符，維持原排程。`
}

const copy: Record<WorkspaceRole, {region: string; title: string; prompt: string; signIn: string; signOut: string}> = {
  ADMIN: {region:'健檢管理系統', title:'登入健檢管理系統', prompt:'按下「登入」即可進入今日健檢場次的管理畫面。',
    signIn:'登入', signOut:'登出管理系統'},
  STAFF: {region:'工作人員工作站', title:'登入工作人員工作站', prompt:'按下「登入」後，選擇您所在的檢查站即可開始作業。',
    signIn:'登入', signOut:'登出工作站'},
}

/**
 * V2.2: one workspace per role. Each role signs in with one click and keeps its own Bearer token in memory;
 * nobody types a password and there is no separate write account. Expired tokens (401) return to the sign-in card.
 */
export default function IntegratedDemoWorkspace({role = 'ADMIN'}: {role?: WorkspaceRole}) {
  const [session, setSessionState] = useState<OneClickSession | null>(() => storedSession(role))
  const [error, setError] = useState<Error | null>(null)
  const [busy, setBusy] = useState(false)
  const text = copy[role]

  const setSession = (next: OneClickSession | null) => {
    storeSession(role, next)
    setSessionState(next)
  }
  async function signIn() {
    if (busy) return
    setBusy(true)
    try {
      setSession(await oneClickLogin(role, {signal:AbortSignal.timeout(15_000)}))
      setError(null)
    } catch (failure) {
      setError(failure instanceof Error ? failure : new Error('登入失敗，請稍後再試。'))
    } finally {
      setBusy(false)
    }
  }
  const expire = () => {
    setSession(null)
    setError(new Error('登入已逾時，請重新登入。'))
  }

  return <section aria-label={text.region} className="space-y-5">
    {session && <div className="integrated-demo-bar">
      <p className="hint">今日健檢場次</p>
      <Button variant="outline" onClick={() => {setSession(null); setError(null)}}>{text.signOut}</Button>
    </div>}
    {session ? <Connected key={session.accessToken} role={role} session={session} onExpired={expire}/>
      : <Card><CardContent className="space-y-3">
        <h1>{text.title}</h1>
        <p>{text.prompt}</p>
        <Button disabled={busy} onClick={() => void signIn()}>{busy ? '登入中…' : text.signIn}</Button>
        <Feedback error={error}/>
      </CardContent></Card>}
  </section>
}

function Connected({role, session, onExpired}: {role: WorkspaceRole; session: OneClickSession; onExpired: () => void}) {
  const queryClient = useMemo(() => new QueryClient({defaultOptions:{queries:{retry:false, gcTime:0}}}), [])
  const api = useMemo(() => createBearerIntegratedApi(session), [session])
  const planClient = useMemo(() => createPlanStoreClientWithAuthorization(bearerAuthorization(session)), [session])
  const scheduling = useMemo(() => role === 'ADMIN' ? createOneClickClient(session) : null, [role, session])
  return <QueryClientProvider client={queryClient}>
    <ConnectedWorkspace role={role} api={api} planClient={planClient} scheduling={scheduling} onExpired={onExpired}/>
  </QueryClientProvider>
}

function ConnectedWorkspace({role, api, planClient, scheduling, onExpired}: {
  role: WorkspaceRole
  api: IntegratedRoleContext['api']
  planClient: IntegratedPlanStore['reader']
  scheduling: IntegratedRoleContext['scheduling']
  onExpired: () => void
}) {
  const query = useQuery({queryKey:['integrated-scheduler-demo'], queryFn:({signal}) => api.view(signal), refetchInterval:1_000})
  const view = query.isError ? undefined : query.data
  const sessionId = view?.sessionId ?? null
  const plan = useQuery({queryKey:['integrated-plan-state', sessionId], enabled:!!sessionId,
    queryFn:({signal}) => planClient.planState(sessionId!, signal), refetchInterval:1_000})
  const expired = sessionExpired(query.error) || sessionExpired(plan.error)
  useEffect(() => { if (expired) onExpired() }, [expired, onExpired])
  if (expired) return null
  const refresh = async () => { await Promise.all([query.refetch(), sessionId ? plan.refetch() : null]) }
  const planStore: IntegratedPlanStore | null = sessionId ? {
    sessionId, reader:planClient, writer:planClient, state:plan.isError ? undefined : plan.data,
    stateError:plan.error, refreshState:async () => { await plan.refetch() },
  } : null
  // 初始排程比較的進度由比較面板顯示，這裡不重複。
  const progress = view?.progress?.kind === 'INITIAL_COMPARISON' ? null : view?.progress ?? null

  return <>
    <Feedback error={query.error} loading={query.isPending} retry={() => void refresh()}/>
    {view && <>
      <div className="integrated-plan-status" data-tone={statusTone[view.status]}>
        <p role="status">{statusLabel[view.status]}</p>
        <p>已完成 {view.completedCount} / {view.totalCount} 項檢查</p>
      </div>
      {role === 'ADMIN' && replanPolicyText(view) && <p className="hint" data-testid="replan-policy">{replanPolicyText(view)}</p>}
      <SchedulingProgress progress={progress}/>
      <Outlet context={{api, view, refresh, fetching:query.isFetching, fetchedAt:query.dataUpdatedAt, planStore, role,
        scheduling} satisfies IntegratedRoleContext}/>
    </>}
  </>
}
