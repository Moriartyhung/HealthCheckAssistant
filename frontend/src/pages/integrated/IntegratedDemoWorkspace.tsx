import {useEffect, useState} from 'react'
import type {FormEvent} from 'react'
import {QueryClient, QueryClientProvider, useMutation, useQuery} from '@tanstack/react-query'
import {NavLink, Navigate, Route, Routes} from 'react-router-dom'
import {createSchedulerDemoApi, SchedulerDemoError} from '../../api/v2SchedulerDemoApi'
import {integratedDemoEnabled, integratedDemoPath} from '../../config/integratedDemoMode'
import type {IntegratedAssignment, IntegratedDemoApi, IntegratedDemoStatus, IntegratedDemoView} from '../../api/v2SchedulerIntegratedDemoApi'
import type {CheckResponse} from '../../types/api'
import {Feedback} from '../../components/Feedback'
import {ProgressSummary} from '../../components/ProgressSummary'
import {QrScannerInput} from '../../components/QrScanner'
import {Button} from '../../components/ui/button'
import {Card, CardContent, CardHeader, CardTitle} from '../../components/ui/card'
import {Input} from '../../components/ui/input'

const statusLabel: Record<IntegratedDemoStatus, string> = {
  NEW:'待產生初始排程',
  INITIAL_RUNNING:'正在產生初始排程',
  INITIAL_FAILED:'初始排程失敗',
  INITIAL_READY:'初始排程已驗算，等待套用',
  ACTIVE:'展示排程已套用',
  REPLANNING:'正在重排，暫停下一站指引。',
  REPLAN_FAILED:'重排失敗，暫停下一站指引。',
  COMPLETE:'所有展示檢查已完成',
}
const clock = new Intl.DateTimeFormat('zh-TW', {
  timeZone:'Asia/Taipei', hour:'2-digit', minute:'2-digit', second:'2-digit', hourCycle:'h23',
})
const demoKey = ['integrated-scheduler-demo'] as const

function time(epochAt: string, seconds: number) {
  return clock.format(Date.parse(epochAt) + seconds * 1_000)
}

export default function IntegratedDemoWorkspace() {
  const [connection, setConnection] = useState<{api: IntegratedDemoApi; queryClient: QueryClient} | null>(null)
  const [error, setError] = useState<Error | null>(null)
  useEffect(() => {
    const disconnect = () => setConnection(null)
    window.addEventListener('pagehide', disconnect)
    return () => window.removeEventListener('pagehide', disconnect)
  }, [])

  function connect(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const account = String(fields.get('account') ?? '').trim()
    const password = String(fields.get('password') ?? '')
    event.currentTarget.reset()
    if (!account || account.includes(':') || !password) {
      setError(new Error('請輸入本機展示帳號與密碼。'))
      return
    }
    try {
      const api = createSchedulerDemoApi(account, password).integrated
      setConnection({api, queryClient:new QueryClient({defaultOptions:{queries:{retry:false, gcTime:0}}})})
      setError(null)
    } catch (failure) {
      setError(failure instanceof Error ? failure : new Error('無法連線至本機展示服務。'))
    }
  }

  if (!integratedDemoEnabled()) {
    return <Feedback error={new Error('本機整合展示未啟用。')}/>
  }

  return <section aria-label="三角色排程展示" className="space-y-5">
    <div className="page-intro">
      <h1>三角色健檢與排程展示</h1>
      <p>本機合成場次 · SYNTHETIC / NOT_PUBLISHED</p>
    </div>
    {connection ? <QueryClientProvider client={connection.queryClient}>
      <ConnectedWorkspace api={connection.api} disconnect={() => setConnection(null)}/>
    </QueryClientProvider> : <Card><CardContent className="space-y-3">
      <h2>連線至本機合成展示</h2>
      <form autoComplete="off" onSubmit={connect} className="space-y-3">
        <label className="block">測試帳號<Input name="account" autoComplete="off" maxLength={64} required/></label>
        <label className="block">測試密碼<Input name="password" type="password" autoComplete="off" required/></label>
        <Button>連線至展示服務</Button>
      </form>
      <Feedback error={error}/>
    </CardContent></Card>}
  </section>
}

