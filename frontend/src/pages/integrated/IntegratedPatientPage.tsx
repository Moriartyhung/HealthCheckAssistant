import {useEffect, useRef, useState} from 'react'
import type {FormEvent} from 'react'
import {QueryClient, QueryClientProvider, useQuery} from '@tanstack/react-query'
import {ArrowRight, CheckCircle2, Circle} from 'lucide-react'
import {createBearerIntegratedApi, OneClickError, oneClickLogin, sessionExpired} from '../../api/v2OneClickApi'
import {syntheticPatientAccount} from '../../api/v2SchedulerIntegratedDemoApi'
import type {IntegratedDemoApi, IntegratedSelf} from '../../api/v2SchedulerIntegratedDemoApi'
import {storedSession, storeSession} from '../../api/oneClickSessions'
import {Feedback} from '../../components/Feedback'
import {JobProgress} from '../../components/JobProgress'
import {ProgressSummary} from '../../components/ProgressSummary'
import {Badge} from '../../components/ui/badge'
import {Button} from '../../components/ui/button'
import {Card, CardContent, CardHeader, CardTitle} from '../../components/ui/card'
import {Input} from '../../components/ui/input'
import {integratedTime} from './integratedRole'
import './integratedDemo.css'

type PatientSession = {api: IntegratedDemoApi; account: string; queryClient: QueryClient}
const SESSION_KEY = 'PATIENT'

function connect(account: string, accessToken: Parameters<typeof createBearerIntegratedApi>[0]): PatientSession {
  return {api:createBearerIntegratedApi(accessToken), account,
    queryClient:new QueryClient({defaultOptions:{queries:{retry:false, gcTime:0}}})}
}

/**
 * V2.2: the patient's own page. One-click sign-in with the patient code; the server binds the token to that patient and
 * only ever returns that patient's visit. The token lives in this tab's memory only.
 */
export default function IntegratedPatientPage() {
  const [session, setSession] = useState<PatientSession | null>(() => {
    const stored = storedSession(SESSION_KEY)
    return stored?.subject ? connect(stored.subject, stored) : null
  })
  const [error, setError] = useState<Error | null>(null)
  const [busy, setBusy] = useState(false)
  const [code, setCode] = useState('P001')

  async function login(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const account = code.trim().toUpperCase()
    if (!syntheticPatientAccount.test(account)) {
      setError(new Error('請輸入受檢者代碼，例如 P001。'))
      return
    }
    setBusy(true)
    try {
      const next = await oneClickLogin('PATIENT', {patientId:account, signal:AbortSignal.timeout(15_000)})
      storeSession(SESSION_KEY, next)
      setSession(connect(account, next))
      setError(null)
    } catch (failure) {
      setError(failure instanceof OneClickError && failure.status === 404
        ? new Error('找不到這位受檢者，請確認代碼後再試。')
        : failure instanceof Error ? failure : new Error('登入失敗，請稍後再試。'))
    } finally {
      setBusy(false)
    }
  }
  function logout(message?: string) {
    storeSession(SESSION_KEY, null)
    setSession(null)
    setError(message ? new Error(message) : null)
  }

  return <section aria-label="受檢者個人頁面" className="space-y-5">
    <div className="page-intro">
      <span className="eyebrow">MY HEALTH CHECK</span>
      <h1>我的健檢進度</h1>
      <p>查看已完成的檢查與下一個站點。</p>
    </div>
    {session && <div className="integrated-demo-bar">
      <p className="hint">受檢者 {session.account}</p>
      <Button variant="outline" onClick={() => logout()}>登出</Button>
    </div>}
    {session ? <QueryClientProvider client={session.queryClient}>
      <OwnVisit api={session.api} account={session.account} onExpired={() => logout('登入已逾時，請重新登入。')}/>
    </QueryClientProvider> : <Card><CardContent className="space-y-3">
      <h2>受檢者登入</h2>
      <form autoComplete="off" onSubmit={event => void login(event)} className="space-y-3">
        <label className="block">受檢者代碼<Input name="account" autoComplete="off" maxLength={4} required placeholder="P001"
          value={code} onChange={event => setCode(event.target.value)}/></label>
        <p className="hint">輸入報到時取得的受檢者代碼。</p>
        <Button disabled={busy}>{busy ? '登入中…' : '登入'}</Button>
      </form>
      <Feedback error={error}/>
    </CardContent></Card>}
  </section>
}

function pausedMessage(self: IntegratedSelf) {
  if (self.completedCount === self.totalCount) return '所有檢查已完成。'
  if (self.nextStationStatus === 'FAILED_PLAN_RETAINED' || self.status === 'REPLAN_FAILED') return '下一站暫時無法更新，請依現場工作人員指示。'
  if (self.status === 'REPLANNING') return '正在為您更新下一站，完成後會自動顯示。'
  if (!self.guidanceAvailable) return '今日健檢排程尚未開始，請稍候。'
  return '目前沒有下一站安排。'
}

/** 下一站更新狀態：依後端的 nextStationStatus 與工作階段；這不是健檢完成百分比。 */
function updateStage(self: IntegratedSelf): string | null {
  if (self.completedCount === self.totalCount) return null
  if (self.nextStationStatus === 'WAITING_FOR_REPLAN') return '檢查已完成，等待排程調整'
  if (self.nextStationStatus === 'REPLANNING') {
    const phase = self.progress?.finishedAt === null ? self.progress.phase : null
    return phase === 'SUBMITTED' || phase === 'PREPARING' ? '正在確認剩餘檢查項目' : '正在重新安排下一站'
  }
  return null
}

