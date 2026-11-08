import {useMemo, useState} from 'react'
import {useQuery} from '@tanstack/react-query'
import {Link} from 'react-router-dom'
import {listVisitDetails} from '../../../api/v2/visitReadAdapter'
import {canRegisterVisit} from '../../../api/v2/sessionGates'
import {computeProgress} from '../../../api/v2/visitProgress'
import {Button} from '../../../components/ui/button'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../../components/ui/table'
import {VISIT_STATUSES} from '../../../types/v2Visit'
import type {VisitStatus} from '../../../types/v2Visit'
import {visitStatusText} from './labels'
import {ErrorMessage, Pager, SessionLookupNotice, SessionPicker, SessionSummary, usePatients, useSelectedSession} from './shared'
import {useVisitWorkspace, visitKey} from './visitContext'

const PAGE_SIZE = 10

export function VisitListPage() {
  const {repository, basePath, mode} = useVisitWorkspace()
  const {sessions, list, selected, select, paging, requested, lookup} = useSelectedSession()
  const {nameOf} = usePatients()
  const [filter, setFilter] = useState<'' | VisitStatus>('')
  const [search, setSearch] = useState('')
  const [page, setPage] = useState(0)
  const visits = useQuery({
    queryKey: visitKey(mode, 'visits', selected?.sessionId ?? ''), enabled: !!selected,
    queryFn: () => listVisitDetails(repository, selected!),
  })
  const rows = useMemo(() => {
    const keyword = search.trim().toLowerCase()
    return (visits.data ?? []).filter(item => (!filter || item.status === filter)
      && (!keyword || `${item.patientId} ${nameOf(item.patientId) ?? ''}`.toLowerCase().includes(keyword)))
  }, [visits.data, filter, search, nameOf])
  const pages = Math.max(1, Math.ceil(rows.length / PAGE_SIZE))
  const current = Math.min(page, pages - 1)
  const pageRows = rows.slice(current * PAGE_SIZE, current * PAGE_SIZE + PAGE_SIZE)
  const registrable = !!selected && canRegisterVisit(selected)
  return <>
    <div className="page-intro"><span className="eyebrow">{mode === 'demo' ? 'V2 DEMO' : 'V2 VISITS'}</span>
      <h1>{mode === 'demo' ? '場次與受檢者（Demo）' : 'V2 受檢者作業'}</h1>
      <p>選擇場次，查看開場條件與受檢者檢查進度。</p></div>
    {sessions.isPending && <p role="status">正在載入場次…</p>}
    <ErrorMessage error={sessions.error}/>
    {sessions.data && sessions.data.total === 0 && <p role="status">目前沒有可查看的場次。</p>}
    <SessionLookupNotice requested={requested} lookup={lookup}/>
    {(selected || list.length > 0) && <SessionPicker list={list} selected={selected} select={id => {select(id); setPage(0)}} paging={paging}/>}
    {selected && <>
      <SessionSummary session={selected}/>
      <div className="v2-visit-actions">
        {registrable
          ? <Button asChild><Link to={`${basePath}/register?session=${selected.sessionId}`}>登記受檢者</Link></Button>
          : <><Button disabled>登記受檢者</Button><span className="v2-visit-hint">此場次不可登記（DRAFT 或未就緒）。</span></>}
      </div>
      <div className="v2-visit-card">
        <h2>受檢者列表</h2>
        <div className="v2-visit-row">
          <label className="v2-visit-field">搜尋病歷號或姓名
            <input type="search" value={search} onChange={event => {setSearch(event.target.value); setPage(0)}} maxLength={40}/>
          </label>
          <label className="v2-visit-field">依狀態篩選
            <select value={filter} onChange={event => {setFilter(event.target.value as '' | VisitStatus); setPage(0)}}>
              <option value="">全部</option>
              {VISIT_STATUSES.map(status => <option key={status} value={status}>{visitStatusText[status]}</option>)}
            </select>
          </label>
        </div>
        {visits.isFetching && !visits.data && <p role="status">正在載入受檢者…</p>}
        <ErrorMessage error={visits.error}/>
        {visits.data && (pageRows.length
          ? <><Table><caption className="sr-only">受檢者列表</caption>
            <TableHeader><TableRow>{['病歷號', '姓名', '次序', '狀態', '必做進度', '詳情'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
            <TableBody>{pageRows.map(item => {
              const progress = computeProgress(item.tasks)
              return <TableRow key={item.visitId}>
                <TableCell>{item.patientId}</TableCell><TableCell>{nameOf(item.patientId) ?? '未提供'}</TableCell>
                <TableCell>{item.occurrenceNo}</TableCell><TableCell>{visitStatusText[item.status] ?? item.status}</TableCell>
                <TableCell>{progress.requiredCompleted} / {progress.requiredTotal}</TableCell>
                <TableCell><Link to={`${basePath}/visits/${encodeURIComponent(item.visitId)}?session=${item.sessionId}`} aria-label={`查看 ${item.patientId} 的檢查進度`}>查看</Link></TableCell>
              </TableRow>
            })}</TableBody></Table>
            <p className="v2-visit-hint">共 {rows.length} 位，每頁 {PAGE_SIZE} 位。</p>
            <Pager page={current} pages={pages} onChange={setPage}/></>
          : <p role="status">{selected.status === 'DRAFT' ? 'DRAFT 場次沒有受檢者登記。' : '沒有符合條件的受檢者。'}</p>)}
      </div>
    </>}
  </>
}
