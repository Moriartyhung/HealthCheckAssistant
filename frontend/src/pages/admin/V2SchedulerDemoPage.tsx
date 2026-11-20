import {useCallback, useEffect, useRef, useState} from 'react'
import type {FormEvent} from 'react'
import {CalendarDays, ChartNoAxesGantt, FlaskConical, Play} from 'lucide-react'
import {createSchedulerDemoApi, SchedulerDemoError, strategyLabels} from '../../api/v2SchedulerDemoApi'
import type {
  SchedulerAssignment, SchedulerGroup, SchedulerJob, SchedulerMetrics, SchedulerResult, SchedulerScenario, SchedulerStrategy,
} from '../../api/v2SchedulerDemoApi'
import {v2LocalEnabled} from '../../api/v2ReadonlyApi'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../components/ui/table'
import './v2Readonly.css'
import './v2SchedulerDemo.css'

type Api = ReturnType<typeof createSchedulerDemoApi>
type Catalog = Awaited<ReturnType<Api['catalog']>>
const metrics: {field: keyof SchedulerMetrics; label: string; unit: string}[] = [
  {field:'totalWaitingSec', label:'總等待時間', unit:'秒'},
  {field:'averageWaitingSec', label:'平均等待時間', unit:'秒'},
  {field:'maxWaitingSec', label:'最長等待時間', unit:'秒'},
  {field:'makespanSec', label:'場次完工時間', unit:'秒'},
  {field:'totalTardinessSec', label:'總逾期時間', unit:'秒'},
  {field:'tardyVisits', label:'逾期受檢者', unit:'人'},
]
const validationLabels = {PASSED:'通過', REJECTED:'拒絕', NOT_RUN:'未執行'}
const noScheduleMessages: Record<string, string> = {
  INFEASIBLE: '沒有可行排程，無指派需要驗證。',
  CHECK_FAILED: '此結果未通過 Java 驗證，無可展示的排程時段。',
  SOLVER_ERROR: '求解器執行異常，無可展示的排程時段。',
  TIMEOUT: '求解逾時，無可展示的排程時段。',
  UNKNOWN: '求解器未能判定是否有可行排程。',
}

function validationLabel(result: SchedulerResult) {
  return result.solverStatus === 'INFEASIBLE' ? '不適用' : validationLabels[result.javaValidation]
}

function formatRuntime(seconds: string | null) {
  return seconds === null ? '—' : Number(seconds).toFixed(3)
}

const gapPercent = new Intl.NumberFormat('en-US', {
  style: 'percent', minimumFractionDigits: 2, maximumFractionDigits: 2, useGrouping: false,
})

function ErrorNotice({error}: {error: unknown}) {
  return <p className="v2-error" role="alert">
    {error instanceof SchedulerDemoError ? error.message : '排程操作失敗，請稍後再試。'}
  </p>
}

export default function V2SchedulerDemoPage() {
  const [api, setApi] = useState<Api | null>(null)
  const [error, setError] = useState<unknown>(null)
  const form = useRef<HTMLFormElement>(null)
  const disconnect = useCallback(() => {
    form.current?.reset()
    setApi(null)
    setError(null)
  }, [])
  const expire = useCallback((error: SchedulerDemoError) => {
    setApi(null)
    setError(error)
  }, [])
  useEffect(() => {
    window.addEventListener('pagehide', disconnect)
    return () => window.removeEventListener('pagehide', disconnect)
  }, [disconnect])

  function connect(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    const username = String(fields.get('username') ?? '').trim()
    const password = String(fields.get('password') ?? '')
    if (!username || username.includes(':') || !password) {
      setError(new SchedulerDemoError(400))
      return
    }
    event.currentTarget.reset()
    try {
      setApi(createSchedulerDemoApi(username, password))
      setError(null)
    } catch (error) {
      setError(error)
    }
  }

  return <section className="v2-readonly scheduler-demo">
    <div className="page-intro scheduler-intro">
      <div>
        <h1>V2 排程展示</h1>
        <p>以合成健檢情境求解，查看策略差異與各項檢查的實際排定時段。</p>
      </div>
      <span className="scheduler-demo-badge"><FlaskConical size={17} aria-hidden="true"/>合成資料・未發布</span>
    </div>
    {v2LocalEnabled() ? api ? <SchedulerWorkspace api={api} disconnect={disconnect} expire={expire}/> :
      <Card className="scheduler-card">
        <CardContent>
          <h2>連線至本機排程服務</h2>
          <p className="hint">測試帳密僅保留在此頁記憶體，登出或離開頁面時清除。</p>
          <form className="v2-login" autoComplete="off" onSubmit={connect} ref={form}>
            <label>測試帳號<input name="username" autoComplete="off" required maxLength={64}/></label>
            <label>測試密碼<input name="password" type="password" autoComplete="off" required maxLength={256}/></label>
            <Button type="submit">連線並載入情境</Button>
          </form>
          {error !== null && <ErrorNotice error={error}/>}
        </CardContent>
      </Card> : <p role="alert">請透過本機 Vite 開發服務連線，並關閉 MSW。</p>}
  </section>
}

