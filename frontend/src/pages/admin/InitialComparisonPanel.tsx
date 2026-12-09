import {useMemo, useState} from 'react'
import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query'
import {
  OneClickError, type ComparisonMetrics, type InitialComparison, type OneClickClient,
} from '../../api/v2OneClickApi'
import {Feedback} from '../../components/Feedback'
import {JobProgress} from '../../components/JobProgress'
import {Button} from '../../components/ui/button'
import {Card, CardContent, CardHeader, CardTitle} from '../../components/ui/card'
import {phaseText} from '../integrated/SchedulingProgress'
import {
  barPercentages, baselineRow, buildRows, describeDelta, formatMinutes, markersByStrategy, objectiveText, relativeGain,
  solverResultText, STRATEGY_LABELS, STRATEGY_PURPOSE, validationText, type ComparisonRow, type Marker,
} from './initialComparisonModel'
import './initialComparison.css'

const POLL_MS = 1_500

/**
 * 健檢排程：產生 → 進度 → 多策略比較 → 管理者選擇 → 套用。所有數字都來自後端的比較結果；
 * 只有後端產生且通過可行性檢查（Java 驗算）的方案可以套用。
 */
export function InitialComparisonPanel({client, appliedVersion, onApplied}: {
  client: OneClickClient
  /** 目前已套用的排程版本（來自場次檢視）；用來標示管理者選了哪一個方案。 */
  appliedVersion?: string | null
  onApplied?: () => void | Promise<void>
}) {
  const queryClient = useQueryClient()
  const [selected, setSelected] = useState<string | null>(null)
  const key = ['initial-comparison'] as const

  const query = useQuery({
    queryKey: key,
    queryFn: ({signal}) => client.comparison(signal),
    refetchInterval: current => current.state.data?.status === 'RUNNING' ? POLL_MS : false,
  })
  const view: InitialComparison | undefined = query.data

  const start = useMutation({
    mutationFn: () => client.startComparison(AbortSignal.timeout(20_000)),
    onSuccess: data => {setSelected(null); queryClient.setQueryData(key, data)},
  })
  const apply = useMutation({
    mutationFn: async (candidate: ComparisonRow) => {
      if (!candidate.candidateVersion) throw new OneClickError(409, 'NOT_SELECTABLE')
      await client.apply(candidate.candidateVersion, AbortSignal.timeout(20_000))
      return candidate
    },
    onSettled: async () => {
      await queryClient.invalidateQueries({queryKey: key})
      await onApplied?.()
    },
  })

  const running = view?.status === 'RUNNING' || start.isPending
  const rows = useMemo(() => view ? buildRows(view.candidates) : [], [view])
  const markers = useMemo(() => markersByStrategy(rows), [rows])
  const baseline = baselineRow(rows)
  const appliedRow = appliedVersion ? rows.find(row => row.candidateVersion === appliedVersion) ?? null : null
  const chosen = rows.find(row => row.strategy === selected) ?? appliedRow
  const locked = !!appliedVersion || view?.status === 'APPLIED'
  const applyable = !!chosen && chosen.selectable && view?.status === 'READY' && !locked && !apply.isPending

  return <Card role="region" aria-label="健檢排程">
    <CardHeader><CardTitle>健檢排程</CardTitle>
      <p className="hint">以今日場次的同一份資料，比較規則式基準與多種最佳化策略，再由管理者選擇要套用的方案。</p>
    </CardHeader>
    <CardContent className="space-y-4">
      {!view && !query.isError && <p role="status">正在讀取排程方案…</p>}
      {query.isError && <Feedback error={query.error} retry={() => void query.refetch()}/>}

      {view && view.status === 'NOT_REQUESTED' && !locked && <div className="space-y-2">
        <p className="hint">尚未產生排程方案。</p>
        <Button disabled={running} onClick={() => start.mutate()}>{start.isPending ? '送出中…' : '產生健檢排程'}</Button>
      </div>}
      {view && view.status === 'NOT_REQUESTED' && locked && <p className="hint">今日排程已套用；後續調整請使用「動態排程調整」。</p>}

      {view && running && <JobProgress title="正在產生健檢排程" label="健檢排程產生進度"
        stage={view.progress ? phaseText[view.progress.phase] : '已送出'}
        detail={view.progress?.currentStrategy ? STRATEGY_LABELS[view.progress.currentStrategy] ?? view.progress.currentStrategy : null}
        done={view.progress?.completedStrategies} total={view.progress?.totalStrategies} elapsedMs={view.progress?.elapsedMs ?? null}/>}

      {view && view.status === 'FAILED' && <div className="space-y-2" role="alert">
        <p>這次沒有產生可套用的排程方案{view.errorCode ? `（${view.errorCode}）` : ''}，現行排程不受影響。</p>
        <Button disabled={running} onClick={() => start.mutate()}>重新產生健檢排程</Button>
      </div>}

      {view && (view.status === 'READY' || view.status === 'APPLIED') && <>
        <p role="status" className="applied-note">
          {appliedRow ? `目前已套用：${appliedRow.label}`
            : locked ? '今日排程已套用。' : '請比較下列方案，選擇一個後按「套用排程」。'}
        </p>
        <BenefitSummary baseline={baseline?.metrics ?? null} chosen={chosen}/>
        <StrategyCards rows={rows} markers={markers} selected={chosen?.strategy ?? null} applied={appliedRow?.strategy ?? null}
          baseline={baseline?.metrics ?? null} disabled={locked} onSelect={setSelected}/>
        <ComparisonCharts rows={rows} baseline={baseline} chosen={chosen}/>
        <ComparisonTable rows={rows} markers={markers} selected={chosen?.strategy ?? null} disabled={locked}
          onSelect={setSelected} baselineMetrics={baseline?.metrics ?? null}/>
        <TraceDetails view={view} rows={rows}/>
        {!locked && <div className="apply-bar">
          <p className="hint">{chosen
            ? `目前選擇：${chosen.label}${chosen.selectable ? '' : '（不可套用）'}`
            : '尚未選擇方案。未套用的方案不會影響現行排程。'}</p>
          <Button disabled={!applyable} onClick={() => chosen && apply.mutate(chosen)}>
            {apply.isPending ? '套用中…' : '套用排程'}
          </Button>
        </div>}
        <Feedback error={apply.error}/>
      </>}

      <Feedback error={start.error}/>
    </CardContent>
  </Card>
}

