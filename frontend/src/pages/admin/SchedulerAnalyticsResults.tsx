import {useId, useState} from 'react'
import type {KeyboardEvent, ReactNode} from 'react'
import {CalendarDays, ChartNoAxesGantt, Clock3, Download, Scale} from 'lucide-react'
import type {AnalyticsMetric, AnalyticsMetrics, AnalyticsReport, AnalyticsStrategy,
  AnalyticsValidation} from '../../api/v2SchedulerAnalyticsApi'
import {analyticsStrategies} from '../../api/v2SchedulerAnalyticsApi'
import {strategyLabels} from '../../api/v2SchedulerDemoApi'
import type {SchedulerStrategy} from '../../api/v2SchedulerDemoApi'
import {Button} from '../../components/ui/button'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../components/ui/table'
import {SchedulerAnalyticsGantt} from './SchedulerAnalyticsGantt'
import {analyticsTimeLabel, formatAnalyticsTime} from './schedulerAnalyticsTime'
import type {AnalyticsTimeUnit} from './schedulerAnalyticsTime'
import {analyticsSvgProvenance, downloadAnalyticsSvg, escapeAnalyticsSvg} from './schedulerAnalyticsSvg'
import './schedulerAnalyticsResults.css'

type Value = number | string | null | undefined
const figures = new Intl.NumberFormat('zh-TW', {maximumFractionDigits: 2})
const timestamp = new Intl.DateTimeFormat('zh-TW', {timeZone:'Asia/Taipei', dateStyle:'medium', timeStyle:'medium'})
const validationLabels: Record<AnalyticsValidation, string> = {PASSED:'通過', REJECTED:'拒絕', NOT_RUN:'未執行'}

const objectiveFields: Record<SchedulerStrategy, {key: AnalyticsMetric; label: string; meaning: string}> = {
  MIN_TOTAL_WAITING_TIME: {key:'totalWaitingSec', label:'總等待時間', meaning:'全體受檢者的累計等待時間。'},
  MIN_MAKESPAN: {key:'makespanSec', label:'場次完工時間', meaning:'從場次起點至最後一項檢查完成的時間。'},
  MIN_MAX_WAITING_TIME: {key:'maxWaitingSec', label:'最長等待時間', meaning:'等待最久的受檢者之累計等待時間。'},
  MIN_TOTAL_TARDINESS: {key:'totalTardinessSec', label:'總逾期時間', meaning:'全體受檢者超過各自截止時間的累計時間。'},
}

const metricFields: {key: AnalyticsMetric; label: string}[] = [
  {key:'averageWaitingSec', label:'平均等待時間'}, {key:'maxWaitingSec', label:'最長等待時間'},
  {key:'makespanSec', label:'場次完工時間'}, {key:'totalTravelSec', label:'總移動時間'},
  {key:'totalTardinessSec', label:'總逾期時間'},
]

const extraMetrics: {key: AnalyticsMetric; label: string}[] = [
  {key:'totalWaitingSec', label:'總等待時間'}, {key:'averageVisitDurationSec', label:'人均健檢總耗時'},
  {key:'averageTravelSec', label:'人均移動時間'}, {key:'tardyVisits', label:'逾期人數'},
]

const numberText = (value: Value) => value == null ? '—' : figures.format(Number(value))
const withUnit = (value: Value, unit: AnalyticsTimeUnit) =>
  value == null ? '不適用' : `${formatAnalyticsTime(value, unit)} ${analyticsTimeLabel(unit)}`

const resultTabs = [
  {key:'overview', label:'成效總覽'},
  {key:'strategies', label:'策略比較'},
  {key:'gantt', label:'排程甘特圖'},
  {key:'stations', label:'站點分析'},
  {key:'evidence', label:'求解證據'},
] as const
type ResultTab = typeof resultTabs[number]['key']