function SchedulerWorkspace({api, disconnect, expire}: {api: Api; disconnect: () => void; expire: (error: SchedulerDemoError) => void}) {
  const [catalog, setCatalog] = useState<Catalog | null>(null)
  const [catalogError, setCatalogError] = useState<unknown>(null)
  const [reload, setReload] = useState(0)
  const [scenarioId, setScenarioId] = useState('')
  const [strategy, setStrategy] = useState<SchedulerStrategy | ''>('')
  const [job, setJob] = useState<SchedulerJob | null>(null)
  const [jobError, setJobError] = useState<unknown>(null)
  const [running, setRunning] = useState(false)
  const activeJob = useRef<AbortController | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    void api.catalog(controller.signal).then(next => {
      if (controller.signal.aborted) return
      setCatalog(next)
      setScenarioId(next.scenarios[0]?.id ?? '')
      setStrategy(next.strategies[0] ?? '')
    }).catch(error => {
      if (controller.signal.aborted) return
      if (error instanceof SchedulerDemoError && error.status === 401) expire(error)
      else setCatalogError(error)
    })
    return () => controller.abort()
  }, [api, expire, reload])
  useEffect(() => () => activeJob.current?.abort(), [])

  const scenario = catalog?.scenarios.find(item => item.id === scenarioId)
  function clearResult() {
    setJob(null)
    setJobError(null)
  }

  async function run(compare: boolean) {
    if (!scenario || !catalog || !strategy || activeJob.current) return
    const controller = new AbortController()
    activeJob.current = controller
    setRunning(true)
    clearResult()
    try {
      const completed = await api.run(scenario, catalog.strategies, compare ? null : strategy, controller.signal)
      if (!controller.signal.aborted) setJob(completed)
    } catch (error) {
      if (controller.signal.aborted) return
      if (error instanceof SchedulerDemoError && error.status === 401) expire(error)
      else setJobError(error)
    } finally {
      activeJob.current = null
      if (!controller.signal.aborted) setRunning(false)
    }
  }

  return <>
    <Card className="scheduler-card">
      <CardContent>
        <div className="scheduler-section-heading">
          <h2>選擇情境與策略</h2>
          <Button variant="outline" onClick={disconnect}>登出並清除</Button>
        </div>
        {catalogError !== null ? <>
          <ErrorNotice error={catalogError}/>
          <Button variant="outline" onClick={() => {setCatalogError(null); setReload(value => value + 1)}}>重新載入情境</Button>
        </> : catalog === null ? <p role="status">正在載入合成情境與策略…</p> : <>
          {(!catalog.scenarios.length || !catalog.strategies.length) && <p role="status">目前沒有可執行的合成情境或排程策略。</p>}
          <div className="scheduler-selects">
            <label>合成情境<select value={scenarioId} disabled={running || !catalog.scenarios.length} onChange={event => {setScenarioId(event.target.value); clearResult()}}>
              {!catalog.scenarios.length && <option value="">無可用情境</option>}
              {catalog.scenarios.map(item => <option key={item.id} value={item.id}>{item.label}</option>)}
            </select></label>
            <label>排程策略<select value={strategy} disabled={running || !catalog.strategies.length} onChange={event => {setStrategy(event.target.value as SchedulerStrategy); clearResult()}}>
              {!catalog.strategies.length && <option value="">無可用策略</option>}
              {catalog.strategies.map(item => <option key={item} value={item}>{strategyLabels[item]}</option>)}
            </select></label>
          </div>
          {scenario && <div className="scheduler-scenario">
            <CalendarDays size={18} aria-hidden="true"/>
            <strong>{scenario.sessionLabel}</strong>
            <span>{scenario.visitCount} 位受檢者</span>
            <span>排程範圍 {scenario.horizonSec} 秒</span>
          </div>}
          <div className="scheduler-actions">
            <Button disabled={running || !scenario || !strategy} onClick={() => void run(false)}><Play size={16} aria-hidden="true"/>執行策略</Button>
            <Button variant="outline" disabled={running || !scenario || catalog.strategies.length !== Object.keys(strategyLabels).length} onClick={() => void run(true)}>
              <ChartNoAxesGantt size={16} aria-hidden="true"/>比較四種策略
            </Button>
          </div>
        </>}
        {running && <p className="scheduler-status" role="status">正在求解並等待 Java 驗證…</p>}
        {jobError !== null && <ErrorNotice error={jobError}/>}
      </CardContent>
    </Card>
    {scenario && job && <SchedulerJobResult job={job} scenario={scenario}/>}
  </>
}

