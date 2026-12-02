import {useMemo, useState} from 'react'
import {CalendarDays, ChartNoAxesGantt, Clock3, Scale} from 'lucide-react'
import type {AnalyticsAssignment, AnalyticsMetric, AnalyticsMetrics, AnalyticsReport, AnalyticsStrategy,
  AnalyticsValidation} from '../../api/v2SchedulerAnalyticsApi'
import {analyticsStrategies} from '../../api/v2SchedulerAnalyticsApi'
import {strategyLabels} from '../../api/v2SchedulerDemoApi'
import type {SchedulerAssignment, SchedulerGroup, SchedulerStrategy} from '../../api/v2SchedulerDemoApi'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../components/ui/table'
import {SchedulerTimeline} from './SchedulerTimeline'

type Value = number | string | null | undefined
const figures = new Intl.NumberFormat('zh-TW', {maximumFractionDigits: 2})
const timestamp = new Intl.DateTimeFormat('zh-TW', {timeZone:'Asia/Taipei', dateStyle:'medium', timeStyle:'medium'})
const validationLabels: Record<AnalyticsValidation, string> = {PASSED:'通過', REJECTED:'拒絕', NOT_RUN:'未執行'}

const objectiveFields: Record<SchedulerStrategy, {key: AnalyticsMetric; label: string}> = {
  MIN_TOTAL_WAITING_TIME: {key:'totalWaitingSec', label:'總等待時間'},
  MIN_MAKESPAN: {key:'makespanSec', label:'場次完工時間'},
  MIN_MAX_WAITING_TIME: {key:'maxWaitingSec', label:'最長等待時間'},
  MIN_TOTAL_TARDINESS: {key:'totalTardinessSec', label:'逾期時間'},
}

const metricFields: {key: AnalyticsMetric; label: string}[] = [
  {key:'averageWaitingSec', label:'平均等待時間'}, {key:'maxWaitingSec', label:'最長等待時間'},
  {key:'makespanSec', label:'場次完工時間'}, {key:'totalTravelSec', label:'移動時間'},
  {key:'totalTardinessSec', label:'逾期時間'},
]

const extraMetrics: {key: AnalyticsMetric; label: string}[] = [
  {key:'totalWaitingSec', label:'總等待時間'}, {key:'averageVisitDurationSec', label:'人均健檢總耗時'},
  {key:'averageTravelSec', label:'人均移動時間'}, {key:'tardyVisits', label:'逾期人數'},
]

const numberText = (value: Value) => value == null ? '—' : figures.format(Number(value))
const withUnit = (value: Value, unit = '秒') => value == null ? '不適用' : `${numberText(value)} ${unit}`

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

function valueCell(metrics: AnalyticsMetrics | null | undefined, key: AnalyticsMetric) {
  return numberText(metrics?.[key])
}

function timelineData(assignments: AnalyticsAssignment[], report: AnalyticsReport) {
  const byVisit = new Map<string, SchedulerGroup>()
  const byStation = new Map<string, SchedulerGroup>()
  function append(groups: Map<string, SchedulerGroup>, id: string, label: string, item: SchedulerAssignment) {
    const group = groups.get(id)
    if (group) group.assignments.push(item)
    else groups.set(id, {id, label, assignments:[item]})
  }
  for (const item of assignments) {
    const assignment = {...item, examCode:report.taskLabels[item.taskId] ?? item.taskId}
    append(byVisit, item.visitId, report.visitLabels[item.visitId] ?? item.visitId, assignment)
    append(byStation, item.checkpointId, `站點 ${item.checkpointId}`, assignment)
  }
  const sorted = (groups: Map<string, SchedulerGroup>) => [...groups.values()]
    .sort((a, b) => a.label.localeCompare(b.label, 'zh-TW', {numeric:true}))
  return {byVisit:sorted(byVisit), byStation:sorted(byStation)}
}

function ChartBar({label, value, max, kind}: {label: string; value: Value; max: number; kind: 'baseline' | 'solver'}) {
  const fraction = value == null ? 0 : 100 * Number(value) / max
  return <div className={`analytics-bar-row analytics-bar-${kind}`}>
    <span className="analytics-bar-label">{label}</span>
    <span className="analytics-bar-track" aria-hidden="true">
      <span style={{width:`${fraction}%`}}/>
    </span>
    <span className="analytics-bar-value">{withUnit(value)}</span>
  </div>
}