function evidence(row: AnalyticsStrategy | undefined) {
  if (!row) return {label:'未測量', tone:'neutral'}
  if (row.solverStatus === 'OPTIMAL') return row.optimalityProven && row.javaValidation === 'PASSED'
    && row.hardConstraintValidation === 'PASSED' ? {label:'OPTIMAL · 已證明最佳', tone:'positive'}
    : {label:'最佳性未通過驗算', tone:'negative'}
  if (row.solverStatus === 'FEASIBLE') return {label:'FEASIBLE · 尚未證明最佳', tone:'warning'}
  if (row.solverStatus === 'UNKNOWN') return {label:'UNKNOWN · 未取得解', tone:'neutral'}
  if (row.solverStatus === 'TIMEOUT') return {label:'TIMEOUT · 逾時', tone:'warning'}
  if (row.solverStatus === 'INFEASIBLE') return {label:'INFEASIBLE · 無可行排程', tone:'negative'}
  return {label:`${row.solverStatus} · 求解或驗算失敗`, tone:'negative'}
}

function changeText(value: Value) {
  if (value == null) return {label:'不適用', tone:'neutral', detail:'無可比較的指標或一般派工數值為零'}
  const change = Number(value)
  if (change === 0) return {label:'0.00%', tone:'neutral', detail:'無變化'}
  return {label:`${change > 0 ? '+' : '−'}${Math.abs(change).toFixed(2)}%`,
    tone: change > 0 ? 'positive' : 'negative', detail: change > 0 ? '改善' : '退步'}
}

function Delta({value}: {value: Value}) {
  const change = changeText(value)
  return <span className={`analytics-delta analytics-tone-${change.tone}`}
    aria-label={`${change.label}${value == null ? '' : ` ${change.detail}`}`} title={change.detail}>{change.label}</span>
}

function statusCell(row: AnalyticsStrategy | undefined) {
  const status = evidence(row)
  return <span className={`analytics-status-chip analytics-tone-${status.tone}`}>{status.label}</span>
}

function valueCell(metrics: AnalyticsMetrics | null | undefined, key: AnalyticsMetric, unit: AnalyticsTimeUnit) {
  const value = metrics?.[key]
  return value == null ? '—' : key === 'tardyVisits' ? numberText(value) : formatAnalyticsTime(value, unit)
}

type ChartRow = {label: string; before: Value; after: Value; max: number}
type ChartValueFormat = (value: Value) => string
const series = [{key:'before', kind:'baseline', label:'一般派工', color:'#a88959'},
  {key:'after', kind:'solver', label:'CP-SAT', color:'#478168'}] as const

function ChartLegend() {
  return <ul className="analytics-chart-legend" aria-label="圖例">
    {series.map(item => <li key={item.key}><span className="analytics-chart-dot" data-series={item.kind}/>{item.label}</li>)}
  </ul>
}

function fraction(value: Value, max: number) {
  return value == null ? 0 : Math.min(1, Math.max(0, Number(value) / max))
}

function ChartBars({row, format}: {row: ChartRow; format: ChartValueFormat}) {
  return <div className="analytics-chart-item" role="group" aria-label={row.label}>
    <strong>{row.label}</strong>
    {series.map(item => <div key={item.key} className={`analytics-bar-row analytics-bar-${item.kind}`}>
      <span>{item.label}</span>
      <span className="analytics-bar-track" aria-hidden="true">
        <span style={{width:`${100 * fraction(row[item.key], row.max)}%`}}/>
      </span>
      <span className="analytics-bar-value">{format(row[item.key])}</span>
    </div>)}
  </div>
}

