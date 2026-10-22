import { useEffect, useRef, useState } from 'react'
import { collections, createV2Reader, v2LocalEnabled, V2ReadError } from '../../api/v2ReadonlyApi'
import type { Collection, V2Row, V2Ruleset, V2Status } from '../../api/v2ReadonlyApi'
import { Button } from '../../components/ui/button'
import { Card, CardContent } from '../../components/ui/card'
import { Table, TableHeader, TableBody, TableRow, TableHead, TableCell } from '../../components/ui/table'
import './v2Readonly.css'

const labels: Record<Collection, string> = {'exam-definitions':'檢查項目', checkpoints:'Checkpoint', locations:'地點與樓層', offerings:'Offering 對應', 'exam-rules':'檢查規則', 'travel-times':'移動時間提示'}
const fields: Record<Collection, [string,string][]> = {
  'exam-definitions': [['examCode','代碼'],['examName','名稱'],['kind','類型'],['flowRole','流程角色'],['fastingMode','空腹條件'],['minFastSec','最短空腹（秒）']],
  checkpoints: [['checkpointCode','原始編號'],['checkpointName','站點名稱'],['locationLabel','地點／樓層'],['sourceLine','來源行號']],
  locations: [['locationCode','代碼'],['locationName','地點'],['buildingName','建築'],['floorLabel','樓層']],
  offerings: [['examLabel','檢查類別'],['checkpointLabel','實際站點'],['sourceMinutes','老師預估（分鐘）'],['durationSec','預估（秒）'],['resourceDemand','資源需求（非站點容量）']],
  'exam-rules': [['ruleCode','規則代碼'],['ruleType','規則類型'],['strength','強制／建議'],['fromExamLabel','起始檢查'],['toExamLabel','目標檢查'],['appliesVariant','適用變體'],['fromAnchor','起點基準'],['toAnchor','終點基準'],['minLagSec','最小間隔（秒）'],['maxLagSec','最大間隔（秒）'],['localTime','時間偏好'],['penalty','偏好權重']],
  'travel-times': [['travelCode','提示代碼'],['recordKind','資料性質'],['fromLocationLabel','起點'],['toLocationLabel','終點'],['minSec','最短（秒）'],['maxSec','最長（秒）'],['mobilityProfile','移動條件']],
}
const translations: Record<string,string> = {EXAM:'檢查', SERVICE:'服務', FIRST:'第一關', LAST:'最後一關', NORMAL:'一般', UNKNOWN:'未提供', HARD:'強制', SOFT:'建議', HINT:'提示（非完整路徑）', EDGE:'已定義路徑', ABDOMEN:'腹部', ANY:'所有變體', START:'開始', END:'完成', NONE:'無', PRECEDENCE:'先後順序', LOCAL_END_PREF:'完成時間偏好', PRIORITY_PREF:'優先順序偏好'}
const text = (value: unknown): string => value === null || value === undefined || value === '' ? '未提供' : translations[String(value)] ?? String(value)
type Bundle = {detail: V2Ruleset; rows: Record<Collection,V2Row[]>}
export function V2ReadonlyPage() {
  const enabled = v2LocalEnabled()
  const [username,setUsername] = useState(''), [password,setPassword] = useState('')
  const reader = useRef<ReturnType<typeof createV2Reader> | null>(null)
  const active = useRef<AbortController | null>(null)
  const [connected,setConnected] = useState(false), [busy,setBusy] = useState(false)
  const [status,setStatus] = useState<V2Status>('APPROVED'), [version,setVersion] = useState('')
  const [versions,setVersions] = useState<V2Ruleset[]>([]), [bundle,setBundle] = useState<Bundle | null>(null)
  const [error,setError] = useState<V2ReadError | null>(null), [loaded,setLoaded] = useState(false)
  const [tab,setTab] = useState<Collection>('exam-definitions'), [search,setSearch] = useState(''), [category,setCategory] = useState('')
  useEffect(() => {
    window.addEventListener('pagehide',disconnect)
    return () => { window.removeEventListener('pagehide',disconnect); active.current?.abort(); reader.current = null }
  }, [])
  function disconnect() {
    active.current?.abort(); reader.current = null; setConnected(false); setBusy(false)
    setUsername(''); setPassword(''); setBundle(null); setVersions([]); setVersion(''); setLoaded(false); setError(null)
    setSearch(''); setCategory('')
  }
  async function load(selectedStatus: V2Status, selectedVersion?: string) {
    const session = reader.current
    if (!session) return
    active.current?.abort()
    const controller = new AbortController(); active.current = controller
    setBusy(true); setError(null); setBundle(null); setLoaded(false); setVersions([]); setVersion('')
    try {
      const list = await session.list(selectedStatus,controller.signal)
      if (controller.signal.aborted) return
      setConnected(true); setVersions(list.items)
      const next = list.items.find(item => item.versionCode === selectedVersion)?.versionCode ?? list.items[0]?.versionCode ?? ''
      setVersion(next)
      if (next) {
        const [detail,...sets] = await Promise.all([session.detail(next,controller.signal), ...collections.map(kind => session.collection(next,kind,controller.signal))])
        if (controller.signal.aborted) return
        if (detail.status !== selectedStatus || sets.some(set => set.rulesetStatus !== selectedStatus)) throw new V2ReadError(500)
        setBundle({detail, rows: Object.fromEntries(collections.map((key,index) => [key,sets[index].items])) as Record<Collection,V2Row[]>})
      }
      setLoaded(true)
    } catch (failure) {
      if (controller.signal.aborted) return
      const safe = failure instanceof V2ReadError ? failure : new V2ReadError(500)
      if (safe.status === 401) disconnect()
      setError(safe)
    } finally { if (!controller.signal.aborted) setBusy(false) }
  }
  function login(event: React.FormEvent) {
    event.preventDefault()
    try { reader.current = createV2Reader(username,password); setUsername(''); setPassword(''); void load(status) }
    catch { setUsername(''); setPassword(''); setError(new V2ReadError(403)) }
  }
  function decorate(row: V2Row): V2Row {
    const lookup = (kind: Collection, id: unknown, idKey: string, nameKey: string) => bundle?.rows[kind].find(item => item[idKey] === id)?.[nameKey]
    const location = row.location as V2Row | null | undefined
    return {...row,
      locationLabel: location ? `${text(location.locationName)}／${text(location.floorLabel)}` : null,
      examLabel: lookup('exam-definitions',row.examDefId,'examDefId','examName') ?? row.examCode,
      checkpointLabel: lookup('checkpoints',row.checkpointId,'checkpointId','checkpointName') ?? row.checkpointCode,
      fromExamLabel: lookup('exam-definitions',row.fromExamId,'examDefId','examName'),
      toExamLabel: lookup('exam-definitions',row.toExamId,'examDefId','examName'),
      fromLocationLabel: lookup('locations',row.fromLocationId,'locationId','locationName'),
      toLocationLabel: lookup('locations',row.toLocationId,'locationId','locationName'),
    }
  }
  const rows = (bundle?.rows[tab] ?? []).map(decorate)
  const categoryKey = tab === 'exam-definitions' ? 'kind' : tab === 'exam-rules' ? 'strength' : tab === 'travel-times' ? 'recordKind' : tab === 'checkpoints' ? 'locationLabel' : tab === 'offerings' ? 'examLabel' : 'floorLabel'
  const categories = [...new Set(rows.map(row => text(row[categoryKey])))]
  const filtered = rows.filter(row => (!category || text(row[categoryKey]) === category) && fields[tab].some(([key]) => text(row[key]).toLocaleLowerCase().includes(search.trim().toLocaleLowerCase())))
  return <section className="v2-readonly">
    <div className="page-intro"><span className="eyebrow">V2 READ ONLY</span><h1>V2 規則查閱</h1><p>查閱版本與老師定義資料；本頁不提供修改、發布或排程。</p></div>
    <div className="v2-notice">本機開發測試專用。帳密僅保留在本頁記憶體，離開、登出或重新整理即清除。</div>
    {!enabled ? <p role="alert">本頁僅允許本機 Vite 開發模式，且需關閉 MSW 模擬資料；正式建置不提供測試認證。</p> : <>
      {!connected && <Card><CardContent><form onSubmit={login} className="v2-login" autoComplete="off">
        <label>測試帳號<input autoComplete="off" value={username} onChange={event=>setUsername(event.target.value)} required maxLength={64}/></label>
        <label>測試密碼<input type="password" autoComplete="off" value={password} onChange={event=>setPassword(event.target.value)} required maxLength={256}/></label>
        <Button type="submit" disabled={busy}>{busy ? '正在驗證…' : '連線並查詢'}</Button>
      </form></CardContent></Card>}
      <div className="v2-controls"><label>版本狀態<select value={status} disabled={busy} onChange={event=>{const next=event.target.value as V2Status; setStatus(next); void load(next)}}>
        <option value="APPROVED">APPROVED — 已核可</option><option value="DRAFT">DRAFT — 草稿預覽</option><option value="RETIRED">RETIRED — 已退役</option><option value="ARCHIVE">ARCHIVE — 歷史封存</option>
      </select></label>
      {connected && <><label>規則版本<select value={version} disabled={busy || !versions.length} onChange={event=>void load(status,event.target.value)}>{!versions.length && <option value="">無版本</option>}{versions.map(item=><option key={item.versionCode} value={item.versionCode}>{item.versionCode}</option>)}</select></label>
      <Button variant="outline" disabled={busy} onClick={()=>void load(status,version)}>重新查詢</Button><Button variant="outline" onClick={disconnect}>登出並清除</Button></>}
      </div>
      {busy && <p role="status">正在載入 V2 資料…</p>}
      {error && <div role="alert" className="v2-error">{error.message}{error.requestId && <small>診斷編號：{error.requestId}</small>}{reader.current && <Button variant="outline" onClick={()=>void load(status,version)}>重試查詢</Button>}</div>}
      {loaded && !bundle && <p role="status">此狀態沒有規則版本。若有預覽權限，可明確選擇 DRAFT；不會自動回退草稿。</p>}
      {bundle && <>
        <Card><CardContent><h2>版本 {bundle.detail.versionCode}</h2><strong className="v2-status">{bundle.detail.status}</strong>
          {bundle.detail.status !== 'APPROVED' && <p className="v2-warning" role="note">{bundle.detail.status} 未發布資料僅供預覽，不可視為正式可排程。</p>}
          <p>可排程：{bundle.detail.status === 'APPROVED' && bundle.detail.schedulingReady === true ? 'API 回報就緒（本頁不執行排程）' : '尚未就緒'} · 可營運：{bundle.detail.status === 'APPROVED' && bundle.detail.operationallyUsable === true ? 'API 回報可用' : '尚未就緒'}</p>
          <p>開始時間：{text(bundle.detail.defaultStartLocal)} · 容量與營業結束時間：未提供</p>
          <details><summary>規則來源與原文</summary><p>{text(bundle.detail.sourceRef)}</p><pre>{text(bundle.detail.rulesText)}</pre></details>
        </CardContent></Card>
        <div className="v2-sections" aria-label="資料分類">{collections.map(kind=><button key={kind} type="button" aria-pressed={tab===kind} onClick={()=>{setTab(kind);setSearch('');setCategory('')}}>{labels[kind]} <span>{bundle.rows[kind].length}</span></button>)}</div>
        <Card><CardContent><h2>{labels[tab]}</h2>
          {tab==='travel-times' && <p className="v2-warning">老師提供的是移動提示，尚非完整站點對站點矩陣。未提供的起點、終點與路徑不補值。</p>}
          {tab==='offerings' && <p>同類編號站點為擇一；預估時間保留老師分鐘數。資源需求不代表站點容量。</p>}
          <div className="v2-controls"><label>搜尋資料<input type="search" value={search} onChange={event=>setSearch(event.target.value)} placeholder="輸入名稱、代碼或規則"/></label><label>分類篩選<select value={category} onChange={event=>setCategory(event.target.value)}><option value="">全部分類</option>{categories.map(item=><option key={item}>{item}</option>)}</select></label><span role="status">顯示 {filtered.length} / {rows.length} 筆</span></div>
          <Table><caption className="sr-only">{labels[tab]}資料表</caption><TableHeader><TableRow>{fields[tab].map(([key,label])=><TableHead key={key} scope="col">{label}</TableHead>)}</TableRow></TableHeader><TableBody>{filtered.map((row,index)=><TableRow key={index}>{fields[tab].map(([key])=><TableCell key={key}>{text(row[key])}</TableCell>)}</TableRow>)}</TableBody></Table>
          {!filtered.length && <p role="status">{rows.length ? '沒有符合搜尋或篩選的資料。' : '此分類沒有資料。'}</p>}
        </CardContent></Card>
      </>}
    </>}
  </section>
}