function acceptedMetrics(result: SchedulerResult) {
  return result.javaValidation === 'PASSED' ? result.metrics : null
}

function SchedulerJobResult({job, scenario}: {job: SchedulerJob; scenario: SchedulerScenario}) {
  const [selection, setSelection] = useState<SchedulerStrategy | undefined>(undefined)
  const selected = job.results.find(result => result.objectiveType === selection) ?? job.results[0]
  if (!selected) return <Card className="scheduler-card"><CardContent><p role="status">求解完成，服務未回傳策略結果。</p></CardContent></Card>

  return <>
    <span className="scheduler-result-status" role="status">求解工作已完成・未發布（{job.publicationStatus}）</span>
    {job.results.length > 1 && <Card className="scheduler-card">
      <CardContent className="scheduler-comparison-content">
        <h2>排程策略比較</h2>
        <Table aria-label="排程策略比較" className="scheduler-comparison">
          <TableHeader><TableRow>
            <TableHead scope="col">策略</TableHead>
            <TableHead scope="col" className="scheduler-status-column">求解狀態</TableHead>
            <TableHead scope="col">Java 驗證</TableHead>
            {metrics.map(metric => <TableHead scope="col" key={metric.field}>{metric.label}（{metric.unit}）</TableHead>)}
            <TableHead scope="col">求解時間（秒）</TableHead><TableHead scope="col">相對差距</TableHead>
          </TableRow></TableHeader>
          <TableBody>{job.results.map(result => <TableRow key={result.objectiveType}>
            <TableCell>
              <Button className="scheduler-strategy-button" variant="outline" aria-pressed={selected.objectiveType === result.objectiveType} onClick={() => setSelection(result.objectiveType)}>
                {strategyLabels[result.objectiveType]}
              </Button>
            </TableCell>
            <TableCell className="scheduler-status-column">
              <span className="scheduler-status-code">{result.solverStatus}</span>
              {result.errorCode && <small>{result.errorCode}</small>}
            </TableCell>
            <TableCell>{validationLabel(result)}</TableCell>
            {metrics.map(metric => <TableCell key={metric.field}>{acceptedMetrics(result)?.[metric.field] ?? '—'}</TableCell>)}
            <TableCell>{formatRuntime(result.runtimeSec)}</TableCell>
            <TableCell className="scheduler-gap">{result.relativeGap === null ? '—' : gapPercent.format(Number(result.relativeGap))}</TableCell>
          </TableRow>)}</TableBody>
        </Table>
      </CardContent>
    </Card>}
    <SchedulerResultDetail key={selected.objectiveType} result={selected} horizon={scenario.horizonSec}/>
  </>
}

function SchedulerResultDetail({result, horizon}: {result: SchedulerResult; horizon: number}) {
  const values = acceptedMetrics(result)
  const details: [string, string | null][] = [
    ['策略代碼', result.objectiveType], ['求解狀態', result.solverStatus], ['目標值', result.objectiveValue],
    ['最佳界限', result.bestBound], ['相對差距', result.relativeGap], ['執行時間（秒）', formatRuntime(result.runtimeSec)],
    ['Java 驗證', validationLabel(result)], ['發布狀態', `未發布（${result.publicationStatus}）`],
    ['輸入雜湊', result.inputHash],
  ]
  if (result.errorCode) details.push(['錯誤代碼', result.errorCode])

  return <>
    <Card className="scheduler-card">
      <CardContent>
        <h2>{strategyLabels[result.objectiveType]}</h2>
        {values && <dl className="scheduler-metrics">{metrics.map(metric => <div key={metric.field}>
          <dt>{metric.label}</dt><dd>{values[metric.field]} <small>{metric.unit}</small></dd>
        </div>)}</dl>}
        <dl className="scheduler-details">{details.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value ?? '—'}</dd></div>)}</dl>
        {result.javaValidation !== 'PASSED' && <p role="status">{noScheduleMessages[result.solverStatus]}</p>}
      </CardContent>
    </Card>
    {values && <>
      <SchedulerTimeline result={result} extent={Math.max(1, Math.min(horizon, values.makespanSec))}/>
      <VisitScheduleDetail visits={result.byVisit}/>
    </>}
  </>
}

