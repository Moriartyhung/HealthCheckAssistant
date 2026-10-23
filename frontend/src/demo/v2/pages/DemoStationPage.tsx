import {useState} from 'react'
import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {Link} from 'react-router-dom'
import {canExecute} from '../../../api/v2/sessionGates'
import {Button} from '../../../components/ui/button'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../../components/ui/table'
import type {Execution, Task} from '../../../types/v2Visit'
import {demoKey, useDemoRepository} from '../demoContext'
import {taskStatusText, visitStatusText} from '../labels'
import {ErrorMessage, SessionNotice, SessionPicker, useSelectedSession} from '../shared'

type Action = {kind: 'queue'; task: Task; offeringId: string} | {kind: 'start' | 'complete'; execution: Execution} | {kind: 'abort'; execution: Execution}

export function DemoStationPage() {
  const repository = useDemoRepository()
  const client = useQueryClient()
  const {list, selected, select} = useSelectedSession()
  const sessionId = selected?.sessionId ?? ''
  const executable = !!selected && canExecute(selected)
  const [checkpointId, setCheckpointId] = useState('')
  const [input, setInput] = useState('')
  const [visitId, setVisitId] = useState('')
  const [reason, setReason] = useState('現場中止（模擬）')
  const checkpoints = useQuery({queryKey: demoKey('checkpoints', sessionId), enabled: !!selected, queryFn: () => repository.listCheckpoints(sessionId)})
  const offerings = useQuery({queryKey: demoKey('offerings', sessionId), enabled: !!selected, queryFn: () => repository.listOfferings(sessionId)})
  const visits = useQuery({queryKey: demoKey('visits', sessionId), enabled: !!selected, queryFn: () => repository.listVisits(sessionId)})
  const visit = useQuery({queryKey: demoKey('visit', visitId), enabled: !!visitId, queryFn: () => repository.getVisit(visitId)})
  const executions = useQuery({queryKey: demoKey('executions', visitId), enabled: !!visit.data, queryFn: () => repository.listExecutions(visitId)})
  const act = useMutation({
    mutationFn: (action: Action) => action.kind === 'queue' ? repository.queueTask(action.task.taskId, action.offeringId)
      : action.kind === 'start' ? repository.startExecution(action.execution.executionId)
      : action.kind === 'complete' ? repository.completeExecution(action.execution.executionId)
      : repository.abortExecution(action.execution.executionId, reason),
    onSuccess: () => client.invalidateQueries({queryKey: demoKey()}),
  })
  const checkpoint = checkpoints.data?.find(item => item.checkpointId === checkpointId)
  const offeringFor = (task: Task) => offerings.data?.find(item => item.checkpointId === checkpointId && item.examDefId === task.examDefId)
  const current = visit.data && visit.data.sessionId === sessionId ? visit.data : undefined
  const stationTasks = current ? current.tasks.filter(task => offeringFor(task)) : []
  const activeOf = (task: Task) => executions.data?.find(item => item.taskId === task.taskId && (item.status === 'QUEUED' || item.status === 'IN_PROGRESS'))
  const arrived = (visits.data ?? []).filter(item => item.status === 'CHECKED_IN')
  function lookup(id: string) {setInput(id); setVisitId(id.trim()); act.reset()}

  return <>
    <div className="page-intro"><span className="eyebrow">V2 DEMO</span><h1>站點作業（Demo）</h1>
      <p>選擇站點與受檢者，模擬排入、開始、完成或中止檢查。不使用相機，以手動輸入登記編號。</p></div>
    {selected && <>
      <SessionPicker list={list} selected={selected} select={id => {select(id); setVisitId(''); setInput(''); setCheckpointId('')}}/>
      <SessionNotice session={selected}/>
    </>}
    {!executable && selected && <p className="v2-demo-error" role="alert">此場次不可執行檢查（DRAFT、未核可或未開場），站點操作已停用。</p>}
    <div className="v2-demo-card">
      <div className="v2-demo-row">
        <label className="v2-demo-field">站點
          <select value={checkpointId} onChange={event => {setCheckpointId(event.target.value); act.reset()}} disabled={!executable}>
            <option value="">請選擇站點</option>
            {(checkpoints.data ?? []).map(item => <option key={item.checkpointId} value={item.checkpointId}>{item.checkpointName}（{item.locationName ?? '位置未提供'}）</option>)}
          </select>
        </label>
        <form className="v2-demo-field" onSubmit={event => {event.preventDefault(); lookup(input)}}>
          <label>受檢者登記編號<input value={input} onChange={event => setInput(event.target.value)} placeholder="例：DEMO-V1" disabled={!executable} maxLength={32}/></label>
          <Button type="submit" variant="outline" disabled={!executable || !input.trim()}>查詢</Button>
        </form>
      </div>
      {executable && arrived.length > 0 && <p className="v2-demo-hint">已報到：{arrived.map(item =>
        <button type="button" className="v2-demo-chip" key={item.visitId} onClick={() => lookup(item.visitId)}>{item.visitId} {item.patientName ?? item.patientId}</button>)}</p>}
      <label className="v2-demo-field">中止原因<input value={reason} onChange={event => setReason(event.target.value)} maxLength={100} disabled={!executable}/></label>
    </div>
    {executable && visitId && <div className="v2-demo-card">
      {visit.isPending && <p role="status">正在查詢…</p>}
      <ErrorMessage error={visit.error}/>
      {visit.data && !current && <p role="alert" className="v2-demo-error">此登記不屬於目前選擇的場次。</p>}
      {current && <>
        <h2>{current.patientName ?? current.patientId}（{current.visitId}）— {visitStatusText[current.status]}</h2>
        {current.status !== 'CHECKED_IN' && <p className="v2-demo-hint">受檢者需先報到才能排入站點。<Link to={`/demo/v2/visits/${current.visitId}?session=${sessionId}`}>前往檢查進度</Link></p>}
        {!checkpoint ? <p role="status">請先選擇站點。</p> : !stationTasks.length ? <p role="status">此受檢者在「{checkpoint.checkpointName}」沒有需要做的項目。</p> :
          <Table><caption className="sr-only">本站可執行的檢查項目</caption>
            <TableHeader><TableRow>{['項目', '狀態', '操作'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
            <TableBody>{stationTasks.map(task => {
              const active = activeOf(task)
              const offering = offeringFor(task)!
              return <TableRow key={task.taskId}>
                <TableCell>{task.examName}</TableCell><TableCell>{taskStatusText[task.status]}</TableCell>
                <TableCell><div className="v2-demo-actions">
                  {task.status === 'PENDING' && <Button size="sm" disabled={act.isPending || current.status !== 'CHECKED_IN'} onClick={() => act.mutate({kind: 'queue', task, offeringId: offering.offeringId})}>排入此站</Button>}
                  {active?.status === 'QUEUED' && <Button size="sm" disabled={act.isPending} onClick={() => act.mutate({kind: 'start', execution: active})}>開始檢查</Button>}
                  {active?.status === 'IN_PROGRESS' && <Button size="sm" disabled={act.isPending} onClick={() => act.mutate({kind: 'complete', execution: active})}>完成檢查</Button>}
                  {active && <Button size="sm" variant="outline" disabled={act.isPending} onClick={() => act.mutate({kind: 'abort', execution: active})}>中止</Button>}
                  {task.status === 'COMPLETED' && <span>已完成</span>}
                </div></TableCell>
              </TableRow>
            })}</TableBody></Table>}
        <p className="v2-demo-hint">站點順序限制（首站服務先做、末站服務最後、同一人同時只在一站）為暫定規則；中止後項目回到「待檢查」也是暫定，尚未獲後端核定。</p>
        <ErrorMessage error={act.error}/>
      </>}
    </div>}
  </>
}