export function NextStationUpdate({self}: {self: IntegratedSelf}) {
  const seen = useRef<string | null>(self.planVersion)
  const [updated, setUpdated] = useState<string | null>(null)
  useEffect(() => {
    // 每個新版本只提示一次：與前一次輪詢看到的版本比較。
    if (self.planVersion && seen.current !== null && self.planVersion !== seen.current
      && self.nextStationStatus === 'NEW_PLAN_ACTIVE') setUpdated(self.planVersion)
    if (self.planVersion) seen.current = self.planVersion
  }, [self.planVersion, self.nextStationStatus])
  const stage = updateStage(self)
  if (stage) {
    const running = self.progress?.finishedAt === null ? self.progress : null
    return <JobProgress title="正在為您更新下一站" label="下一站更新進度" stage={stage}
      elapsedMs={running && (running.kind === 'REPLAN' || running.kind === 'CANDIDATE') ? running.elapsedMs : null}/>
  }
  if (updated && updated === self.planVersion && self.guidanceAvailable) {
    return <div className="feedback success" role="status"><CheckCircle2/><span>下一站已更新。</span></div>
  }
  return null
}

function OwnVisit({api, account, onExpired}: {api: IntegratedDemoApi; account: string; onExpired: () => void}) {
  const query = useQuery({queryKey:['integrated-patient-self', account], queryFn:({signal}) => api.me(account, signal),
    refetchInterval:1_000})
  const expired = sessionExpired(query.error)
  useEffect(() => { if (expired) onExpired() }, [expired, onExpired])
  const self = query.isError ? undefined : query.data
  if (!self) return <Feedback error={query.error} loading={query.isPending} retry={() => void query.refetch()}/>
  const next = self.next
  const exams = [...self.exams].sort((a, b) => (a.completedSec ?? a.startSec ?? Number.MAX_SAFE_INTEGER)
    - (b.completedSec ?? b.startSec ?? Number.MAX_SAFE_INTEGER))
  const paused = self.status === 'REPLANNING' || self.status === 'REPLAN_FAILED'
  return <>
    <NextStationUpdate self={self}/>
    <div className="patient-overview">
      <Card>
        <CardHeader><div className="flex items-center justify-between gap-4">
          <CardTitle>{self.patientName}</CardTitle><Badge variant="secondary">{self.patientId}</Badge>
        </div></CardHeader>
        <CardContent><p className="hint">健檢整體完成進度</p><ProgressSummary completed={self.completedCount} total={self.totalCount}/>
          {self.declinedOptional.length ? <p className="hint">選做項目（未選，不排入）：
            {self.declinedOptional.map(exam => exam.examName).join('、')}</p> : null}
        </CardContent>
      </Card>
      <Card className="next-station" role="region" aria-label="下一站建議" data-state={paused ? 'paused' : undefined}>
        <CardHeader><CardTitle>下一站建議</CardTitle></CardHeader>
        <CardContent>
          <p>{next ? '建議前往以下站點。' : pausedMessage(self)}</p>
          {next && <div className="next-detail"><div>
            <h2>{next.stationName}</h2>
            <p>{next.examName} · {next.stationId}</p>
            <p className="hint">預計檢查時間 {integratedTime(self.epochAt, next.startSec)}–{integratedTime(self.epochAt, next.endSec)}</p>
          </div><ArrowRight aria-hidden="true"/></div>}
        </CardContent>
      </Card>
    </div>
    <div className="patient-grid">
      {(['PENDING', 'COMPLETED'] as const).map(state => {
        const label = state === 'PENDING' ? '待完成項目' : '已完成項目'
        const rows = exams.filter(exam => exam.state === state)
        return <Card key={state} role="region" aria-label={label}>
          <CardHeader><div className="flex items-center justify-between gap-4">
            <CardTitle>{label}</CardTitle><span className="count-chip">{rows.length} 項</span>
          </div></CardHeader>
          <CardContent>
            {!rows.length && <p className="hint">{state === 'PENDING' ? '已完成所有檢查' : '尚無已完成項目'}</p>}
            <ul className="exam-list">{rows.map(exam => {
              const isNext = exam.taskId === next?.taskId
              return <li key={exam.taskId} data-next={isNext || undefined}>
                {state === 'COMPLETED' ? <CheckCircle2 className="text-primary"/> : <Circle className="text-muted-foreground"/>}
                <div>
                  <strong>{exam.examName}</strong>{isNext && <Badge className="next-badge">下一站</Badge>}
                  <p>{exam.stationName === null ? '尚未排入時段' : exam.stationName
                    + (state === 'PENDING' && !isNext && exam.startSec !== null ? ' · ' + integratedTime(self.epochAt, exam.startSec) + ' 起' : '')}</p>
                  {exam.completedSec !== null && <p>完成於 {integratedTime(self.epochAt, exam.completedSec)}</p>}
                </div>
              </li>
            })}</ul>
          </CardContent>
        </Card>
      })}
    </div>
  </>
}
