import {useEffect, useState} from 'react'
import type {FormEvent} from 'react'
import {QueryClient, QueryClientProvider, useQuery} from '@tanstack/react-query'
import {ArrowRight, CheckCircle2, Circle} from 'lucide-react'
import {createSchedulerDemoApi, SchedulerDemoError} from '../../api/v2SchedulerDemoApi'
import {syntheticPatientAccount} from '../../api/v2SchedulerIntegratedDemoApi'
import type {IntegratedDemoApi, IntegratedSelf} from '../../api/v2SchedulerIntegratedDemoApi'
import {Feedback} from '../../components/Feedback'
import {ProgressSummary} from '../../components/ProgressSummary'
import {Badge} from '../../components/ui/badge'
import {Button} from '../../components/ui/button'
import {Card, CardContent, CardHeader, CardTitle} from '../../components/ui/card'
import {Input} from '../../components/ui/input'
import {integratedTime} from './integratedRole'
import {SchedulingProgress} from './SchedulingProgress'
import './integratedDemo.css'

/**
 * V2.1 U1: the synthetic patient's own page. Each of the synthetic patients logs in with its own account (P001…)
 * and the shared demo password; the server decides whose visit is returned. There is no roster to choose from and
 * the page never asks for the full view. The credentials live only in memory and are dropped on logout or page hide.
 */
export default function IntegratedPatientPage() {
  const [session, setSession] = useState<{api: IntegratedDemoApi; account: string; queryClient: QueryClient} | null>(null)
  const [error, setError] = useState<Error | null>(null)
  useEffect(() => {
    const logout = () => setSession(null)
    window.addEventListener('pagehide', logout)
    return () => window.removeEventListener('pagehide', logout)
  }, [])

  function login(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const account = String(fields.get('account') ?? '').trim().toUpperCase()
    const password = String(fields.get('password') ?? '')
    event.currentTarget.reset()
    if (!syntheticPatientAccount.test(account) || !password) {
      setError(new Error('請輸入受檢者代碼（例如 P001）與展示密碼。'))
      return
    }
    try {
      const api = createSchedulerDemoApi(account, password).integrated
      setSession({api, account, queryClient:new QueryClient({defaultOptions:{queries:{retry:false, gcTime:0}}})})
      setError(null)
    } catch (failure) {
      setError(failure instanceof Error ? failure : new Error('無法連線至本機展示服務。'))
    }
  }

  return <section aria-label="受檢者個人頁面" className="space-y-5">
    <div className="page-intro">
      <span className="eyebrow">MY HEALTH CHECK</span>
      <h1>我的健檢進度</h1>
      <p>以自己的受檢者帳號登入，查看已完成的檢查與下一個站點。</p>
    </div>
    <div className="integrated-demo-bar">
      <p className="hint">本機合成場次 · SYNTHETIC / NOT_PUBLISHED</p>
      {session && <Button variant="outline" onClick={() => setSession(null)}>登出 {session.account}</Button>}
    </div>
    {session ? <QueryClientProvider client={session.queryClient}>
      <OwnVisit api={session.api} account={session.account}/>
    </QueryClientProvider> : <Card><CardContent className="space-y-3">
      <h2>受檢者登入</h2>
      <form autoComplete="off" onSubmit={login} className="space-y-3">
        <label className="block">受檢者代碼<Input name="account" autoComplete="off" maxLength={4} required placeholder="P001"/></label>
        <label className="block">展示密碼<Input name="password" type="password" autoComplete="off" required/></label>
        <Button>登入</Button>
      </form>
      <Feedback error={error}/>
    </CardContent></Card>}
  </section>
}

function loginError(error: Error | null) {
  if (error instanceof SchedulerDemoError && error.status === 401) return new Error('受檢者代碼或展示密碼不正確，請重新登入。')
  if (error instanceof SchedulerDemoError && error.status === 403) return new Error('此帳號不是受檢者帳號，請以受檢者代碼登入。')
  return error
}

function pausedMessage(self: IntegratedSelf) {
  if (self.completedCount === self.totalCount) return '所有檢查已完成。'
  if (self.status === 'REPLANNING') return '排程重新計算中，完成後會顯示新的下一站。'
  if (self.status === 'REPLAN_FAILED') return '排程暫停中，請依現場工作人員指示。'
  if (!self.guidanceAvailable) return '展示排程尚未套用。'
  return '目前無下一站安排。'
}

function OwnVisit({api, account}: {api: IntegratedDemoApi; account: string}) {
  const query = useQuery({queryKey:['integrated-patient-self', account], queryFn:({signal}) => api.me(account, signal),
    refetchInterval:1_000})
  const self = query.isError ? undefined : query.data
  if (!self) return <Feedback error={loginError(query.error)} loading={query.isPending} retry={() => void query.refetch()}/>
  const next = self.next
  const exams = [...self.exams].sort((a, b) => (a.completedSec ?? a.startSec ?? Number.MAX_SAFE_INTEGER)
    - (b.completedSec ?? b.startSec ?? Number.MAX_SAFE_INTEGER))
  const paused = self.status === 'REPLANNING' || self.status === 'REPLAN_FAILED'
  return <>
    <SchedulingProgress progress={self.progress}/>
    <div className="patient-overview">
      <Card>
        <CardHeader><div className="flex items-center justify-between gap-4">
          <CardTitle>{self.patientName}</CardTitle><Badge variant="secondary">{self.patientId}</Badge>
        </div></CardHeader>
        <CardContent><ProgressSummary completed={self.completedCount} total={self.totalCount}/>
          {self.declinedOptional.length ? <p className="hint">選做項目（未選，不排入）：
            {self.declinedOptional.map(exam => exam.examName).join('、')}</p> : null}
          <p className="hint">目前排程版本 <code>{self.planVersion ?? '尚未套用'}</code></p>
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