function BenefitSummary({baseline, chosen}: {baseline: ComparisonMetrics | null; chosen: ComparisonRow | null}) {
  if (!chosen) return <p className="hint">選擇一個方案後，這裡會顯示它相對規則式基準的效益。</p>
  if (chosen.isBaseline) return <p className="hint">目前選擇的是規則式基準，其他方案的效益都以它為比較對象。</p>
  const gain = relativeGain(baseline, chosen.metrics)
  if (!gain) return <p className="hint">此方案或基準沒有可比較的指標，無法計算效益。</p>
  const percent = (value: number | null) => value === null ? '缺少可用基準，不顯示比例'
    : `${value >= 0 ? '改善' : '增加'} ${Math.abs(value).toFixed(1)}%`
  return <section className="benefit-grid" aria-label="關鍵效益">
    <Benefit title="整批健檢完成" value={describeDelta(gain.makespanSec)} note={percent(gain.makespanPercent)}/>
    <Benefit title="平均每位受檢者等待" value={describeDelta(gain.averageWaitingSec)} note={percent(gain.averageWaitingPercent)}/>
    <Benefit title="最長等待" value={describeDelta(gain.maxWaitingSec)} note={percent(gain.maxWaitingPercent)}/>
  </section>
}

function Benefit({title, value, note}: {title: string; value: string; note?: string}) {
  return <div className="benefit"><p className="hint">{title}</p><strong>{value}</strong>{note && <p className="hint">{note}</p>}</div>
}

function TradeOff({baseline, row}: {baseline: ComparisonMetrics | null; row: ComparisonRow}) {
  if (row.isBaseline) return <p className="hint">比較基準</p>
  const gain = relativeGain(baseline, row.metrics)
  if (!gain) return null
  return <ul className="trade-off" aria-label={`${row.label}相較基準`}>
    {([['整批完成', gain.makespanSec], ['平均等待', gain.averageWaitingSec], ['最長等待', gain.maxWaitingSec]] as const)
      .map(([name, value]) => <li key={name} data-trend={value > 0 ? 'better' : value < 0 ? 'worse' : undefined}>
        {name}：{describeDelta(value)}</li>)}
  </ul>
}

