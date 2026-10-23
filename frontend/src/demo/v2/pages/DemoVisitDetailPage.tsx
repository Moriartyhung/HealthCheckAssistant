import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {Link, useParams} from 'react-router-dom'
import {canExecute} from '../../../api/v2/sessionGates'
import {computeProgress, pendingRequiredTasks} from '../../../api/v2/visitProgress'
import {Button} from '../../../components/ui/button'
import {Progress} from '../../../components/ui/progress'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../../components/ui/table'
import {demoKey, useDemoRepository} from '../demoContext'
import {executionStatusText, flowRoleText, showTime, taskStatusText, variantText, visitStatusText} from '../labels'
import {ErrorMessage, SessionNotice} from '../shared'

export function DemoVisitDetailPage() {
  const {visitId = ''} = useParams()
  const repository = useDemoRepository()
  const client = useQueryClient()
  const visit = useQuery({queryKey: demoKey('visit', visitId), queryFn: () => repository.getVisit(visitId)})
  const sessionId = visit.data?.sessionId ?? ''
  const sessions = useQuery({queryKey: demoKey('sessions'), queryFn: () => repository.listSessions()})
  const executions = useQuery({queryKey: demoKey('executions', visitId), enabled: !!visit.data, queryFn: () => repository.listExecutions(visitId)})
  const definitions = useQuery({queryKey: demoKey('definitions', sessionId), enabled: !!sessionId, queryFn: () => repository.listExamDefinitions(sessionId)})
  const checkpoints = useQuery({queryKey: demoKey('checkpoints', sessionId), enabled: !!sessionId, queryFn: () => repository.listCheckpoints(sessionId)})
  const offerings = useQuery({queryKey: demoKey('offerings', sessionId), enabled: !!sessionId, queryFn: () => repository.listOfferings(sessionId)})
  const refresh = () => client.invalidateQueries({queryKey: demoKey()})
  const checkIn = useMutation({mutationFn: () => repository.checkIn(visitId), onSuccess: refresh})
  const finish = useMutation({mutationFn: () => repository.finishVisit(visitId), onSuccess: refresh})
  const session = sessions.data?.find(item => item.sessionId === sessionId)
  const data = visit.data
  if (visit.isPending) return <p role="status">正在載入 Demo 受檢者…</p>
  if (!data) return <><ErrorMessage error={visit.error}/><Link to="/demo/v2">返回場次列表</Link></>
  const progress = computeProgress(data.tasks)
  const pending = pendingRequiredTasks(data.tasks)
  const executable = !!session && canExecute(session)
  const roleOf = (examDefId: string) => definitions.data?.find(item => item.examDefId === examDefId)?.flowRole
  const stationOf = (offeringId: string | null) => {
    const offering = offerings.data?.find(item => item.offeringId === offeringId)
    return checkpoints.data?.find(item => item.checkpointId === offering?.checkpointId)?.checkpointName ?? '—'
  }
  const examOf = (taskId: string) => data.tasks.find(item => item.taskId === taskId)?.examName ?? taskId

  return <>
    <div className="page-intro"><span className="eyebrow">V2 DEMO</span><h1>檢查進度：{data.patientName ?? data.patientId}</h1>
      <p>病歷號 {data.patientId} · 登記次序 {data.occurrenceNo} · 場次 {session?.sessionCode ?? data.sessionId}</p></div>
    {session && <SessionNotice session={session}/>}
    <div className="v2-demo-card">
      <p className="v2-demo-status">{visitStatusText[data.status]}</p>
      <dl className="v2-demo-dl">
        <dt>報到時間</dt><dd>{showTime(data.checkedInAt)}</dd>
        <dt>報到序號</dt><dd>{data.arrivalSeq ?? '—'}</dd>
        <dt>行動需求</dt><dd>{data.mobilityProfile ?? '未提供'}</dd>
      </dl>
      <p>必做項目完成 {progress.requiredCompleted} / {progress.requiredTotal}（{progress.percent}%）</p>
      <Progress value={progress.percent} aria-label="必做項目完成比例"/>
      <p className="v2-demo-hint">進度計算方式為前端暫定（必做且未取消的項目），待後端確認。</p>
      <div className="v2-demo-actions">
        {data.status === 'PLANNED' && <Button disabled={!executable || checkIn.isPending} onClick={() => checkIn.mutate()}>報到（模擬）</Button>}
        {data.status === 'CHECKED_IN' && <Button disabled={!executable || pending.length > 0 || finish.isPending} onClick={() => finish.mutate()}>結束受檢（模擬）</Button>}
        <Button asChild variant="outline"><Link to={`/demo/v2/station?session=${data.sessionId}`}>前往站點作業</Link></Button>
      </div>
      {data.status === 'CHECKED_IN' && pending.length > 0 && <p className="v2-demo-hint">必做項目全部完成後才能結束受檢（暫定規則）；系統不會自動結束。</p>}
      <ErrorMessage error={checkIn.error ?? finish.error}/>
    </div>
    {pending.length > 0 && data.status !== 'FINISHED' && <div className="v2-demo-card v2-demo-reminder" role="region" aria-label="尚未完成的必做項目">
      <h2>尚未完成的必做項目（{pending.length}）</h2>
      <ul className="v2-demo-list">{pending.map(item => <li key={item.taskId}>{item.examName} — {taskStatusText[item.status]}</li>)}</ul>
    </div>}
    <div className="v2-demo-card">
      <h2>檢查項目</h2>
      <Table><caption className="sr-only">Demo 檢查項目</caption>
        <TableHeader><TableRow>{['項目', '流程角色', '變體', '必做', '狀態', '完成時間'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
        <TableBody>{data.tasks.map(item => {
          const role = roleOf(item.examDefId)
          return <TableRow key={item.taskId}>
            <TableCell>{item.examName}<small className="v2-demo-code">{item.examCode}</small></TableCell>
            <TableCell>{role ? flowRoleText[role] : '—'}</TableCell><TableCell>{variantText[item.variantCode]}</TableCell>
            <TableCell>{item.required ? '必做' : '選做'}</TableCell><TableCell>{taskStatusText[item.status]}</TableCell>
            <TableCell>{showTime(item.completedAt)}</TableCell>
          </TableRow>
        })}</TableBody></Table>
    </div>
    <div className="v2-demo-card">
      <h2>執行紀錄</h2>
      {executions.data?.length
        ? <Table><caption className="sr-only">Demo 執行紀錄</caption>
          <TableHeader><TableRow>{['項目', '第幾次', '站點', '狀態', '排入', '開始', '結束'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
          <TableBody>{executions.data.map(item => <TableRow key={item.executionId}>
            <TableCell>{examOf(item.taskId)}</TableCell><TableCell>{item.attemptNo}</TableCell><TableCell>{stationOf(item.offeringId)}</TableCell>
            <TableCell>{executionStatusText[item.status]}</TableCell><TableCell>{showTime(item.queuedAt)}</TableCell>
            <TableCell>{showTime(item.startedAt)}</TableCell><TableCell>{showTime(item.endedAt)}</TableCell>
          </TableRow>)}</TableBody></Table>
        : <p role="status">尚無執行紀錄。沒有執行紀錄的項目不顯示開始時間或站點。</p>}
    </div>
    <Link to={`/demo/v2?session=${data.sessionId}`}>返回場次與受檢者</Link>
  </>
}
