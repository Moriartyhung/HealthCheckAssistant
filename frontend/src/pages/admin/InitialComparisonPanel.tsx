import {useMemo, useState} from 'react'
import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {
  OneClickError, type ComparisonMetrics, type ComparisonPhase, type InitialComparison, type OneClickClient,
} from '../../api/v2OneClickApi'
import {Feedback} from '../../components/Feedback'
import {Button} from '../../components/ui/button'
import {Card, CardContent, CardHeader, CardTitle} from '../../components/ui/card'
import {
  barPercentages, baselineRow, buildRows, describeDelta, formatMinutes, markersByStrategy, relativeGain,
  STRATEGY_LABELS, type ComparisonRow, type Marker,
} from './initialComparisonModel'
import './initialComparison.css'

const phaseLabel: Record<ComparisonPhase, string> = {
  SUBMITTED: '已送出，等待求解資源',
  PREPARING: '正在整理場次資料',
  SOLVING: '正在求解',
  VALIDATING: '正在進行 Java 驗算',
  DONE: '比較完成',
  FAILED: '比較失敗',
}

const POLL_MS = 1_500

export function InitialComparisonPanel({client}: {client: OneClickClient}) {
  const queryClient = useQueryClient()
  const [selected, setSelected] = useState<string | null>(null)
  const [applied, setApplied] = useState<string | null>(null)
  const key = ['initial-comparison'] as const

  const query = useQuery({
    queryKey: key,
    queryFn: ({signal}) => client.comparison(signal),
    refetchInterval: current => current.state.data?.status === 'RUNNING' ? POLL_MS : false,
  })
  const view: InitialComparison | undefined = query.data

  const start = useMutation({
    mutationFn: () => client.startComparison(AbortSignal.timeout(20_000)),
    onSuccess: data => queryClient.setQueryData(key, data),
  })
  const apply = useMutation({
    mutationFn: (candidate: ComparisonRow) => {
      if (!candidate.candidateVersion) throw new OneClickError(409, 'NOT_SELECTABLE')
      return client.apply(candidate.candidateVersion, AbortSignal.timeout(20_000)).then(() => candidate)
    },
    onSuccess: candidate => {
      setApplied(candidate.strategy)
      void queryClient.invalidateQueries({queryKey: key})
    },
  })

  const running = view?.status === 'RUNNING' || start.isPending
  const rows = useMemo(() => view ? buildRows(view.candidates) : [], [view])
  const markers = useMemo(() => markersByStrategy(rows), [rows])
  const baseline = baselineRow(rows)
  const chosen = rows.find(row => row.strategy === selected) ?? null
  const applyable = !!chosen && chosen.selectable && view?.status === 'READY' && !apply.isPending

  return <Card>
    <CardHeader><CardTitle>初始排程比較</CardTitle></CardHeader>
    <CardContent className="space-y-4">
      {!view && !query.isError && <p role="status">正在讀取排程比較…</p>}
      {query.isError && <Feedback error={query.error} retry={() => void query.refetch()}/>}

      {view && view.status === 'NOT_REQUESTED' && <div className="space-y-2">
        <p className="hint">尚未產生比較結果。系統會以目前場次的同一份資料，比較規則式基準與四種最佳化策略。</p>
        <Button disabled={running} onClick={() => start.mutate()}>產生排程比較</Button>
      </div>}

      {view && running && <Progress view={view}/>}

      {view && view.status === 'FAILED' && <div className="space-y-2" role="alert">
        <p>本次比較沒有可用的候選方案{view.errorCode ? `（${view.errorCode}）` : ''}。</p>
        <Button disabled={running} onClick={() => start.mutate()}>重新產生排程比較</Button>
      </div>}

      {view && (view.status === 'READY' || view.status === 'APPLIED') && <>
        <p role="status" className="applied-note">
          {applied ? `目前已套用：${rows.find(row => row.strategy === applied)?.label ?? applied}`
            : view.status === 'APPLIED' ? '目前已套用一個排程方案。' : '請選擇一個方案後再套用。'}
        </p>

        <BenefitSummary baseline={baseline?.metrics ?? null} chosen={chosen}/>
        <StrategyCards rows={rows} markers={markers} selected={selected} onSelect={setSelected}/>
        <ComparisonCharts rows={rows} baseline={baseline} chosen={chosen}/>
        <ComparisonTable rows={rows} markers={markers} selected={selected} onSelect={setSelected}
          baselineMetrics={baseline?.metrics ?? null}/>

        <div className="apply-bar">
          <p className="hint">{chosen
            ? `目前選擇：${chosen.label}${chosen.selectable ? '' : '（不可套用）'}`
            : '尚未選擇方案。'}</p>
          <Button disabled={!applyable} onClick={() => chosen && apply.mutate(chosen)}>
            {apply.isPending ? '套用中…' : '套用排程'}
          </Button>
        </div>
        <Feedback error={apply.error}/>
      </>}

      <Feedback error={start.error}/>
    </CardContent>
  </Card>
}