function StrategyCards({rows, markers, selected, applied, baseline, disabled, onSelect}: {
  rows: ComparisonRow[]; markers: Record<string, Marker[]>; selected: string | null; applied: string | null
  baseline: ComparisonMetrics | null; disabled: boolean; onSelect: (s: string) => void
}) {
  return <div className="strategy-cards">{rows.map(row => <article key={row.strategy} className="strategy-card"
    aria-label={row.label} data-selected={row.strategy === selected || undefined} data-baseline={row.isBaseline || undefined}>
    <header><strong>{row.label}</strong>
      {row.strategy === applied && <span className="marker applied">已套用</span>}
      {(markers[row.strategy] ?? []).map(name => <span key={name} className="marker">{name}</span>)}</header>
    <p className="hint">{STRATEGY_PURPOSE[row.strategy] ?? '後端提供的排程策略。'}</p>
    {row.metrics ? <dl>
      <dt>整批完成</dt><dd>{formatMinutes(row.metrics.makespanSec)}</dd>
      <dt>平均等待</dt><dd>{formatMinutes(row.metrics.averageWaitingSec)}</dd>
      <dt>最長等待</dt><dd>{formatMinutes(row.metrics.maxWaitingSec)}</dd>
      <dt>逾時受檢者</dt><dd>{row.metrics.tardyVisits} 人</dd>
    </dl> : null}
    {row.metrics && <TradeOff baseline={baseline} row={row}/>}
    {!row.isBaseline && objectiveText(row) && <p className="objective-line">{objectiveText(row)}</p>}
    <p className="hint">{solverResultText(row)}</p>
    <p className="hint">{validationText(row.javaValidation)}</p>
    {row.warmStart && !row.isBaseline && <p className="hint">以規則式基準作為求解起點</p>}
    {row.engine && !row.isBaseline && <p className="hint">排程引擎：{row.engine}</p>}
    {!disabled && <button type="button" className="select-strategy" disabled={!row.selectable} aria-pressed={row.strategy === selected}
      onClick={() => onSelect(row.strategy)}>{row.strategy === selected ? '已選擇' : '選擇此方案'}</button>}
  </article>)}</div>
}

function ComparisonCharts({rows, baseline, chosen}: {rows: ComparisonRow[]; baseline: ComparisonRow | undefined; chosen: ComparisonRow | null}) {
  const shown = rows.filter(row => row.metrics !== null)
  const charts: {title: string; value: (row: ComparisonRow) => number}[] = [
    {title: '整批健檢完成時間', value: row => row.metrics!.makespanSec},
    {title: '平均等待時間', value: row => row.metrics!.averageWaitingSec},
    {title: '最長等待時間', value: row => row.metrics!.maxWaitingSec},
  ]
  const baseEnd = baseline?.metrics?.makespanSec ?? null
  const chosenEnd = chosen && !chosen.isBaseline ? chosen.metrics?.makespanSec ?? null : null
  const scale = Math.max(baseEnd ?? 0, chosenEnd ?? 0)
  return <section className="charts" aria-label="排程效益圖">
    {charts.map(chart => {
      const widths = barPercentages(shown.map(row => chart.value(row)))
      return <div key={chart.title} className="bar-chart" role="group" aria-label={chart.title}>
        <h3>{chart.title}（分鐘，同一比例尺）</h3>
        {shown.map((row, index) => <div key={row.strategy} className="bar-row" data-selected={row.strategy === chosen?.strategy || undefined}>
          <span className="bar-label">{row.label}</span>
          <div className="bar-track"><div className="bar-fill" data-baseline={row.isBaseline || undefined}
            style={{width: `${widths[index] ?? 0}%`}}/></div>
          <span className="bar-value">{formatMinutes(chart.value(row))}</span>
        </div>)}
      </div>
    })}
    {baseEnd !== null && scale > 0 && <div className="timeline" role="group" aria-label="排程時間軸比較">
      <h3>整體開始與結束時間</h3>
      <TimelineBar label="規則式基準" end={baseEnd} scale={scale}/>
      {chosen && chosenEnd !== null && <TimelineBar label={chosen.label} end={chosenEnd} scale={scale}
        savedFrom={chosenEnd < baseEnd ? chosenEnd : undefined} savedTo={chosenEnd < baseEnd ? baseEnd : undefined}
        extraFrom={chosenEnd > baseEnd ? baseEnd : undefined} extraTo={chosenEnd > baseEnd ? chosenEnd : undefined}/>}
      <p className="hint">{chosen && chosenEnd !== null
        ? `兩者都從場次開始（0 分鐘）起算；${describeDelta(baseEnd - chosenEnd)}。`
        : '選擇一個最佳化方案後，這裡會標出與基準相比節省或增加的時間區段。'}</p>
    </div>}
  </section>
}

function TimelineBar({label, end, scale, savedFrom, savedTo, extraFrom, extraTo}: {
  label: string; end: number; scale: number; savedFrom?: number; savedTo?: number; extraFrom?: number; extraTo?: number
}) {
  const at = (seconds: number) => `${(seconds / scale) * 100}%`
  return <div className="timeline-row">
    <span className="bar-label">{label}</span>
    <div className="timeline-track">
      <div className="timeline-fill" style={{width: at(end)}}/>
      {savedFrom !== undefined && savedTo !== undefined && <div className="timeline-saved"
        style={{left: at(savedFrom), width: at(savedTo - savedFrom)}}>節省</div>}
      {extraFrom !== undefined && extraTo !== undefined && <div className="timeline-extra"
        style={{left: at(extraFrom), width: at(extraTo - extraFrom)}}>增加</div>}
    </div>
    <span className="bar-value">0 → {formatMinutes(end)}</span>
  </div>
}