function exportChart(title: string, suffix: string, rows: ChartRow[], format: ChartValueFormat,
                     report: AnalyticsReport, result: AnalyticsStrategy | undefined, rawUnit: string) {
  const provenance = analyticsSvgProvenance(report, result)
  const width = 820
  const headerHeight = 87 + provenance.length * 19
  const height = headerHeight + rows.length * 72 + 24
  const xml = [
    `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">`,
    `<title>${escapeAnalyticsSvg(title)}</title>`,
    `<metadata>${escapeAnalyticsSvg(JSON.stringify({scenarioId:report.scenarioId, inputHash:report.inputHash,
      source:report.source, recordedAt:report.recordedAt, mode:report.mode, solverLimits:report.solverLimits,
      solverStatus:result?.solverStatus, javaValidation:result?.javaValidation, strategy:result?.strategy,
      hardConstraintValidation:result?.hardConstraintValidation, runtimeSec:result?.runtimeSec,
      elapsedSec:report.elapsedSec, rawUnit, rows}))}</metadata>`,
    `<rect width="${width}" height="${height}" fill="#fffdf7"/>`,
    '<g fill="#243e35" font-family="system-ui, Microsoft JhengHei, sans-serif">',
    `<text x="24" y="37" font-size="24" font-weight="700">${escapeAnalyticsSvg(title)}</text>`,
    ...provenance.map((line, index) =>
      `<text x="24" y="${61 + index * 19}" font-size="13">${escapeAnalyticsSvg(line)}</text>`),
  ]
  rows.forEach((row, index) => {
    const y = headerHeight + index * 72
    xml.push(`<text x="24" y="${y + 13}" font-size="15" font-weight="700">${escapeAnalyticsSvg(row.label)}</text>`)
    series.forEach((item, seriesIndex) => {
      const line = y + 35 + seriesIndex * 20
      const value = row[item.key]
      xml.push(`<text x="24" y="${line}" font-size="13">${item.label}</text>`,
        `<rect x="104" y="${line - 9}" width="500" height="9" rx="4" fill="#eeeee5"/>`,
        `<rect x="104" y="${line - 9}" width="${500 * fraction(value, row.max)}" height="9" rx="4" fill="${item.color}"/>`,
        `<text x="625" y="${line}" font-size="13">${escapeAnalyticsSvg(format(value))}</text>`)
    })
  })
  xml.push('</g></svg>')
  downloadAnalyticsSvg(`${report.scenarioId}-${report.mode.toLowerCase()}-${result?.strategy ?? 'baseline'}-${suffix}.svg`, xml.join(''))
}

function MetricChart({report, result, selected, unit}: {
  report: AnalyticsReport; result: AnalyticsStrategy | undefined; selected: SchedulerStrategy; unit: AnalyticsTimeUnit
}) {
  const rows = metricFields.map(({key, label}) => {
    const before = report.baseline.metrics?.[key], after = result?.metrics?.[key]
    return {label, before, after, max: Math.max(1, Number(before ?? 0), Number(after ?? 0))}
  })
  const format = (value: Value) => withUnit(value, unit)
  return <section aria-label="共同指標比較圖" className="analytics-subpanel analytics-chart">
    <div className="analytics-subhead">
      <div><h3>共同指標比較圖</h3><p className="hint">目前策略　{strategyLabels[selected]}</p></div>
      <div className="analytics-chart-actions">
        <ChartLegend/>
        <Button variant="outline" type="button" disabled={rows.every(row => row.before == null && row.after == null)}
          onClick={() => exportChart('共同指標比較圖', 'metrics', rows, format, report, result, 'seconds')}>
          <Download size={15} aria-hidden="true"/>匯出比較圖 SVG
        </Button>
      </div>
    </div>
    {rows.map(row => <ChartBars key={row.label} row={row} format={format}/>)}
  </section>
}

function Points({value}: {value: Value}) {
  if (value == null) return <span className="analytics-delta">不適用</span>
  const difference = Number(value)
  return <span className="analytics-numeric">{difference > 0 ? '+' : difference < 0 ? '−' : ''}{figures.format(Math.abs(difference))} 個百分點</span>
}

