import {useEffect, useState} from 'react'
import {QueryClient, QueryClientProvider, useQuery} from '@tanstack/react-query'
import {createV2SessionReader} from '../../api/v2SessionApi'
import type {SessionStatus} from '../../api/v2SessionApi'
import {v2LocalEnabled, V2ReadError} from '../../api/v2ReadonlyApi'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {Table, TableHeader, TableBody, TableRow, TableHead, TableCell} from '../../components/ui/table'
import './v2Readonly.css'
import './v2Sessions.css'

type Reader = ReturnType<typeof createV2SessionReader>
const show = (value: string | null) => value === null || value === '' ? '未提供' : value
const statusText = (status: string) => ({DRAFT:'DRAFT — 尚未開場',OPEN:'OPEN — 已開場',CLOSED:'CLOSED — 已結束',ARCHIVED:'ARCHIVED — 已封存'}[status] ?? status)
const reasons: Record<string,string> = {
  RULESET_NOT_APPROVED:'規則版本尚未核可',SESSION_NOT_LIVE:'場次不是現行模式',SESSION_NOT_DRAFT:'場次不在準備狀態',
  SESSION_DATE_MISSING:'開始日期與時間未提供',SESSION_END_MISSING:'結束時間未提供',SESSION_TIME_RANGE_INVALID:'起訖時間不合法',
  START_POLICY_UNCONFIRMED:'開始時間政策尚未確認',SESSION_START_POLICY_MISMATCH:'開始時間不符合規則',TIME_POLICY_INVALID:'時間或時區政策不合法',
  CALENDAR_UNPUBLISHED:'營運日曆尚未發布',CAPACITY_UNCONFIRMED:'站點容量尚未確認',CAPACITY_NOT_FULLY_EVALUATED:'站點容量尚未完整評估',
  DEMAND_UNCONFIRMED:'檢查服務需求尚未確認',NOT_EVALUATED:'營運守衛尚未完整評估',WRITE_AUTH_UNAVAILABLE:'該操作的寫入授權尚不可用',
  CSRF_FLOW_UNAVAILABLE:'寫入CSRF流程尚不可用',DEMAND_SOURCE_UNRESOLVED:'檢查需求來源尚未釐清',WRITER_ISOLATION_UNAVAILABLE:'資料寫入責任尚未隔離',
  STATION_AUTH_UNAVAILABLE:'實際站點授權尚未具備',TOKEN_POLICY_UNAPPROVED:'叫號憑證政策尚未核可',SOLVER_NOT_IMPLEMENTED:'排程求解尚未實作（V2.1）',
}
const features: Record<string,string> = {OPEN:'開場',REGISTER_VISIT:'正式受檢者登記',EXECUTE:'檢查執行',SCHEDULE:'排程',SAVE_DRAFT:'準備容器寫入'}
function SafeError({error}: {error: unknown}) {
  const safe=error instanceof V2ReadError ? error : new V2ReadError(500)
  return <p role="alert" className="v2-error">{safe.status===404 ? '找不到此場次，請重新查詢列表。' : safe.message}</p>
}
export function V2SessionsPage() {
  const [username,setUsername]=useState(''), [password,setPassword]=useState('')
  const [reader,setReader]=useState<Reader|null>(null), [error,setError]=useState<unknown>(null)
  function disconnect() {setReader(null);setUsername('');setPassword('');setError(null)}
  function expire() {setReader(null);setUsername('');setPassword('');setError(new V2ReadError(401))}
  useEffect(()=>{window.addEventListener('pagehide',disconnect);return()=>window.removeEventListener('pagehide',disconnect)},[])
  function login(event: React.FormEvent) {
    event.preventDefault()
    try {setReader(createV2SessionReader(username,password));setError(null)} catch {setError(new V2ReadError(403))}
    setUsername('');setPassword('')
  }
  return <section className="v2-readonly v2-sessions">
    <div className="page-intro"><span className="eyebrow">V2 SESSION READ ONLY</span><h1>V2 場次查閱</h1><p>場次列表、詳情與開場條件評估；本頁所有請求僅為 GET。</p></div>
    <p className="v2-notice">本機開發測試專用。帳密僅留在本頁記憶體，離開、登出或重新整理即清除；與規則查閱頁不共用身分。</p>
    <p className="v2-warning">LIVE 僅是資料模式，不代表已正式營運；DRAFT 是尚未啟用的準備容器。本頁不提供新增、編輯、刪除、開場或排程。</p>
    {!v2LocalEnabled() ? <p role="alert">僅限本機 Vite 開發且關閉 MSW；正式建置不提供測試認證。</p> : reader ? <PrivateWorkspace reader={reader} disconnect={disconnect} expire={expire}/> :
      <Card><CardContent><form className="v2-login" autoComplete="off" onSubmit={login}>
        <label>測試帳號<input value={username} onChange={e=>setUsername(e.target.value)} autoComplete="off" required maxLength={64}/></label>
        <label>測試密碼<input type="password" value={password} onChange={e=>setPassword(e.target.value)} autoComplete="off" required maxLength={256}/></label>
        <Button type="submit">連線並查詢場次</Button>
      </form>{error!==null && <SafeError error={error}/>}</CardContent></Card>}
  </section>
}
function PrivateWorkspace({reader,disconnect,expire}: {reader:Reader;disconnect:()=>void;expire:()=>void}) {
  const [client]=useState(()=>new QueryClient({defaultOptions:{queries:{retry:false,refetchOnWindowFocus:false,refetchOnReconnect:false,gcTime:0}}}))
  useEffect(()=>()=>{void client.cancelQueries();client.clear()},[client])
  return <QueryClientProvider client={client}><SessionWorkspace reader={reader} disconnect={disconnect} expire={expire}/></QueryClientProvider>
}
function SessionWorkspace({reader,disconnect,expire}: {reader:Reader;disconnect:()=>void;expire:()=>void}) {
  const [status,setStatus]=useState<SessionStatus>('DRAFT'), [page,setPage]=useState(0), [search,setSearch]=useState(''), [selected,setSelected]=useState('')
  const list=useQuery({queryKey:['session-list',status,page],queryFn:({signal})=>reader.list(status,page,signal)})
  const detail=useQuery({queryKey:['session-detail',selected],enabled:!!selected,queryFn:({signal})=>reader.detail(selected,signal)})
  const readiness=useQuery({queryKey:['session-readiness',selected],enabled:!!selected,queryFn:({signal})=>reader.readiness(selected,signal)})
  useEffect(()=>{if ([list.error,detail.error,readiness.error].some(e=>e instanceof V2ReadError && e.status===401)) expire()},[list.error,detail.error,readiness.error,expire])
  function refresh() {void list.refetch();if(selected){void detail.refetch();void readiness.refetch()}}
  const rows=(list.isError ? [] : list.data?.items ?? []).filter(row=>`${row.sessionCode} ${row.versionCode}`.toLowerCase().includes(search.trim().toLowerCase()))
  const item=detail.isError ? undefined : detail.data, ready=readiness.isError ? undefined : readiness.data
  const draft=item?.status==='DRAFT' || ready?.rulesetStatus!=='APPROVED'
  const mismatch=!!item && !!ready && (item.stateRev!==ready.stateRev || item.rowVersion!==ready.rowVersion || item.activeCalRev!==ready.activeCalRev)
  const capability=(value:boolean)=>draft || mismatch || !value ? '尚未就緒' : 'API 回報就緒（本頁不執行操作）'
  return <>
    <div className="v2-controls"><label>場次狀態<select value={status} onChange={e=>{setStatus(e.target.value as SessionStatus);setPage(0);setSelected('')}}>
      <option value="DRAFT">DRAFT — 草稿預覽</option><option value="">全部授權可見場次</option><option value="OPEN">OPEN — 已開場</option><option value="CLOSED">CLOSED — 已結束</option><option value="ARCHIVED">ARCHIVED — 已封存</option>
    </select></label><label>搜尋本頁代碼或規則版本<input type="search" value={search} onChange={e=>setSearch(e.target.value)}/></label>
    <Button variant="outline" onClick={refresh}>重新查詢</Button><Button variant="outline" onClick={disconnect}>登出並清除</Button></div>
    {list.isPending && <p role="status">正在載入場次…</p>}{list.error && <SafeError error={list.error}/>}
    {list.data && !list.isError && <Card><CardContent><h2>場次列表</h2><p>總計 {list.data.total} 筆；第 {page+1} 頁，顯示 {rows.length} 筆。搜尋只作用於本頁。</p>
      <Table><caption className="sr-only">健檢場次列表</caption><TableHeader><TableRow>{['場次代碼','狀態','規則版本','模式','開始時間','結束時間','詳情'].map(label=><TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader><TableBody>
        {rows.map(row=><TableRow key={row.sessionId}><TableCell>{row.sessionCode}</TableCell><TableCell>{statusText(row.status)}</TableCell><TableCell>{row.versionCode}</TableCell><TableCell>{row.mode}</TableCell><TableCell>{show(row.startsAt)}</TableCell><TableCell>{show(row.endsAt)}</TableCell><TableCell><Button variant="outline" aria-label={`查看 ${row.sessionCode}`} onClick={()=>setSelected(row.sessionId)}>查看</Button></TableCell></TableRow>)}
      </TableBody></Table>{!rows.length && <p role="status">沒有符合條件的場次。</p>}
      <div className="v2-controls"><Button variant="outline" disabled={page===0 || list.isFetching} onClick={()=>{setPage(page-1);setSelected('')}}>上一頁</Button><Button variant="outline" disabled={(page+1)*20>=list.data.total || list.isFetching} onClick={()=>{setPage(page+1);setSelected('')}}>下一頁</Button></div>
    </CardContent></Card>}
    {selected && <Card><CardContent>
      {(detail.isPending || readiness.isPending) && <p role="status">正在載入詳情與 readiness…</p>}
      {(detail.error || readiness.error) && <SafeError error={detail.error || readiness.error}/>}
      {item && <><h2>場次詳情：{item.sessionCode}</h2><p className="v2-status">{statusText(item.status)}</p>
        <dl><dt>場次識別碼</dt><dd>{item.sessionId}</dd><dt>規則版本</dt><dd>{item.versionCode}</dd><dt>資料模式</dt><dd>{item.mode}</dd><dt>開始時間</dt><dd>{show(item.startsAt)}</dd><dt>結束時間</dt><dd>{show(item.endsAt)}</dd><dt>時區</dt><dd>{show(item.timezoneRegion)}</dd><dt>生效日曆修訂</dt><dd>{show(item.activeCalRev)}</dd><dt>狀態／資料修訂</dt><dd>{item.stateRev} / {item.rowVersion}</dd></dl></>}
      {item && ready && <><h2>Readiness 開場條件評估</h2><p>規則狀態：{ready.rulesetStatus} · 評估時間：{show(ready.evaluatedAt)}</p>
        <p className="v2-warning">{ready.assessmentStatus==='PARTIALLY_EVALUATED' ? '僅完成部分評估，不能視為正式營運核准。' : `評估狀態：${ready.assessmentStatus}；不代表正式營運核准。`}</p>
        {mismatch && <p role="alert">詳情與評估的修訂不同，請重新查詢；目前不得視為就緒。</p>}
        <p>開場條件：{capability(ready.canOpen)}</p><p>正式登記條件：{capability(ready.canRegisterVisit)}</p><p>檢查執行條件：{capability(ready.canExecute)}</p><p>排程條件：{capability(ready.schedulingReady)}</p>
        <h3>尚未具備的條件</h3>{ready.blockers.length ? <ul>{ready.blockers.map((b,index)=><li key={`${b.code}-${b.feature}-${index}`}>{reasons[b.code] ?? `未識別條件：${b.code}`} — {features[b.feature] ?? b.feature}<small>（{b.code}／{b.severity}）</small></li>)}</ul> : <p>API 未列出阻擋項；不代表已完成全部營運驗證。</p>}
        <p>容量、營業結束時間與完整移動矩陣以已確認資料為準，本頁不補值。</p>
        <PreparationReportPanel key={selected} reader={reader} sessionId={selected} expire={expire}/>
      </>}
    </CardContent></Card>}
  </>
}

const checkStatusText: Record<string,string> = {PASS:'通過',BLOCKED:'未通過',UNKNOWN:'無法判斷',NOT_EVALUATED:'尚未評估'}
/** 02F-1 準備缺件診斷：按需查詢（不自動呼叫），只呈現，不自行彙總成「可以開場」。 */
function PreparationReportPanel({reader,sessionId,expire}: {reader:Reader;sessionId:string;expire:()=>void}) {
  const [requested,setRequested]=useState(false)
  const report=useQuery({queryKey:['session-preparation',sessionId],enabled:requested,queryFn:({signal})=>reader.preparationReport(sessionId,signal)})
  useEffect(()=>{if (report.error instanceof V2ReadError && report.error.status===401) expire()},[report.error,expire])
  return <div className="v2-preparation">
    <h3>準備缺件診斷（Preparation Report）</h3>
    {!requested ? <Button variant="outline" onClick={()=>setRequested(true)}>查看缺件診斷</Button>
      : <Button variant="outline" disabled={report.isFetching} onClick={()=>void report.refetch()}>重新診斷</Button>}
    {report.isFetching && <p role="status">正在取得準備缺件診斷…</p>}
    {report.error && <SafeError error={report.error}/>}
    {report.data && !report.isError && <>
      <p>評估時間：{show(report.data.evaluatedAt)} · 評估狀態：{report.data.assessmentStatus} · 規則版本 {report.data.versionCode}（修訂 {show(report.data.rulesetRowVersion)}）</p>
      <p className="v2-warning">診斷只列出這次已檢查的項目，不代表完整營運核准；未通過或無法判斷的項目都不得視為可以開場。</p>
      {report.data.checks.length ? <Table><caption className="sr-only">準備缺件診斷</caption>
        <TableHeader><TableRow>{['功能','檢查','欄位','結果','原因代碼','依據'].map(label=><TableHead scope="col" key={label}>{label}</TableHead>)}</TableRow></TableHeader>
        <TableBody>{report.data.checks.map((c,index)=><TableRow key={`${c.code}-${c.feature}-${index}`}>
          <TableCell>{features[c.feature] ?? (c.feature==='PREPARATION' ? '準備資料' : `尚待確認：${c.feature}`)}</TableCell>
          <TableCell>{reasons[c.code] ?? c.code}</TableCell><TableCell>{c.field}</TableCell>
          <TableCell><span className={`v2-check v2-check-${checkStatusText[c.status] ? c.status.toLowerCase() : 'unknown'}`}>{checkStatusText[c.status] ?? `尚待確認（${c.status}）`}</span></TableCell>
          <TableCell>{c.reasonCode}</TableCell><TableCell>{show(c.sourceRef)}</TableCell>
        </TableRow>)}</TableBody></Table> : <p role="status">API 沒有列出任何檢查項目；不代表已完成全部營運驗證。</p>}
    </>}
  </div>
}
