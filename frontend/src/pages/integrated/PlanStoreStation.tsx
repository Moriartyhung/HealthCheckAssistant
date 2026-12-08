import {useState} from 'react'
import {useMutation, useQuery} from '@tanstack/react-query'
import {CheckCircle2, History, Play, RotateCcw} from 'lucide-react'
import type {IntegratedAssignment, IntegratedDemoView} from '../../api/v2SchedulerIntegratedDemoApi'
import type {TaskCommandGuard, TaskCommandResult} from '../../api/v2/planStoreApi'
import {V2ApiError} from '../../api/v2/v2Errors'
import {Feedback} from '../../components/Feedback'
import {Button} from '../../components/ui/button'
import {nextByPatient} from './IntegratedInsights'
import {integratedTime, planStoreCommandError, type IntegratedPlanStore} from './integratedRole'

type Action = 'start' | 'complete'
interface Command { row: IntegratedAssignment; action: Action; guard: TaskCommandGuard; key: string }

const newKey = () => crypto.randomUUID()
const executionText: Record<string, string> = {IN_PROGRESS: '進行中', COMPLETED: '已完成'}

/**
 * V2.1 W1: a station's queue operated with P2 (start) and P3 (complete). The guard (revision and plan version) comes from
 * the latest P1; the server decides. Buttons follow the server's rule (only a visit's next planned task can start) so the
 * staff is not offered a command the server would refuse. One command at a time; a network failure offers a resend with the
 * same idempotency key, which the server answers with REPLAYED instead of writing twice.
 */
export function PlanStoreStation({view, planStore, refresh, stationId, highlight}: {
  view: IntegratedDemoView; planStore: IntegratedPlanStore; refresh: () => Promise<void>; stationId: string; highlight?: string
}) {
  const state = planStore.state
  const [message, setMessage] = useState('')
  const [resend, setResend] = useState<Command | null>(null)
  const [records, setRecords] = useState<string | null>(null)
  const active = view.status === 'ACTIVE' && !!state?.active
  const inProgress = new Set(state?.inProgress.map(item => item.taskId) ?? [])
  const owner = new Map(view.patients.flatMap(person => person.exams.map(exam => [exam.taskId, person.patientId] as const)))
  const busyPatients = new Set([...inProgress].map(taskId => owner.get(taskId)))
  const next = nextByPatient(view)
  const rows = view.status === 'ACTIVE' ? view.assignments.filter(row => row.stationId === stationId) : []

  const command = useMutation({
    mutationFn: ({row, action, guard, key}: Command): Promise<TaskCommandResult> => {
      const cmd = {sessionId: planStore.sessionId, taskId: row.taskId, guard, idempotencyKey: key}
      return action === 'start' ? planStore.writer.startTask(cmd) : planStore.writer.completeTask(cmd)
    },
    onMutate: () => {setMessage(''); setResend(null)},
    onSuccess: (result, {row, action}) => setMessage(`${row.patientId} ${row.examName}：${action === 'start' ? '已開始' : '已完成'}`
      + (result.outcome === 'REPLAYED' ? '（這個操作先前已送達，這次沒有重複記錄）' : '')),
    onError: (error, vars) => { if (error instanceof V2ApiError && error.kind === 'NETWORK') setResend(vars) },
    onSettled: () => refresh(),
  })
  const send = (row: IntegratedAssignment, action: Action) => {
    if (command.isPending || !state?.active) return // 防止重複送出
    command.mutate({row, action, key: newKey(), guard: {stateRev: state.revision, planVersion: state.active.version}})
  }
  const executions = useQuery({
    queryKey: ['integrated-p4', records, state?.revision], enabled: !!records,
    queryFn: ({signal}) => planStore.reader.taskExecutions(records!, signal),
  })

  return <section aria-label="V2 站點作業（P2／P3）" className="station-queue space-y-3">
    <div className="flex items-center justify-between gap-3">
      <h3>站點作業（V2 P2／P3）</h3>{rows.length > 0 && <span className="count-chip">{rows.length} 筆</span>}
    </div>
    <p className="hint">{state
      ? `排程版本 ${state.active?.version ?? '尚未套用'} · revision ${state.revision}` + (state.replanPending ? ' · 有檢查進行中，自動重排會等它們完成' : '')
      : '正在讀取排程狀態（P1）…'}</p>
    <Feedback error={planStore.stateError}/>
    {view.status === 'REPLANNING' && <p role="status" className="hint">正在重排，暫停開始／完成；完成後畫面會自動更新。</p>}
    {view.status !== 'ACTIVE' && view.status !== 'REPLANNING' && <p className="hint">排程尚未套用或重排失敗，暫停開始／完成。</p>}
    {active && !stationId && <p className="hint">請先選擇站點。</p>}
    {active && stationId && !rows.length && <p className="hint">所選站點目前沒有待檢安排。</p>}
    {rows.length > 0 && <ul className="exam-list assignment-list planstore-queue">{rows.map(row => {
      const running = inProgress.has(row.taskId)
      const canStart = !running && next.get(row.patientId)?.taskId === row.taskId && !busyPatients.has(row.patientId)
      return <li key={row.taskId} data-selected={row.patientId === highlight || undefined}>
        <div><strong>{row.patientId}</strong> {row.examName}
          <small> · {integratedTime(view.epochAt, row.startSec)}–{integratedTime(view.epochAt, row.endSec)}</small>
          {running && <span className="count-chip">進行中</span>}</div>
        <div className="planstore-actions">
          {running
            ? <Button size="sm" disabled={!active || command.isPending} onClick={() => send(row, 'complete')}>
              <CheckCircle2/>完成</Button>
            : <Button size="sm" variant={canStart ? 'default' : 'outline'} disabled={!active || command.isPending || !canStart}
              title={canStart ? undefined : '尚未輪到這項檢查（伺服器只接受受檢者的下一項）'} onClick={() => send(row, 'start')}>
              <Play/>開始</Button>}
          <Button size="sm" variant="ghost" aria-pressed={records === row.taskId}
            onClick={() => setRecords(records === row.taskId ? null : row.taskId)}><History/>紀錄</Button>
        </div>
        {records === row.taskId && <div className="planstore-records space-y-1" aria-label={`${row.taskId} 執行紀錄`}>
          <Feedback loading={executions.isPending} error={executions.error}/>
          {executions.data && (executions.data.executions.length
            ? <ul>{executions.data.executions.map(item => <li key={`${item.status}-${item.startedSec}`}>
              {executionText[item.status] ?? item.status} · 版本 {item.planVersion ?? '—'} · 開始 {integratedTime(view.epochAt, item.startedSec)}
              {item.completedSec !== null && <> · 完成 {integratedTime(view.epochAt, item.completedSec)}</>}</li>)}</ul>
            : <p className="hint">尚無執行紀錄。</p>)}
        </div>}
      </li>
    })}</ul>}
    {command.isPending && <p role="status">送出中…</p>}
    <Feedback error={planStoreCommandError(command.error)}/>
    {resend && <Button variant="outline" disabled={command.isPending} onClick={() => command.mutate(resend)}>
      <RotateCcw/>重送（{resend.row.patientId} {resend.action === 'start' ? '開始' : '完成'}）</Button>}
    {message && <div className="feedback success" role="status"><CheckCircle2/><span>{message}</span></div>}
  </section>
}