function StationComparison({report, result}: {report: AnalyticsReport; result: AnalyticsStrategy | undefined}) {
  const before = report.baseline.metrics?.stationUtilizationPercent ?? {}
  const after = result?.metrics?.stationUtilizationPercent ?? {}
  const stations = [...new Set([...Object.keys(before), ...Object.keys(after)])].sort((a,b) => a.localeCompare(b, 'zh-TW', {numeric:true}))
  const rows = stations.map(station => {
    const name = report.stationLabels?.[station]
    return {station, label: name && name !== station ? `${name}（${station}）` : station,
      before:before[station], after:after[station], max:100}
  })
  const format = (value: Value) => value == null ? '不適用' : `${numberText(value)}%`
  return <section className="analytics-subpanel" aria-label="各站點利用率">
    <div className="analytics-subhead"><div><h3>各站點利用率</h3><p className="hint">差異為 CP-SAT 減去一般派工。</p></div></div>
    <p className="hint analytics-station-note">利用率為實際排入的資源秒數除以容量時窗提供的可用資源秒數，再乘 100%。同一檢查工作量與容量時窗下，即使順序或場次完工時間改變，利用率仍可能相同。</p>
    {rows.length ? <>
      <div className="analytics-station-grid">
        <section aria-label="站點利用率比較圖" className="analytics-chart analytics-station-chart">
          <div className="analytics-subhead"><div><h4>站點利用率比較圖</h4><ChartLegend/></div>
            <Button variant="outline" type="button"
              onClick={() => exportChart('站點利用率比較圖', 'stations', rows, format, report, result, 'percent')}>
              <Download size={15} aria-hidden="true"/>匯出站點圖 SVG
            </Button>
          </div>
          {rows.map(row => <ChartBars key={row.station} row={row} format={format}/>)}
        </section>
        <div>
          <Table aria-label="各站點利用率比較">
            <TableHeader><TableRow><TableHead scope="col">站點</TableHead><TableHead scope="col">一般派工</TableHead>
              <TableHead scope="col">CP-SAT</TableHead><TableHead scope="col">差異</TableHead></TableRow></TableHeader>
            <TableBody>{rows.map(row => <TableRow key={row.station}>
              <TableHead scope="row" className="analytics-station-name">{row.label}</TableHead>
              <TableCell>{format(row.before)}</TableCell>
              <TableCell>{format(row.after)}</TableCell>
              <TableCell><Points value={result?.utilizationChangePoints[row.station]}/></TableCell>
            </TableRow>)}</TableBody>
          </Table>
        </div>
      </div>
    </> : <p className="hint">目前沒有可比較的站點利用率。</p>}
  </section>
}

function SolverEvidenceGuide() {
  const [open, setOpen] = useState(false)
  return <details className="analytics-subpanel analytics-evidence-guide" onToggle={event => setOpen(event.currentTarget.open)}>
    <summary>求解證據說明</summary>
    {open && <dl>
      <div><dt>OPTIMAL</dt><dd>已證明在目前情境及指定目標下的最佳解，且通過 Java 與硬限制驗算。</dd></div>
      <div><dt>FEASIBLE</dt><dd>已取得符合限制的可行解，但尚未證明最佳。</dd></div>
      <div><dt>UNKNOWN</dt><dd>在目前求解條件下未取得可供使用的解，不等於證明無解。</dd></div>
      <div><dt>最佳界限</dt><dd>求解器目前建立的目標值界限。</dd></div>
      <div><dt>相對差距</dt><dd>目前解與最佳界限之間的相對差異，不代表排程錯誤率。</dd></div>
      <div><dt>Java 獨立驗算</dt><dd>驗證排程結果是否符合既有契約及硬限制，不等於證明數學最佳性。</dd></div>
      <div><dt>保底選擇</dt><dd>從通過驗算的結果中選擇當前目標值較佳者。</dd></div>
    </dl>}
  </details>
}