function ComparisonTable({rows, markers, selected, disabled, onSelect, baselineMetrics}: {
  rows: ComparisonRow[]; markers: Record<string, Marker[]>; selected: string | null; disabled: boolean
  onSelect: (s: string) => void; baselineMetrics: ComparisonMetrics | null
}) {
  return <div className="table-wrap"><table className="comparison-table">
    <caption>各策略主要指標比較</caption>
    <thead><tr><th scope="col">方案</th><th scope="col">整批完成</th><th scope="col">平均等待</th><th scope="col">最長等待</th>
      <th scope="col">逾時受檢者</th><th scope="col">整批完成相較基準</th><th scope="col">求解結果</th>
      {!disabled && <th scope="col">操作</th>}</tr></thead>
    <tbody>{rows.map(row => {
      const gain = relativeGain(baselineMetrics, row.metrics)
      const marks = markers[row.strategy] ?? []
      return <tr key={row.strategy} data-selected={row.strategy === selected || undefined}>
        <th scope="row">{row.label}{marks.length > 0 && <small> · {marks.join('、')}</small>}</th>
        <td>{row.metrics ? formatMinutes(row.metrics.makespanSec) : '—'}</td>
        <td>{row.metrics ? formatMinutes(row.metrics.averageWaitingSec) : '—'}</td>
        <td>{row.metrics ? formatMinutes(row.metrics.maxWaitingSec) : '—'}</td>
        <td>{row.metrics ? `${row.metrics.tardyVisits} 人` : '—'}</td>
        <td>{row.isBaseline ? '基準' : gain ? describeDelta(gain.makespanSec) : '—'}</td>
        <td>{solverResultText(row)}</td>
        {!disabled && <td><button type="button" className="select-strategy" disabled={!row.selectable}
          aria-label={`選擇${row.label}`} onClick={() => onSelect(row.strategy)}>{row.strategy === selected ? '已選擇' : '選擇'}</button></td>}
      </tr>
    })}</tbody>
  </table></div>
}

/** 技術追溯資訊：讓管理端套用的方案可對應到進階分析的實驗資料（同一快照雜湊＝同一份場次資料）。 */
function TraceDetails({view, rows}: {view: InitialComparison; rows: ComparisonRow[]}) {
  return <details className="trace-details">
    <summary>技術追溯資訊（求解狀態、最佳界限、Gap、雜湊）</summary>
    <dl className="trace-hashes">
      {view.snapshotHash && <><dt>場次資料快照雜湊</dt><dd><code>{view.snapshotHash}</code></dd></>}
      {view.inputHash && <><dt>求解輸入雜湊</dt><dd><code>{view.inputHash}</code></dd></>}
      {view.solverWorkers != null && <><dt>CP-SAT worker 數</dt><dd>{view.solverWorkers}</dd></>}
    </dl>
    <p className="hint">進階分析的實驗若顯示相同的快照雜湊，即與此處使用同一份合成場次資料；求解輸入雜湊會因時間上限與 worker 數不同而不同。</p>
    <div className="table-scroll"><table className="trace-table" aria-label="各方案求解追溯資訊">
      <thead><tr><th scope="col">方案</th><th scope="col">求解狀態</th><th scope="col">目標值</th><th scope="col">最佳界限</th>
        <th scope="col">Gap</th><th scope="col">求解秒數</th><th scope="col">Java 驗算</th><th scope="col">方案版本</th></tr></thead>
      <tbody>{rows.map(row => <tr key={row.strategy}>
        <th scope="row">{row.label}</th><td>{row.solverStatus}{row.errorCode ? `（${row.errorCode}）` : ''}</td>
        <td>{row.objectiveValue ?? '—'}</td><td>{row.bestBound ?? '—'}</td>
        <td>{row.relativeGap === null ? '—' : `${(Number(row.relativeGap) * 100).toFixed(1)}%`}</td>
        <td>{runtimeText(row)}</td>
        <td>{row.javaValidation}</td><td><code>{row.candidateVersion ?? '不可套用'}</code></td>
      </tr>)}</tbody>
    </table></div>
  </details>
}

/** 求解秒數取一位小數；後端未回報時以整體耗時代替。 */
export function runtimeText(row: Pick<ComparisonRow, 'solverRuntimeSec' | 'elapsedMs'>): string {
  const reported = row.solverRuntimeSec === null ? NaN : Number(row.solverRuntimeSec)
  return (Number.isFinite(reported) ? reported : row.elapsedMs / 1000).toFixed(1)
}
