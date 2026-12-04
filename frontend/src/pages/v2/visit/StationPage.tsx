import {useState} from 'react'
import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {Link} from 'react-router-dom'
import {listVisitDetails, readVisitDetail} from '../../../api/v2/visitReadAdapter'
import {canExecute} from '../../../api/v2/sessionGates'
import {operable} from '../../../api/v2/plannedEndpoints'
import {Button} from '../../../components/ui/button'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../../components/ui/table'
import type {Execution, Task} from '../../../types/v2Visit'
import {taskStatusText, visitStatusText} from './labels'
import {ErrorMessage, PendingNotice, SessionLookupNotice, SessionNotice, SessionPicker, usePatients, useSelectedSession} from './shared'
import {useVisitWorkspace, visitKey} from './visitContext'

type Action = {kind: 'queue'; task: Task; offeringId: string} | {kind: 'start' | 'complete'; task: Task} | {kind: 'abort'; execution: Execution}

export function StationPage() {
  const {repository, basePath, mode} = useVisitWorkspace()
  const client = useQueryClient()
  const {sessions, list, selected, select, paging, requested, lookup: sessionLookup} = useSelectedSession()
  const {nameOf} = usePatients()
  const sessionId = selected?.sessionId ?? ''
  const executable = !!selected && canExecute(selected)
  const [checkpointId, setCheckpointId] = useState('')
  const [input, setInput] = useState('')
  const [visitId, setVisitId] = useState('')
  const [reason, setReason] = useState(mode === 'demo' ? '現場中止（模擬）' : '')
  const checkpoints = useQuery({queryKey: visitKey(mode, 'checkpoints', sessionId), enabled: !!selected, queryFn: () => repository.listCheckpoints(sessionId)})
  const offerings = useQuery({queryKey: visitKey(mode, 'offerings', sessionId), enabled: !!selected, queryFn: () => repository.listOfferings(sessionId)})
  const visits = useQuery({queryKey: visitKey(mode, 'visits', sessionId), enabled: executable, queryFn: () => listVisitDetails(repository, selected!)})
  const visit = useQuery({queryKey: visitKey(mode, 'visit', visitId, sessionId), enabled: !!visitId && !!selected, queryFn: () => readVisitDetail(repository, visitId, selected!)})
  const taskIds = (visit.data?.tasks ?? []).map(task => task.taskId)
  const executions = useQuery({
    // 執行紀錄只有 Demo 草案格式；正式模式的 P4 在三角色工作人員頁查看，這裡不送請求。
    queryKey: visitKey(mode, 'executions', visitId, ...taskIds), enabled: !!visit.data && mode === 'demo',
    queryFn: async () => (await Promise.all(taskIds.map(taskId => repository.listExecutions(taskId)))).flat(),
  })
  // 開始／完成以 taskId 為鍵（P2／P3）。正式 Oracle 場次在這個頁面沒有 P1 guard 來源，所以正式模式的按鈕停用；
  // V2.1 W1 的 P1–P3 操作在三角色工作人員頁（整合展示）。Demo 不需要 guard。
  function send(action: Action): Promise<unknown> {
    switch (action.kind) {
      case 'queue': return repository.queueTask(action.task.taskId, action.offeringId)
      case 'start': return repository.startTask({sessionId, taskId: action.task.taskId, guard: null})
      case 'complete': return repository.completeTask({sessionId, taskId: action.task.taskId, guard: null})
      case 'abort': return repository.abortExecution(action.execution.executionId, reason)
    }
  }
  const act = useMutation({
    mutationFn: send,
    onSuccess: () => client.invalidateQueries({queryKey: visitKey(mode)}),
  })
  const checkpoint = checkpoints.data?.find(item => item.checkpointId === checkpointId)
  const offeringFor = (task: Task) => offerings.data?.find(item => item.checkpointId === checkpointId && item.examDefId === task.examDefId)
  const current = visit.data && visit.data.sessionId === sessionId ? visit.data : undefined
  const stationTasks = current ? current.tasks.filter(task => offeringFor(task)) : []
  const activeOf = (task: Task) => executions.data?.find(item => item.taskId === task.taskId && (item.status === 'QUEUED' || item.status === 'IN_PROGRESS'))
  const arrived = (visits.data ?? []).filter(item => item.status === 'CHECKED_IN')
  const can = {queue: operable(mode, 'queueTask'), start: mode === 'demo', complete: mode === 'demo', abort: operable(mode, 'abortExecution')}
  function lookup(id: string) {setInput(id); setVisitId(id.trim()); act.reset()}
  function run(action: Action) {
    if (act.isPending) return // 防止重複送出
    if (action.kind === 'abort' && !window.confirm('確定要中止這項檢查嗎？')) return
    act.mutate(action)
  }

  return <>
    <div className="page-intro"><span className="eyebrow">{mode === 'demo' ? 'V2 DEMO' : 'V2 VISITS'}</span>
      <h1>{mode === 'demo' ? '站點作業（Demo）' : '站點作業'}</h1>
      <p>選擇站點與受檢者，進行排入、開始、完成或中止檢查。不使用相機，以手動輸入登記編號。</p></div>
    <ErrorMessage error={sessions.error}/>
    <SessionLookupNotice requested={requested} lookup={sessionLookup}/>
    {(selected || list.length > 0) && <SessionPicker list={list} selected={selected} select={id => {select(id); setVisitId(''); setInput(''); setCheckpointId('')}} paging={paging}/>}
    {selected && <SessionNotice session={selected}/>}
    {!executable && selected && <p className="v2-visit-error" role="alert">此場次不可執行檢查（DRAFT、未核可或未開場），站點操作已停用。</p>}
    <PendingNotice keys={['queueTask', 'startTask', 'completeTask', 'abortExecution']} elsewhere={['startTask', 'completeTask']}/>
    <div className="v2-visit-card">
      <div className="v2-visit-row">
        <label className="v2-visit-field">站點
          <select value={checkpointId} onChange={event => {setCheckpointId(event.target.value); act.reset()}} disabled={!executable}>
            <option value="">請選擇站點</option>
            {(checkpoints.data ?? []).map(item => <option key={item.checkpointId} value={item.checkpointId}>{item.checkpointName}（{item.locationName ?? '位置未提供'}）</option>)}
          </select>
        </label>
        <form className="v2-visit-field v2-visit-inline" onSubmit={event => {event.preventDefault(); lookup(input)}}>
          <label>受檢者登記編號<input value={input} onChange={event => setInput(event.target.value)} placeholder={mode === 'demo' ? '例：DEMO-V1' : '登記編號'} disabled={!executable} maxLength={32}/></label>
          <Button type="submit" variant="outline" disabled={!executable || !input.trim()}>查詢</Button>
        </form>
      </div>
      <ErrorMessage error={checkpoints.error ?? visits.error}/>
      {executable && arrived.length > 0 && <p className="v2-visit-hint">已報到：{arrived.map(item =>
        <button type="button" className="v2-visit-chip" key={item.visitId} onClick={() => lookup(item.visitId)}>{item.visitId} {nameOf(item.patientId) ?? item.patientId}</button>)}</p>}
      <label className="v2-visit-field">中止原因<input value={reason} onChange={event => setReason(event.target.value)} maxLength={100} disabled={!executable}/></label>
      {executable && !reason.trim() && <p className="v2-visit-hint">填寫中止原因後才能按「中止」。</p>}
    </div>
    {executable && visitId && <div className="v2-visit-card">
      {visit.isPending && <p role="status">正在查詢…</p>}
      <ErrorMessage error={visit.error}/>
      {visit.data && !current && <p role="alert" className="v2-visit-error">此登記不屬於目前選擇的場次。</p>}
      {current && <>
        <h2>{nameOf(current.patientId) ?? current.patientId}（{current.visitId}）— {visitStatusText[current.status] ?? current.status}</h2>
        {current.status !== 'CHECKED_IN' && <p className="v2-visit-hint">受檢者需先報到才能排入站點。<Link to={`${basePath}/visits/${encodeURIComponent(current.visitId)}?session=${sessionId}`}>前往檢查進度</Link></p>}
        {!checkpoint ? <p role="status">請先選擇站點。</p> : !stationTasks.length ? <p role="status">此受檢者在「{checkpoint.checkpointName}」沒有需要做的項目。</p> :
          <Table><caption className="sr-only">本站可執行的檢查項目</caption>
            <TableHeader><TableRow>{['項目', '狀態', '操作'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
            <TableBody>{stationTasks.map(task => {
              const active = activeOf(task)
              const offering = offeringFor(task)!
              return <TableRow key={task.taskId}>
                <TableCell>{task.examName}</TableCell><TableCell>{taskStatusText[task.status] ?? task.status}</TableCell>
                <TableCell><div className="v2-visit-actions">
                  {task.status === 'PENDING' && <Button size="sm" disabled={!can.queue || act.isPending || current.status !== 'CHECKED_IN'} onClick={() => run({kind: 'queue', task, offeringId: offering.offeringId})}>排入此站</Button>}
                  {active?.status === 'QUEUED' && <Button size="sm" disabled={!can.start || act.isPending} onClick={() => run({kind: 'start', task})}>開始檢查</Button>}
                  {active?.status === 'IN_PROGRESS' && <Button size="sm" disabled={!can.complete || act.isPending} onClick={() => run({kind: 'complete', task})}>完成檢查</Button>}
                  {active && <Button size="sm" variant="outline" disabled={!can.abort || act.isPending || !reason.trim()} onClick={() => run({kind: 'abort', execution: active})}>中止</Button>}
                  {task.status === 'COMPLETED' && <span>已完成</span>}
                </div></TableCell>
              </TableRow>
            })}</TableBody></Table>}
        {act.isPending && <p role="status">送出中，請稍候…</p>}
        <p className="v2-visit-hint">站點順序限制（首站服務先做、末站服務最後、同一人同時只在一站）與「中止後回到待檢查」{mode === 'demo' ? '是 Demo 暫定規則' : '由伺服器決定'}，尚未獲後端核定。</p>
        <ErrorMessage error={act.error}/>
      </>}
    </div>}
  </>
}