function SolverEvidence({result, unit}: {result: AnalyticsStrategy | undefined; unit: AnalyticsTimeUnit}) {
  const selection = result?.selected
  const source = selection?.source === 'GENERAL_DISPATCH' ? '一般派工' : selection?.source === 'CP_SAT' ? 'CP-SAT' : '沒有可選排程'
  return <div className="analytics-evidence-grid">
    <section className="analytics-subpanel" aria-label="原始 CP-SAT 求解證據">
      <div className="analytics-subhead"><h3>原始 CP-SAT 求解證據</h3>{statusCell(result)}</div>
      <dl className="analytics-evidence-details">
        <div><dt>目標值</dt><dd>{withUnit(result?.objectiveValue, unit)}</dd></div>
        <div><dt>最佳界限</dt><dd>{withUnit(result?.bestBound, unit)}</dd></div>
        <div><dt>相對差距</dt><dd>{result?.relativeGap == null ? '不適用' : `${(Number(result.relativeGap) * 100).toFixed(2)}%`}</dd></div>
        <div><dt>求解耗時</dt><dd>{result?.runtimeSec == null ? '不適用' : `${Number(result.runtimeSec).toFixed(3)} 秒`}</dd></div>
        <div><dt>Java 獨立驗算</dt><dd>{result ? validationLabels[result.javaValidation] : '不適用'}</dd></div>
        <div><dt>硬限制驗算</dt><dd>{result ? validationLabels[result.hardConstraintValidation] : '不適用'}</dd></div>
      </dl>
      {result?.errorCode && <p className="hint">錯誤代碼　{result.errorCode}</p>}
    </section>
    <section className="analytics-subpanel analytics-fallback" aria-label="保底選擇">
      <div className="analytics-subhead"><h3>保底選擇</h3></div>
      <strong>{source}</strong>
      <p className="analytics-fallback-objective">{withUnit(selection?.objective, unit)}</p>
      <p className="hint">從通過驗算的排程選擇目標值較低者，平手時選 CP-SAT。比較表與圖表保留原始求解結果。</p>
    </section>
    <SolverEvidenceGuide/>
  </div>
}