function Progress({view}: {view: InitialComparison}) {
  const progress = view.progress
  const total = progress?.totalStrategies ?? null
  const done = progress?.completedStrategies ?? null
  // 只有後端同時提供完成數與總數時才顯示確定進度；否則使用不定進度動畫，不捏造百分比。
  const determinate = total !== null && total > 0 && done !== null
  const percent = determinate && done !== null && total !== null ? Math.min(100, (done / total) * 100) : null
  const strategy = progress?.currentStrategy
  return <section className="progress-panel" aria-label="排程比較進度">
    <p className="progress-title">正在產生健檢排程比較</p>
    <div className={`progress-track${determinate ? '' : ' is-indeterminate'}`} role="progressbar"
      aria-valuemin={0} aria-valuemax={total ?? undefined} aria-valuenow={determinate ? done ?? undefined : undefined}>
      <div className="progress-fill" style={percent === null ? undefined : {width: `${percent}%`}}/>
    </div>
    <p>目前階段：{progress ? phaseLabel[progress.phase] : '準備中'}{strategy ? `：${STRATEGY_LABELS[strategy] ?? strategy}` : ''}</p>
    {determinate && <p>已完成策略：{done} / {total}</p>}
    <p className="hint">已經過時間：{progress ? Math.floor(progress.elapsedMs / 1000) : 0} 秒。後端未提供剩餘時間，因此不顯示預估。</p>
  </section>
}

function BenefitSummary({baseline, chosen}: {baseline: ComparisonMetrics | null; chosen: ComparisonRow | null}) {
  if (!chosen) return <p className="hint">選擇一個方案後，這裡會顯示它相對基準的效益。</p>
  const gain = relativeGain(baseline, chosen.metrics)
  if (!gain) return <p className="hint">此方案沒有可比較的指標，無法計算效益。</p>
  return <section className="benefit-grid" aria-label="關鍵效益">
    <Benefit title="整批健檢" value={describeDelta(gain.makespanSec)}/>
    <Benefit title="平均每位受檢者等待" value={describeDelta(gain.averageWaitingSec)}
      note={gain.averageWaitingPercent === null ? '缺少可用基準，不顯示比例' : `${gain.averageWaitingPercent.toFixed(1)}%`}/>
    <Benefit title="最長等待" value={describeDelta(gain.maxWaitingSec)}
      note={gain.maxWaitingPercent === null ? '缺少可用基準，不顯示比例' : `${gain.maxWaitingPercent.toFixed(1)}%`}/>
  </section>
}

function Benefit({title, value, note}: {title: string; value: string; note?: string}) {
  return <div className="benefit"><p className="hint">{title}</p><strong>{value}</strong>{note && <p className="hint">{note}</p>}</div>
}

function StrategyCards({rows, markers, selected, onSelect}: {
  rows: ComparisonRow[]; markers: Record<string, Marker[]>; selected: string | null; onSelect: (s: string) => void
}) {
  return <div className="strategy-cards">{rows.map(row => <article key={row.strategy} className="strategy-card"
    data-selected={row.strategy === selected || undefined} data-baseline={row.isBaseline || undefined}>
    <header><strong>{row.label}</strong>{(markers[row.strategy] ?? []).map(name => <span key={name} className="marker">{name}</span>)}</header>
    {row.metrics ? <dl>
      <dt>整批完成</dt><dd>{formatMinutes(row.metrics.makespanSec)}</dd>
      <dt>平均等待</dt><dd>{formatMinutes(row.metrics.averageWaitingSec)}</dd>
      <dt>最長等待</dt><dd>{formatMinutes(row.metrics.maxWaitingSec)}</dd>
      <dt>逾時受檢者</dt><dd>{row.metrics.tardyVisits} 人</dd>
    </dl> : <p className="hint">此策略沒有可用結果（{row.errorCode ?? row.solverStatus}）。</p>}
    <button type="button" className="select-strategy" disabled={!row.selectable} aria-pressed={row.strategy === selected}
      onClick={() => onSelect(row.strategy)}>{row.strategy === selected ? '已選擇' : '選擇此方案'}</button>
  </article>)}</div>
}