function ConnectedWorkspace({api, disconnect}: {api: IntegratedDemoApi; disconnect: () => void}) {
  const query = useQuery({queryKey:demoKey, queryFn:({signal}) => api.view(signal), refetchInterval:1_000})
  const refresh = async () => { await query.refetch() }
  const view = query.isError ? undefined : query.data

  return <>
    <div className="flex flex-wrap items-center gap-4">
      <nav aria-label="展示角色" className="flex flex-wrap gap-4">
        <NavLink to={integratedDemoPath + '/admin'} className="underline">管理後台</NavLink>
        <NavLink to={integratedDemoPath + '/patient'} className="underline">受檢者</NavLink>
        <NavLink to={integratedDemoPath + '/staff'} className="underline">工作人員</NavLink>
      </nav>
      <Button variant="outline" onClick={disconnect}>斷開展示連線</Button>
    </div>
    <Feedback error={query.error} loading={query.isPending} retry={() => void refresh()}/>
    {view && <>
      <section aria-label="共同進度">
        <Card><CardHeader><CardTitle>{view.patientName} ({view.patientId})</CardTitle></CardHeader>
          <CardContent className="space-y-2">
            <ProgressSummary completed={view.completedCount} total={view.totalCount}/>
            <p role="status">{statusLabel[view.status]} {view.errorCode && <code>{view.errorCode}</code>}</p>
            <p>目前排程版本 <code>{view.planVersion ?? '尚未套用'}</code></p>
            <p className="hint">{view.dataClass} / {view.publicationStatus}</p>
          </CardContent></Card>
      </section>
      <Routes>
        <Route index element={<Navigate to={integratedDemoPath + '/admin'} replace/>}/>
        <Route path="admin" element={<AdminWorkflow api={api} view={view} refresh={refresh}/>}/>
        <Route path="patient" element={<PatientWorkflow view={view}/>}/>
        <Route path="staff" element={<StaffWorkflow api={api} view={view} refresh={refresh}/>}/>
        <Route path="*" element={<Navigate to={integratedDemoPath + '/admin'} replace/>}/>
      </Routes>
    </>}
  </>
}

type WorkflowProps = {api: IntegratedDemoApi; view: IntegratedDemoView; refresh: () => Promise<void>}
type PlanCommand = 'initial' | 'apply' | 'retry'

function AdminWorkflow({api, view, refresh}: WorkflowProps) {
  const plan = useMutation({
    mutationFn: (command: PlanCommand) => {
      const signal = AbortSignal.timeout(15_000)
      if (command === 'apply') {
        if (!view.candidateVersion) throw new SchedulerDemoError(409, 'STALE_PLAN')
        return api.apply(view.candidateVersion, signal)
      }
      if (command === 'retry') return api.retry(signal)
      return api.initial(signal)
    },
    onSettled: refresh,
  })
  return <Card><CardHeader><CardTitle>管理後台 · 展示排程</CardTitle></CardHeader>
    <CardContent className="space-y-4">
      {(view.status === 'NEW' || view.status === 'INITIAL_FAILED') &&
        <Button disabled={plan.isPending} onClick={() => plan.mutate('initial')}>產生初始排程</Button>}
      {view.status === 'INITIAL_READY' && view.candidateVersion && <>
        <p>Java 驗算 {view.javaValidation} · Solver {view.solverStatus}</p>
        <AssignmentList assignments={view.candidate} epochAt={view.epochAt}/>
        <Button disabled={plan.isPending} onClick={() => plan.mutate('apply')}>套用於本次展示</Button>
      </>}
      {view.status === 'REPLAN_FAILED' &&
        <Button disabled={plan.isPending} onClick={() => plan.mutate('retry')}>重試重排</Button>}
      {view.status === 'ACTIVE' && <>
        <h3>已套用的安排</h3>
        <AssignmentList assignments={view.assignments} epochAt={view.epochAt}/>
      </>}
      <Feedback error={commandError(plan.error)}/>
      <CompletedList view={view}/>
    </CardContent></Card>
}

function PatientWorkflow({view}: {view: IntegratedDemoView}) {
  const next = view.status === 'ACTIVE' ? view.assignments[0] : undefined
  return <section aria-label="下一站"><Card><CardHeader><CardTitle>受檢者 · 下一站</CardTitle></CardHeader>
    <CardContent className="space-y-3">
      {next ? <>
        <h3>{next.stationName} ({next.stationId})</h3>
        <p>{next.examName}</p>
        <p>預計檢查時間 {time(view.epochAt, next.startSec)}–{time(view.epochAt, next.endSec)}</p>
      </> : <p>{view.status === 'COMPLETE' ? '沒有剩餘檢查。' : '目前無下一站安排。'}</p>}
      <CompletedList view={view}/>
    </CardContent></Card></section>
}