export function SchedulerAnalyticsResults({report, visitCount, recordLabel, unit}: {
  report: AnalyticsReport; visitCount: number | undefined; recordLabel: string | null; unit: AnalyticsTimeUnit
}) {
  const tabId = useId()
  const [activeTab, setActiveTab] = useState<ResultTab>('overview')
  const [openedGantt, setOpenedGantt] = useState(false)
  const [strategy, setStrategy] = useState<SchedulerStrategy>(report.strategies[0]?.strategy ?? analyticsStrategies[0])
  const current = report.strategies.find(row => row.strategy === strategy)
  const baseline = report.baseline
  const objective = objectiveFields[strategy]
  const improvement = changeText(current?.improvementPercent[objective.key])
  const baseObjective = current?.baselineObjective ?? baseline.metrics?.[objective.key]
  const limits = report.solverLimits
  const mode = report.mode === 'WARM' ? '暖啟動' : '冷啟動'

  function showTab(tab: ResultTab) {
    setActiveTab(tab)
    if (tab === 'gantt') setOpenedGantt(true)
  }

  function navigateTabs(event: KeyboardEvent<HTMLDivElement>) {
    const from = resultTabs.findIndex(tab => tab.key === activeTab)
    let to: number
    switch (event.key) {
      case 'ArrowLeft': to = (from + resultTabs.length - 1) % resultTabs.length; break
      case 'ArrowRight': to = (from + 1) % resultTabs.length; break
      case 'Home': to = 0; break
      case 'End': to = resultTabs.length - 1; break
      default: return
    }
    event.preventDefault()
    showTab(resultTabs[to].key)
    event.currentTarget.querySelectorAll<HTMLButtonElement>('[role=tab]')[to]?.focus()
  }

  function panel(tab: ResultTab, children: ReactNode) {
    return <div role="tabpanel" className="analytics-result-panel" id={`${tabId}-panel-${tab}`}
      aria-labelledby={`${tabId}-tab-${tab}`} tabIndex={0} hidden={activeTab !== tab}>{children}</div>
  }

  return <div className="analytics-results">
    <div className="analytics-provenance" data-source={report.source}>
      <CalendarDays size={19} aria-hidden="true"/>
      <div>
        <strong>{report.source === 'SAVED' ? '先前實測紀錄' : '即時求解結果'}</strong>
        {recordLabel && <span>{recordLabel}</span>}
        <p>{visitCount !== undefined ? `${visitCount} 人 · ` : ''}{mode} · {timestamp.format(new Date(report.recordedAt))}（臺灣）</p>
      </div>
      <details>
        <summary>實驗條件</summary>
        <dl className="analytics-provenance-details">
          <div><dt>每次求解預算</dt><dd>{limits.wallTimeSec} 秒</dd></div>
          {report.elapsedSec != null && <div><dt>整批實際完成時間</dt><dd>{numberText(report.elapsedSec)} 秒</dd></div>}
          <div><dt>Seed</dt><dd>{limits.randomSeed}</dd></div>
          <div><dt>Worker</dt><dd>{limits.numWorkers}</dd></div>
          <div><dt>確定性時間上限</dt><dd>{numberText(limits.maxDeterministicTime)}</dd></div>
          <div><dt>場次時間範圍</dt><dd>{withUnit(report.horizonSec, unit)}</dd></div>
          {report.experiment?.repetition !== undefined && <div><dt>實驗次序</dt><dd>第 {report.experiment.repetition} 次</dd></div>}
          {report.experiment?.environment && <>
            <div><dt>作業環境</dt><dd>{report.experiment.environment.operatingSystem} · {report.experiment.environment.architecture}</dd></div>
            <div><dt>Java</dt><dd>{report.experiment.environment.javaVersion}</dd></div>
            <div><dt>Python／OR-Tools</dt><dd>{report.experiment.environment.pythonAndOrTools}</dd></div>
          </>}
          {report.experiment?.snapshotHash && <div className="analytics-hash-item"><dt>快照雜湊</dt><dd><code>{report.experiment.snapshotHash}</code></dd></div>}
          {report.experiment?.fixtureInputHash && <div className="analytics-hash-item"><dt>原始情境雜湊</dt><dd><code>{report.experiment.fixtureInputHash}</code></dd></div>}
          <div className="analytics-hash-item"><dt>輸入雜湊</dt><dd><code>{report.inputHash}</code></dd></div>
        </dl>
      </details>
    </div>
    <div className="analytics-results-header">
      <div role="tablist" className="analytics-result-tabs" aria-label="分析結果" onKeyDown={navigateTabs}>
        {resultTabs.map(tab => <button type="button" role="tab" key={tab.key} id={`${tabId}-tab-${tab.key}`}
          aria-controls={`${tabId}-panel-${tab.key}`} aria-selected={activeTab === tab.key}
          tabIndex={activeTab === tab.key ? 0 : -1} onClick={() => showTab(tab.key)}>{tab.label}</button>)}
      </div>
      <label>目前查看策略
        <select value={strategy} onChange={event => setStrategy(event.target.value as SchedulerStrategy)}>
          {analyticsStrategies.map(key => <option key={key} value={key}>{strategyLabels[key]}</option>)}
        </select>
      </label>
    </div>
    {panel('overview', <>
      <h3>成效摘要</h3>
      <div className="analytics-kpis">
        <article className={`analytics-kpi analytics-kpi-focus analytics-tone-${improvement.tone}`}>
          <p><Scale size={16} aria-hidden="true"/>{objective.label}改善率</p>
          <strong>{improvement.label}</strong>
          <small>{improvement.detail}</small>
          <small>{objective.meaning}</small>
        </article>
        <article className="analytics-kpi">
          <p><Clock3 size={16} aria-hidden="true"/>一般派工</p>
          <strong>{withUnit(baseObjective, unit)}</strong>
          <small>Java 驗算{validationLabels[baseline.javaValidation]}</small>
        </article>
        <article className="analytics-kpi">
          <p><ChartNoAxesGantt size={16} aria-hidden="true"/>原始 CP-SAT</p>
          <strong>{withUnit(current?.objectiveValue, unit)}</strong>
          <small>{evidence(current).label}</small>
        </article>
      </div>
      {baseline.unassignedTaskIds.length > 0 && <p className="hint">一般派工尚欠 {baseline.unassignedTaskIds.length} 項指派，改善率不適用。</p>}
      {baseline.errorCode && <p className="hint">一般派工狀態　{baseline.status}（{baseline.errorCode}）</p>}
    </>)}
    {panel('strategies', <>
      <section className="analytics-subpanel" aria-label="一般派工與四種策略比較">
        <div className="analytics-subhead"><div><h3>一般派工與四種策略比較</h3><p className="hint">時間單位為{analyticsTimeLabel(unit)}。改善率依各策略的最佳化目標計算。</p></div></div>
        <Table aria-label="一般派工與四種策略比較" className="analytics-comparison-table">
          <TableHeader><TableRow><TableHead scope="col">排程方式</TableHead><TableHead scope="col">原始求解狀態</TableHead>
            {metricFields.map(field => <TableHead scope="col" key={field.key}>{field.label}</TableHead>)}
            <TableHead scope="col">目標改善率</TableHead></TableRow></TableHeader>
          <TableBody>
            <TableRow>
              <TableCell className="analytics-baseline-label">一般派工</TableCell>
              <TableCell>Java 驗算{validationLabels[baseline.javaValidation]}</TableCell>
              {metricFields.map(field => <TableCell key={field.key}>{valueCell(baseline.metrics, field.key, unit)}</TableCell>)}
              <TableCell>基準</TableCell>
            </TableRow>
            {analyticsStrategies.map(key => {
              const result = report.strategies.find(row => row.strategy === key)
              return <TableRow key={key} data-active={key === strategy}>
                <TableCell><Button variant="outline" aria-pressed={key === strategy} onClick={() => setStrategy(key)}>{strategyLabels[key]}</Button></TableCell>
                <TableCell>{statusCell(result)}</TableCell>
                {metricFields.map(field => <TableCell key={field.key}>{valueCell(result?.metrics, field.key, unit)}</TableCell>)}
                <TableCell><Delta value={result?.improvementPercent[objectiveFields[key].key]}/></TableCell>
              </TableRow>
            })}
          </TableBody>
        </Table>
      </section>
      <div className="analytics-chart-grid">
        <MetricChart report={report} result={current} selected={strategy} unit={unit}/>
        <section className="analytics-subpanel" aria-label="其他共同指標">
          <div className="analytics-subhead"><div><h3>其他共同指標</h3><p className="hint">{strategyLabels[strategy]}</p></div></div>
          <Table aria-label="其他共同指標比較">
            <TableHeader><TableRow><TableHead scope="col">指標</TableHead><TableHead scope="col">一般派工</TableHead>
              <TableHead scope="col">CP-SAT</TableHead><TableHead scope="col">改善率</TableHead></TableRow></TableHeader>
            <TableBody>{extraMetrics.map(({key, label}) => <TableRow key={key}>
              <TableCell>{label}</TableCell><TableCell>{valueCell(baseline.metrics, key, unit)}</TableCell>
              <TableCell>{valueCell(current?.metrics, key, unit)}</TableCell><TableCell><Delta value={current?.improvementPercent[key]}/></TableCell>
            </TableRow>)}</TableBody>
          </Table>
        </section>
      </div>
    </>)}
    {panel('gantt', openedGantt && <SchedulerAnalyticsGantt report={report} result={current} unit={unit}/>)}
    {panel('stations', <StationComparison report={report} result={current}/>)}
    {panel('evidence', <SolverEvidence result={current} unit={unit}/>)}
  </div>
}
