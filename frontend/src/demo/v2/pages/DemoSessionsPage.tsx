import {useState} from 'react'
import {useQuery} from '@tanstack/react-query'
import {Link} from 'react-router-dom'
import {canRegisterVisit} from '../../../api/v2/sessionGates'
import {computeProgress} from '../../../api/v2/visitProgress'
import {Button} from '../../../components/ui/button'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../../components/ui/table'
import type {VisitStatus} from '../../../types/v2Visit'
import {demoKey, useDemoRepository} from '../demoContext'
import {visitStatusText} from '../labels'
import {ErrorMessage, SessionPicker, SessionSummary, useSelectedSession} from '../shared'

export function DemoSessionsPage() {
  const repository = useDemoRepository()
  const {sessions, list, selected, select} = useSelectedSession()
  const [filter, setFilter] = useState<'' | VisitStatus>('')
  const visits = useQuery({
    queryKey: demoKey('visits', selected?.sessionId ?? ''), enabled: !!selected,
    queryFn: () => repository.listVisits(selected!.sessionId),
  })
  const rows = (visits.data ?? []).filter(item => !filter || item.status === filter)
  const registrable = !!selected && canRegisterVisit(selected)
  return <>
    <div className="page-intro"><span className="eyebrow">V2 DEMO</span><h1>場次與受檢者（Demo）</h1>
      <p>選擇虛構場次，查看開場條件與受檢者檢查進度。</p></div>
    {sessions.isPending && <p role="status">正在載入 Demo 場次…</p>}
    <ErrorMessage error={sessions.error}/>
    {selected && <>
      <SessionPicker list={list} selected={selected} select={select}/>
      <SessionSummary session={selected}/>
      <div className="v2-demo-actions">
        {registrable
          ? <Button asChild><Link to={`/demo/v2/register?session=${selected.sessionId}`}>登記受檢者</Link></Button>
          : <><Button disabled>登記受檢者</Button><span className="v2-demo-hint">此場次不可登記（DRAFT 或未就緒）。</span></>}
      </div>
      <div className="v2-demo-card">
        <h2>受檢者列表</h2>
        <label className="v2-demo-field">依狀態篩選
          <select value={filter} onChange={event => setFilter(event.target.value as '' | VisitStatus)}>
            <option value="">全部</option>
            {(Object.keys(visitStatusText) as VisitStatus[]).map(status => <option key={status} value={status}>{visitStatusText[status]}</option>)}
          </select>
        </label>
        <ErrorMessage error={visits.error}/>
        {visits.data && (rows.length
          ? <Table><caption className="sr-only">Demo 受檢者列表</caption>
            <TableHeader><TableRow>{['病歷號', '姓名', '次序', '狀態', '必做進度', '詳情'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
            <TableBody>{rows.map(item => {
              const progress = computeProgress(item.tasks)
              return <TableRow key={item.visitId}>
                <TableCell>{item.patientId}</TableCell><TableCell>{item.patientName ?? '未提供'}</TableCell>
                <TableCell>{item.occurrenceNo}</TableCell><TableCell>{visitStatusText[item.status]}</TableCell>
                <TableCell>{progress.requiredCompleted} / {progress.requiredTotal}</TableCell>
                <TableCell><Link to={`/demo/v2/visits/${item.visitId}?session=${item.sessionId}`} aria-label={`查看 ${item.patientId} 的檢查進度`}>查看</Link></TableCell>
              </TableRow>
            })}</TableBody></Table>
          : <p role="status">{selected.status === 'DRAFT' ? 'DRAFT 場次沒有受檢者登記。' : '沒有符合條件的受檢者。'}</p>)}
      </div>
    </>}
  </>
}