function ComparisonCharts({rows, baseline, chosen}: {rows: ComparisonRow[]; baseline: ComparisonRow | undefined; chosen: ComparisonRow | null}) {
  const shown = rows.filter(row => row.metrics !== null)
  const charts: {title: string; value: (row: ComparisonRow) => number}[] = [
    {title: '整批健檢完成時間', value: row => row.metrics!.makespanSec},
    {title: '平均等待時間', value: row => row.metrics!.averageWaitingSec},
    {title: '最長等待時間', value: row => row.metrics!.maxWaitingSec},
  ]
  const timelineTotal = Math.max(baseline?.metrics?.makespanSec ?? 0, chosen?.metrics?.makespanSec ?? 0)
  return <section className="charts" aria-label="排程效益圖">
    {charts.map(chart => {
      const widths = barPercentages(shown.map(row => chart.value(row)))
      return <div key={chart.title} className="bar-chart">
        <h3>{chart.title}</h3>
        {shown.map((row, index) => <div key={row.strategy} className="bar-row">
          <span className="bar-label">{row.label}</span>
          <div className="bar-track"><div className="bar-fill" data-baseline={row.isBaseline || undefined}
            style={{width: `${widths[index] ?? 0}%`}}/></div>
          <span className="bar-value">{formatMinutes(chart.value(row))}</span>
        </div>)}
      </div>
    })}
    {baseline?.metrics && timelineTotal > 0 && <div className="timeline">
      <h3>整體開始與結束時間</h3>
      <TimelineBar label="規則式基準" end={baseline.metrics.makespanSec} scale={timelineTotal}/>
      {chosen?.metrics && <TimelineBar label={chosen.label} end={chosen.metrics.makespanSec} scale={timelineTotal}
        savedFrom={chosen.metrics.makespanSec < baseline.metrics.makespanSec ? chosen.metrics.makespanSec : undefined}
        savedTo={chosen.metrics.makespanSec < baseline.metrics.makespanSec ? baseline.metrics.makespanSec : undefined}/>}
      <p className="hint">共用同一比例尺；有色區段為相對基準節省的時間。</p>
    </div>}
  </section>
}

function TimelineBar({label, end, scale, savedFrom, savedTo}: {
  label: string; end: number; scale: number; savedFrom?: number; savedTo?: number
}) {
  const at = (seconds: number) => `${(seconds / scale) * 100}%`
  return <div className="timeline-row">
    <span className="bar-label">{label}</span>
    <div className="timeline-track">
      <div className="timeline-fill" style={{width: at(end)}}/>
      {savedFrom !== undefined && savedTo !== undefined && <div className="timeline-saved"
        style={{left: at(savedFrom), width: `${((savedTo - savedFrom) / scale) * 100}%`}}>節省</div>}
    </div>
    <span className="bar-value">結束於 {formatMinutes(end)}</span>
  </div>
}

function ComparisonTable({rows, markers, selected, onSelect, baselineMetrics}: {
  rows: ComparisonRow[]; markers: Record<string, Marker[]>; selected: string | null; onSelect: (s: string) => void
  baselineMetrics: ComparisonMetrics | null
}) {
  return <div className="table-wrap"><table className="comparison-table">
    <caption>各策略主要指標</caption>
    <thead><tr><th scope="col">方案</th><th scope="col">整批完成</th><th scope="col">平均等待</th><th scope="col">最長等待</th>
      <th scope="col">逾時受檢者</th><th scope="col">相較基準</th><th scope="col">求解與驗算</th><th scope="col">操作</th></tr></thead>
    <tbody>{rows.map(row => {
      const gain = relativeGain(baselineMetrics, row.metrics)
      return <tr key={row.strategy} data-selected={row.strategy === selected || undefined}>
        <th scope="row">{row.label}{(markers[row.strategy] ?? []).length > 0 && <small> · {(markers[row.strategy] ?? []).join('、')}</small>}</th>
        <td>{row.metrics ? formatMinutes(row.metrics.makespanSec) : '—'}</td>
        <td>{row.metrics ? formatMinutes(row.metrics.averageWaitingSec) : '—'}</td>
        <td>{row.metrics ? formatMinutes(row.metrics.maxWaitingSec) : '—'}</td>
        <td>{row.metrics ? `${row.metrics.tardyVisits} 人` : '—'}</td>
        <td>{row.isBaseline ? '基準' : gain ? describeDelta(gain.makespanSec) : '—'}</td>
        <td>{row.selectable ? '可套用（已驗算）' : `不可套用（${row.errorCode ?? row.solverStatus}）`}</td>
        <td><button type="button" className="select-strategy" disabled={!row.selectable}
          onClick={() => onSelect(row.strategy)}>{row.strategy === selected ? '已選擇' : '選擇'}</button></td>
      </tr>
    })}</tbody>
  </table></div>
}