function StaffWorkflow({api, view, refresh}: WorkflowProps) {
  const [patientId, setPatientId] = useState(view.patientId)
  const [stationId, setStationId] = useState('')
  const [confirmation, setConfirmation] = useState<{result: CheckResponse; version: string} | null>(null)
  const [message, setMessage] = useState('')
  const check = useMutation({
    mutationFn: (version: string) => api.check(patientId.trim(), stationId.trim(), version, AbortSignal.timeout(15_000)),
    onSuccess: (result, version) => setConfirmation({result, version}),
    onError: () => { void refresh() },
  })
  const complete = useMutation({
    mutationFn: (code: string) => api.complete(code, AbortSignal.timeout(15_000)),
    onSuccess: result => { setConfirmation(null); setMessage(result.message) },
    onSettled: refresh,
  })
  const active = view.status === 'ACTIVE' && view.planVersion !== null
  const busy = check.isPending || complete.isPending
  const current = active && confirmation?.version === view.planVersion ? confirmation.result : null
  const stationAssignments = active ? view.assignments.filter(item => item.stationId === stationId.trim()) : []

  function clearMessages() {
    setConfirmation(null)
    setMessage('')
    check.reset()
    complete.reset()
  }
  function updatePatient(value: string) {
    setPatientId(value.toUpperCase())
    clearMessages()
  }
  function updateStation(value: string) {
    setStationId(value.toUpperCase())
    clearMessages()
  }
  function submitCheck(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!active || !view.planVersion || busy) return
    clearMessages()
    check.mutate(view.planVersion)
  }

  return <Card><CardHeader><CardTitle>工作人員 · 站點作業</CardTitle></CardHeader>
    <CardContent className="space-y-4">
      <form onSubmit={submitCheck} className="space-y-3">
        <label className="block">受檢者代碼<Input value={patientId} onChange={event => updatePatient(event.target.value)}
          disabled={busy} required maxLength={12}/></label>
        <QrScannerInput label="受檢者" disabled={busy} onScan={updatePatient}/>
        <label className="block">站點代碼<Input value={stationId} onChange={event => updateStation(event.target.value)}
          list="integrated-demo-stations" disabled={busy} required maxLength={12}/></label>
        <datalist id="integrated-demo-stations">{view.stations.map(station =>
          <option key={station.id} value={station.id}>{station.name}</option>)}</datalist>
        <QrScannerInput label="站點" disabled={busy} onScan={updateStation}/>
        <Button disabled={!active || busy || !patientId.trim() || !stationId.trim()}>判斷是否可進行檢查</Button>
      </form>
      <section aria-label="站點安排">
        <h3>站點安排</h3>
        {stationAssignments.length ? <AssignmentList assignments={stationAssignments} epochAt={view.epochAt}/>
          : <p>所選站點目前沒有可顯示的安排。</p>}
      </section>
      <Feedback error={commandError(check.error || complete.error)}/>
      {current && <p role="status">{current.message}</p>}
      {current?.allowed && current.code1 && <Button disabled={busy}
        onClick={() => { if (current.code1) complete.mutate(current.code1) }}>確認完成</Button>}
      {message && <p role="status">{message}</p>}
    </CardContent></Card>
}

function AssignmentList({assignments, epochAt}: {assignments: IntegratedAssignment[]; epochAt: string}) {
  return <ul className="exam-list">{assignments.map(item =>
    <li key={item.taskId}><div><strong>{item.examName}</strong>
      <p>{item.stationName} ({item.stationId}) · {time(epochAt, item.startSec)}–{time(epochAt, item.endSec)}</p>
    </div></li>
  )}</ul>
}

function CompletedList({view}: {view: IntegratedDemoView}) {
  if (!view.completed.length) return null
  return <section><h3>已完成檢查</h3><ul className="exam-list">{view.completed.map(row =>
    <li key={row.assignment.taskId}>{row.assignment.examName} · {time(view.epochAt, row.completedSec)}</li>
  )}</ul></section>
}

function commandError(error: Error | null) {
  if (!(error instanceof SchedulerDemoError)) return error
  if (error.code === 'STALE_PLAN') return new Error('展示排程版本已變更，請重新判斷。')
  if (error.code === 'CODE_ALREADY_USED') return new Error('確認碼已使用。')
  return error
}