function VisitScheduleDetail({visits}: {visits: SchedulerGroup[]}) {
  const [selection, setSelection] = useState(visits[0]?.id ?? '')
  const selected = visits.find(visit => visit.id === selection) ?? visits[0]
  if (!selected) return null
  return <Card className="scheduler-card">
    <CardContent>
      <div className="scheduler-section-heading">
        <h2>受檢者排程明細</h2>
        <label>受檢者<select value={selected.id} onChange={event => setSelection(event.target.value)}>
          {visits.map(visit => <option value={visit.id} key={visit.id}>{visit.label}</option>)}
        </select></label>
      </div>
      <Table aria-label="受檢者排程明細">
        <TableHeader><TableRow>
          {['順序', '檢查', '站點', '開始（秒）', '結束（秒）'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}
        </TableRow></TableHeader>
        <TableBody>{selected.assignments.map(item => <TableRow key={item.taskId}>
          <TableCell>{item.orderNo}</TableCell><TableCell>{item.examCode}</TableCell>
          <TableCell>{item.checkpointId}</TableCell><TableCell>{item.startSec}</TableCell><TableCell>{item.endSec}</TableCell>
        </TableRow>)}</TableBody>
      </Table>
    </CardContent>
  </Card>
}

function lanesFor(assignments: SchedulerAssignment[]) {
  const lanes: SchedulerAssignment[][] = []
  for (const item of [...assignments].sort((a, b) => a.startSec - b.startSec || a.taskId.localeCompare(b.taskId))) {
    const available = lanes.find(lane => lane[lane.length - 1].endSec <= item.startSec)
    if (available) available.push(item)
    else lanes.push([item])
  }
  return lanes
}

function SchedulerTimeline({result, extent}: {result: SchedulerResult; extent: number}) {
  const [view, setView] = useState<'visit' | 'station'>('visit')
  const groups = view === 'visit' ? result.byVisit : result.byStation
  const ticks = Array.from({length:5}, (_, index) => String(Math.round(extent * index / 4)))
  const available = groups.some(group => group.assignments.length > 0)
  return <Card className="scheduler-card">
    <CardContent>
      <div className="scheduler-section-heading">
        <h2>排程時間軸</h2>
        <div className="scheduler-view-switch" role="group" aria-label="時間軸檢視">
          <Button variant="outline" aria-pressed={view === 'visit'} onClick={() => setView('visit')}>依受檢者</Button>
          <Button variant="outline" aria-pressed={view === 'station'} onClick={() => setView('station')}>依站點</Button>
        </div>
      </div>
      {available ? <>
        <p className="hint">從場次起點顯示至最後一項檢查完成。選取色條可查看起訖秒數。</p>
        <div className="scheduler-timeline-scroll" tabIndex={0} role="region" aria-label={view === 'visit' ? '受檢者排程時間軸' : '站點排程時間軸'}>
          <div className="scheduler-timeline">
            <div className="scheduler-timeline-row scheduler-axis" aria-hidden="true">
              <span>{view === 'visit' ? '受檢者' : '站點'}</span>
              <div>{ticks.map((tick, index) => <span key={index} style={{left:`${index * 25}%`}}>{tick}{index === 4 && ' 秒'}</span>)}</div>
            </div>
            {groups.map(group => <TimelineRow group={group} horizon={extent} key={group.id}/>)}
          </div>
        </div>
      </> : <p role="status">此結果沒有可顯示的服務時段。</p>}
    </CardContent>
  </Card>
}

function TimelineRow({group, horizon}: {group: SchedulerGroup; horizon: number}) {
  const [selection, setSelection] = useState<SchedulerAssignment | null>(null)
  return <div className="scheduler-timeline-row">
    <div className="scheduler-row-label">{group.label}</div>
    <div>
      {lanesFor(group.assignments).map((lane, index) => <ul className="scheduler-track" key={index} aria-label={group.label}>
        {lane.map(item => {
          const label = `${item.examCode}，${item.startSec} 到 ${item.endSec} 秒`
          return <li key={item.taskId} aria-label={label} className="scheduler-interval"
            style={{left:`${item.startSec / horizon * 100}%`, width:`${(item.endSec - item.startSec) / horizon * 100}%`}}>
            <button type="button" aria-label={label} title={label} onClick={() => setSelection(item)}>{item.examCode}</button>
          </li>
        })}
      </ul>)}
      {selection && <p className="scheduler-interval-detail" role="status">
        {selection.examCode} · {selection.startSec}–{selection.endSec} 秒 · 受檢者 {selection.visitId} · 站點 {selection.checkpointId} · 順序 {selection.orderNo}
      </p>}
    </div>
  </div>
}