function MetricChart({before, after, selected}: {
  before: AnalyticsMetrics | null; after: AnalyticsMetrics | null | undefined; selected: SchedulerStrategy
}) {
  return <section aria-label="共同指標比較圖" className="analytics-subpanel analytics-chart">
    <div className="analytics-subhead">
      <div><h3>共同指標比較圖</h3><p className="hint">目前策略　{strategyLabels[selected]}</p></div>
      <ul className="analytics-chart-legend" aria-label="圖例">
        <li><span className="analytics-chart-dot" data-series="baseline"/>一般派工</li>
        <li><span className="analytics-chart-dot" data-series="solver"/>CP-SAT</li>
      </ul>
    </div>
    {metricFields.map(({key, label}) => {
      const from = before?.[key], to = after?.[key]
      const max = Math.max(1, Number(from ?? 0), Number(to ?? 0))
      return <div className="analytics-chart-item" key={key} role="group" aria-label={label}>
        <strong>{label}</strong>
        <ChartBar label="一般派工" value={from} max={max} kind="baseline"/>
        <ChartBar label="CP-SAT" value={to} max={max} kind="solver"/>
      </div>
    })}
  </section>
}

function Points({value}: {value: Value}) {
  if (value == null) return <span className="analytics-delta">不適用</span>
  const difference = Number(value)
  return <span className="analytics-numeric">{difference > 0 ? '+' : difference < 0 ? '−' : ''}{figures.format(Math.abs(difference))} 個百分點</span>
}

function StationComparison({baseline, result}: {baseline: AnalyticsMetrics | null; result: AnalyticsStrategy | undefined}) {
  const before = baseline?.stationUtilizationPercent ?? {}
  const after = result?.metrics?.stationUtilizationPercent ?? {}
  const stations = [...new Set([...Object.keys(before), ...Object.keys(after)])].sort((a,b) => a.localeCompare(b, 'zh-TW', {numeric:true}))
  return <section className="analytics-subpanel" aria-label="各站點利用率">
    <div className="analytics-subhead"><div><h3>各站點利用率</h3><p className="hint">差異為 CP-SAT 減去一般派工。</p></div></div>
    {stations.length ? <Table aria-label="各站點利用率比較">
      <TableHeader><TableRow><TableHead scope="col">站點</TableHead><TableHead scope="col">一般派工</TableHead>
        <TableHead scope="col">CP-SAT</TableHead><TableHead scope="col">差異</TableHead></TableRow></TableHeader>
      <TableBody>{stations.map(station => <TableRow key={station}>
        <TableHead scope="row" className="analytics-station-name">{station}</TableHead>
        <TableCell>{before[station] == null ? '不適用' : `${numberText(before[station])}%`}</TableCell>
        <TableCell>{after[station] == null ? '不適用' : `${numberText(after[station])}%`}</TableCell>
        <TableCell><Points value={result?.utilizationChangePoints[station]}/></TableCell>
      </TableRow>)}</TableBody>
    </Table> : <p className="hint">目前沒有可比較的站點利用率。</p>}
  </section>
}

function SolverEvidence({result}: {result: AnalyticsStrategy | undefined}) {
  const selection = result?.selected
  const source = selection?.source === 'GENERAL_DISPATCH' ? '一般派工' : selection?.source === 'CP_SAT' ? 'CP-SAT' : '沒有可選排程'
  return <div className="analytics-evidence-grid">
    <section className="analytics-subpanel" aria-label="原始 CP-SAT 求解證據">
      <div className="analytics-subhead"><h3>原始 CP-SAT 求解證據</h3>{statusCell(result)}</div>
      <dl className="analytics-evidence-details">
        <div><dt>目標值</dt><dd>{withUnit(result?.objectiveValue)}</dd></div>
        <div><dt>最佳界限</dt><dd>{withUnit(result?.bestBound)}</dd></div>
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
      <p className="analytics-fallback-objective">{withUnit(selection?.objective)}</p>
      <p className="hint">從通過驗算的排程選擇目標值較低者，平手時選 CP-SAT。比較表與圖表保留原始求解結果。</p>
    </section>
  </div>
}

