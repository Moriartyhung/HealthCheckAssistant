import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {Link, useParams, useSearchParams} from 'react-router-dom'
import {readVisitDetail} from '../../../api/v2/visitReadAdapter'
import {canExecute} from '../../../api/v2/sessionGates'
import {operable} from '../../../api/v2/plannedEndpoints'
import {computeProgress, pendingRequiredTasks} from '../../../api/v2/visitProgress'
import {Button} from '../../../components/ui/button'
import {Progress} from '../../../components/ui/progress'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../../components/ui/table'
import type {Task} from '../../../types/v2Visit'
import {executionStatusText, flowRoleText, showTime, taskStatusText, variantText, visitStatusText} from './labels'
import {ErrorMessage, PendingNotice, SessionNotice, usePatients, useSimSuffix} from './shared'
import {useVisitWorkspace, visitKey} from './visitContext'

export function VisitDetailPage() {
  const {visitId = ''} = useParams()
  const {repository, basePath, mode} = useVisitWorkspace()
  const [params] = useSearchParams()
  const requestedSession = params.get('session') ?? ''
  const sim = useSimSuffix()
  const client = useQueryClient()
  const {nameOf} = usePatients()
  const visit = useQuery({queryKey: visitKey(mode, 'visit', visitId, requestedSession), queryFn: async () => readVisitDetail(repository, visitId, requestedSession ? await repository.getSession(requestedSession) : undefined)})
  const sessionId = visit.data?.sessionId ?? ''
  const sessionQuery = useQuery({queryKey: visitKey(mode, 'session', sessionId), enabled: !!sessionId, queryFn: () => repository.getSession(sessionId)})
  const taskIds = (visit.data?.tasks ?? []).map(task => task.taskId)
  const executions = useQuery({
    // 執行紀錄只有 Demo 草案格式；正式模式的 P4 在三角色工作人員頁查看，這裡不送請求。
    queryKey: visitKey(mode, 'executions', visitId, ...taskIds), enabled: !!visit.data && mode === 'demo',
    queryFn: async () => (await Promise.all(taskIds.map(taskId => repository.listExecutions(taskId)))).flat(),
  })
  const definitions = useQuery({queryKey: visitKey(mode, 'definitions', sessionId), enabled: !!sessionId, queryFn: () => repository.listExamDefinitions(sessionId)})
  const checkpoints = useQuery({queryKey: visitKey(mode, 'checkpoints', sessionId), enabled: !!sessionId, queryFn: () => repository.listCheckpoints(sessionId)})
  const offerings = useQuery({queryKey: visitKey(mode, 'offerings', sessionId), enabled: !!sessionId, queryFn: () => repository.listOfferings(sessionId)})
  const refresh = () => client.invalidateQueries({queryKey: visitKey(mode)})
  const checkIn = useMutation({mutationFn: () => repository.checkIn(visitId), onSuccess: refresh})
  const finish = useMutation({mutationFn: () => repository.finishVisit(visitId), onSuccess: refresh})
  const session = sessionQuery.data?.sessionId === sessionId ? sessionQuery.data : undefined
  const data = visit.data
  if (visit.isPending) return <p role="status">正在載入受檢者…</p>
  if (!data) return <><ErrorMessage error={visit.error}/><Link to={basePath}>返回場次列表</Link></>
  const progress = computeProgress(data.tasks)
  const pending = pendingRequiredTasks(data.tasks)
  const executable = !!session && canExecute(session)
  const busy = checkIn.isPending || finish.isPending
  const roleOf = (examDefId: string) => definitions.data?.find(item => item.examDefId === examDefId)?.flowRole
  const stationOf = (offeringId: string | null) => {
    const offering = offerings.data?.find(item => item.offeringId === offeringId)
    return checkpoints.data?.find(item => item.checkpointId === offering?.checkpointId)?.checkpointName ?? '—'
  }
  const examOf = (taskId: string) => data.tasks.find(item => item.taskId === taskId)?.examName ?? taskId
  const name = nameOf(data.patientId)
  const section = (title: string, tasks: Task[]) => <div className="v2-visit-card">
    <h2>{title}（{tasks.length}）</h2>
    {tasks.length ? <Table><caption className="sr-only">{title}</caption>
      <TableHeader><TableRow>{['項目', '流程角色', '變體', '狀態', '完成時間'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
      <TableBody>{tasks.map(item => {
        const role = roleOf(item.examDefId)
        return <TableRow key={item.taskId}>
          <TableCell>{item.examName}<small className="v2-visit-code">{item.examCode}</small></TableCell>
          <TableCell>{role ? flowRoleText[role] ?? role : '—'}</TableCell><TableCell>{variantText[item.variantCode] ?? item.variantCode}</TableCell>
          <TableCell>{taskStatusText[item.status] ?? item.status}</TableCell><TableCell>{showTime(item.completedAt)}</TableCell>
        </TableRow>
      })}</TableBody></Table> : <p role="status">沒有{title}。</p>}
  </div>

  return <>
    <div className="page-intro"><span className="eyebrow">{mode === 'demo' ? 'V2 DEMO' : 'V2 VISITS'}</span><h1>檢查進度：{name ?? data.patientId}</h1>
      <p>病歷號 {data.patientId} · 登記次序 {data.occurrenceNo} · 場次 {session?.sessionCode ?? data.sessionId}</p></div>
    {session && <SessionNotice session={session}/>}
    <ErrorMessage error={sessionQuery.error}/>
    <div className="v2-visit-card">
      <p className="v2-visit-status">{visitStatusText[data.status] ?? data.status}</p>
      <dl className="v2-visit-dl">
        <dt>報到時間</dt><dd>{showTime(data.checkedInAt)}</dd>
        <dt>報到序號</dt><dd>{data.arrivalSeq ?? '—'}</dd>
        <dt>行動需求</dt><dd>{data.mobilityProfile ?? '未提供'}</dd>
      </dl>
      <p>必做項目完成 {progress.requiredCompleted} / {progress.requiredTotal}（{progress.percent}%）</p>
      <Progress value={progress.percent} aria-label="必做項目完成比例"/>
      <p className="v2-visit-hint">進度計算方式為前端暫定（必做且未取消的項目），待後端確認。</p>
      <div className="v2-visit-actions">
        {data.status === 'PLANNED' && <Button disabled={!operable(mode, 'checkIn') || !executable || busy} onClick={() => checkIn.mutate()}>報到{sim}</Button>}
        {data.status === 'CHECKED_IN' && <Button disabled={!operable(mode, 'finishVisit') || !executable || pending.length > 0 || busy} onClick={() => finish.mutate()}>結束受檢{sim}</Button>}
        <Button asChild variant="outline"><Link to={`${basePath}/station?session=${data.sessionId}`}>前往站點作業</Link></Button>
      </div>
      {data.status === 'CHECKED_IN' && pending.length > 0 && <p className="v2-visit-hint">必做項目全部完成後才能結束受檢（暫定規則）；系統不會自動結束。</p>}
      <PendingNotice keys={['checkIn', 'finishVisit']}/>
      <ErrorMessage error={checkIn.error ?? finish.error}/>
    </div>
    {pending.length > 0 && data.status !== 'FINISHED' && <div className="v2-visit-card v2-visit-reminder" role="region" aria-label="尚未完成的必做項目">
      <h2>尚未完成的必做項目（{pending.length}）</h2>
      <ul className="v2-visit-list">{pending.map(item => <li key={item.taskId}>{item.examName} — {taskStatusText[item.status] ?? item.status}</li>)}</ul>
    </div>}
    {section('必做項目', data.tasks.filter(task => task.required))}
    {section('選做項目', data.tasks.filter(task => !task.required))}
    <div className="v2-visit-card">
      <h2>執行紀錄</h2>
      <ErrorMessage error={executions.error}/>
      {executions.data?.length
        ? <Table><caption className="sr-only">執行紀錄</caption>
          <TableHeader><TableRow>{['項目', '第幾次', '站點', '狀態', '排入', '開始', '結束'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
          <TableBody>{executions.data.map(item => <TableRow key={item.executionId}>
            <TableCell>{examOf(item.taskId)}</TableCell><TableCell>{item.attemptNo}</TableCell><TableCell>{stationOf(item.offeringId)}</TableCell>
            <TableCell>{executionStatusText[item.status] ?? item.status}</TableCell><TableCell>{showTime(item.queuedAt)}</TableCell>
            <TableCell>{showTime(item.startedAt)}</TableCell><TableCell>{showTime(item.endedAt)}</TableCell>
          </TableRow>)}</TableBody></Table>
        : executions.data && <p role="status">尚無執行紀錄。沒有執行紀錄的項目不顯示開始時間或站點。</p>}
      {mode !== 'demo' && <p className="hint">正式模式的執行紀錄（P4）在三角色工作人員頁查看；這裡不送請求。</p>}
    </div>
    <Link to={`${basePath}?session=${data.sessionId}`}>返回場次與受檢者</Link>
  </>
}