export function SchedulerAnalyticsResults({report, visitCount, recordLabel}: {
  report: AnalyticsReport; visitCount: number | undefined; recordLabel: string | null
}) {
  const [strategy, setStrategy] = useState<SchedulerStrategy>(report.strategies[0]?.strategy ?? analyticsStrategies[0])
  const current = report.strategies.find(row => row.strategy === strategy)
  const baseline = report.baseline
  const objective = objectiveFields[strategy]
  const improvement = changeText(current?.improvementPercent[objective.key])
  const baseObjective = current?.baselineObjective ?? baseline.metrics?.[objective.key]
  const extent = Math.max(1, Number(baseline.metrics?.makespanSec ?? 0), Number(current?.metrics?.makespanSec ?? 0))
  const baseTimeline = useMemo(() => timelineData(report.baseline.assignments, report), [report])
  const solverTimeline = useMemo(() => timelineData(current?.assignments ?? [], report), [current, report])
  const limits = report.solverLimits
  const mode = report.mode === 'WARM' ? '暖啟動' : '冷啟動'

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
          <div><dt>Seed</dt><dd>{limits.randomSeed}</dd></div>
          <div><dt>Worker</dt><dd>{limits.numWorkers}</dd></div>
          <div><dt>確定性時間上限</dt><dd>{numberText(limits.maxDeterministicTime)}</dd></div>
          <div><dt>場次時間範圍</dt><dd>{numberText(report.horizonSec)} 秒</dd></div>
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
      <h3>成效摘要</h3>
      <label>目前查看策略
        <select value={strategy} onChange={event => setStrategy(event.target.value as SchedulerStrategy)}>
          {analyticsStrategies.map(key => <option key={key} value={key}>{strategyLabels[key]}</option>)}
        </select>
      </label>
    </div>
    <div className="analytics-kpis">
      <article className={`analytics-kpi analytics-kpi-focus analytics-tone-${improvement.tone}`}>
        <p><Scale size={16} aria-hidden="true"/>{objective.label}改善率</p>
        <strong>{improvement.label}</strong>
        <small>{improvement.detail}</small>
      </article>
      <article className="analytics-kpi">
        <p><Clock3 size={16} aria-hidden="true"/>一般派工</p>
        <strong>{withUnit(baseObjective)}</strong>
        <small>Java 驗算{validationLabels[baseline.javaValidation]}</small>
      </article>
      <article className="analytics-kpi">
        <p><ChartNoAxesGantt size={16} aria-hidden="true"/>原始 CP-SAT</p>
        <strong>{withUnit(current?.objectiveValue)}</strong>
        <small>{evidence(current).label}</small>
      </article>
    </div>
    {baseline.unassignedTaskIds.length > 0 && <p className="hint">一般派工尚欠 {baseline.unassignedTaskIds.length} 項指派，改善率不適用。</p>}
    {baseline.errorCode && <p className="hint">一般派工狀態　{baseline.status}（{baseline.errorCode}）</p>}
    <section className="analytics-subpanel" aria-label="一般派工與四種策略比較">
      <div className="analytics-subhead"><div><h3>一般派工與四種策略比較</h3><p className="hint">時間單位為秒。改善率依各策略的最佳化目標計算。</p></div></div>
      <Table aria-label="一般派工與四種策略比較" className="analytics-comparison-table">
        <TableHeader><TableRow><TableHead scope="col">排程方式</TableHead><TableHead scope="col">原始求解狀態</TableHead>
          {metricFields.map(field => <TableHead scope="col" key={field.key}>{field.label}</TableHead>)}
          <TableHead scope="col">目標改善率</TableHead></TableRow></TableHeader>
        <TableBody>
          <TableRow>
            <TableCell className="analytics-baseline-label">一般派工</TableCell>
            <TableCell>Java 驗算{validationLabels[baseline.javaValidation]}</TableCell>
            {metricFields.map(field => <TableCell key={field.key}>{valueCell(baseline.metrics, field.key)}</TableCell>)}
            <TableCell>基準</TableCell>
          </TableRow>
          {analyticsStrategies.map(key => {
            const result = report.strategies.find(row => row.strategy === key)
            return <TableRow key={key} data-active={key === strategy}>
              <TableCell><Button variant="outline" aria-pressed={key === strategy} onClick={() => setStrategy(key)}>{strategyLabels[key]}</Button></TableCell>
              <TableCell>{statusCell(result)}</TableCell>
              {metricFields.map(field => <TableCell key={field.key}>{valueCell(result?.metrics, field.key)}</TableCell>)}
              <TableCell><Delta value={result?.improvementPercent[objectiveFields[key].key]}/></TableCell>
            </TableRow>
          })}
        </TableBody>
      </Table>
    </section>
    <div className="analytics-chart-grid">
      <MetricChart before={baseline.metrics} after={current?.metrics} selected={strategy}/>
      <section className="analytics-subpanel" aria-label="其他共同指標">
        <div className="analytics-subhead"><div><h3>其他共同指標</h3><p className="hint">{strategyLabels[strategy]}</p></div></div>
        <Table aria-label="其他共同指標比較">
          <TableHeader><TableRow><TableHead scope="col">指標</TableHead><TableHead scope="col">一般派工</TableHead>
            <TableHead scope="col">CP-SAT</TableHead><TableHead scope="col">改善率</TableHead></TableRow></TableHeader>
          <TableBody>{extraMetrics.map(({key, label}) => <TableRow key={key}>
            <TableCell>{label}</TableCell><TableCell>{valueCell(baseline.metrics, key)}</TableCell>
            <TableCell>{valueCell(current?.metrics, key)}</TableCell><TableCell><Delta value={current?.improvementPercent[key]}/></TableCell>
          </TableRow>)}</TableBody>
        </Table>
      </section>
    </div>
    <SolverEvidence result={current}/>
    <div className="analytics-timelines" role="group" aria-label="一般派工與 CP-SAT 甘特圖">
      <SchedulerTimeline result={baseTimeline} extent={extent} title="一般派工甘特圖"/>
      <SchedulerTimeline key={strategy} result={solverTimeline} extent={extent} title="CP-SAT 甘特圖"/>
    </div>
    <StationComparison baseline={baseline.metrics} result={current}/>
  </div>
}
