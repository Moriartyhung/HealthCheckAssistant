import {useLayoutEffect, useMemo, useRef, useState, type CSSProperties, type UIEvent} from 'react'
import {Download} from 'lucide-react'
import type {AnalyticsReport, AnalyticsStrategy} from '../../api/v2SchedulerAnalyticsApi'
import {Button} from '../../components/ui/button'
import {analyticsGanttRows, analyticsGanttTicks, ganttItemText, schedulingAnalyticsGanttSvg,
  type AnalyticsGanttGrouping, type GanttItem, type GanttRow} from './schedulerAnalyticsGanttData'
import {downloadAnalyticsSvg} from './schedulerAnalyticsSvg'
import {analyticsTimeLabel, formatAnalyticsTime, type AnalyticsTimeUnit} from './schedulerAnalyticsTime'
import './schedulerAnalyticsGantt.css'

export {schedulingAnalyticsGanttSvg} from './schedulerAnalyticsGanttData'

const PANE_LABELS = {baseline:'一般派工甘特圖', solver:'CP-SAT 甘特圖'}
const PAGE_SIZES = {visit:12, station:4}
type Side = keyof typeof PANE_LABELS

function Lane({items, extent, unit, report, onSelect}: {
  items: GanttItem[]; extent: number; unit: AnalyticsTimeUnit; report: AnalyticsReport; onSelect: (item: GanttItem) => void
}) {
  return <div className="analytics-gantt-lane">
    {items.map(item => {
      const visit = report.visitLabels[item.visitId] ?? item.visitId
      const station = report.stationLabels?.[item.checkpointId]
      const location = station && station !== item.checkpointId ? `${station}（${item.checkpointId}）` : item.checkpointId
      const detail = `${ganttItemText(item, unit)} · ${visit} · ${location}`
      const style = {left:`${item.startSec / extent * 100}%`,
        width:`${(item.endSec - item.startSec) / extent * 100}%`, backgroundColor:item.kind.color}
      return <button key={item.taskId} className="analytics-gantt-slot" type="button" style={style}
        aria-label={detail} title={detail} onClick={() => onSelect(item)}>{item.name}</button>
    })}
  </div>
}

export function SchedulerAnalyticsGantt({report, result, unit}: {
  report: AnalyticsReport; result?: AnalyticsStrategy; unit: AnalyticsTimeUnit
}) {
  const [grouping, setGrouping] = useState<AnalyticsGanttGrouping>('visit')
  const [zoom, setZoom] = useState(1)
  const [requestedPage, setPage] = useState(0)
  const [selection, setSelection] = useState<{side: Side; taskId: string} | null>(null)
  const baselineViewport = useRef<HTMLDivElement>(null)
  const solverViewport = useRef<HTMLDivElement>(null)
  const projection = useMemo(() => analyticsGanttRows(report, result, grouping), [report, result, grouping])
  const {rows, extent, kinds} = projection
  const pageSize = PAGE_SIZES[grouping]
  const pages = Math.max(1, Math.ceil(rows.length / pageSize))
  const page = Math.min(requestedPage, pages - 1)
  const first = page * pageSize
  const visible = rows.slice(first, first + pageSize)
  const ticks = analyticsGanttTicks(extent)

  useLayoutEffect(() => {
    if (baselineViewport.current) baselineViewport.current.scrollTop = 0
    if (solverViewport.current) solverViewport.current.scrollTop = 0
  }, [page, grouping, result])

  function syncScroll(event: UIEvent<HTMLDivElement>, side: Side) {
    const from = event.currentTarget
    const to = side === 'baseline' ? solverViewport.current : baselineViewport.current
    if (!to) return
    if (to.scrollLeft !== from.scrollLeft) to.scrollLeft = from.scrollLeft
    if (to.scrollTop !== from.scrollTop) to.scrollTop = from.scrollTop
  }

  function switchGrouping(next: AnalyticsGanttGrouping) {
    setGrouping(next)
    setPage(0)
    setSelection(null)
  }

  const schedulePanel = (side: Side) => {
    const title = PANE_LABELS[side]
    const available = rows.some(row => row[side].length > 0)
    return <div className="analytics-gantt-panel">
      <h3>{title}</h3>
      {!available && <p className="hint analytics-gantt-missing">此結果沒有可顯示的服務時段。</p>}
      <div className="analytics-gantt-scroll" role="region" aria-label={title} tabIndex={0}
        ref={side === 'baseline' ? baselineViewport : solverViewport} onScroll={event => syncScroll(event, side)}>
        <div className="analytics-gantt-track" style={{'--analytics-gantt-plot':`${zoom * 360}px`} as CSSProperties}>
          <div className="analytics-gantt-row analytics-gantt-axis">
            <div className="analytics-gantt-row-label">{grouping === 'visit' ? '受檢者' : '站點'}<small>{analyticsTimeLabel(unit)}</small></div>
            <div className="analytics-gantt-ticks" aria-label={`時間軸（${analyticsTimeLabel(unit)}）`}>
              {ticks.map((tick, index) => <span key={tick} style={{left:`${index * 25}%`}}>{formatAnalyticsTime(tick, unit)}</span>)}
            </div>
          </div>
          {visible.map((row: GanttRow) => <div className="analytics-gantt-row" key={row.id}
            style={{'--analytics-gantt-lanes':row.laneCount} as CSSProperties}>
            <div className="analytics-gantt-row-label" title={row.label}>{row.label}</div>
            <div className="analytics-gantt-slots">
              {row[side].map((items, index) => <Lane key={index} items={items} extent={extent} unit={unit} report={report}
                onSelect={item => setSelection({side, taskId:item.taskId})}/>)}
            </div>
          </div>)}
        </div>
      </div>
    </div>
  }

  const selectedItem = selection && rows.flatMap(row => row[selection.side])
    .flat().find(item => item.taskId === selection.taskId)
  const detail = selection && selectedItem && {item:selectedItem, side:selection.side,
    visit:report.visitLabels[selectedItem.visitId] ?? selectedItem.visitId,
    station:report.stationLabels?.[selectedItem.checkpointId]}
  return <section className="analytics-gantt" aria-label="排程甘特圖比較">
    <div className="analytics-gantt-toolbar">
      <div className="analytics-gantt-switch" role="group" aria-label="甘特圖分組">
        <Button type="button" variant="outline" aria-pressed={grouping === 'visit'} onClick={() => switchGrouping('visit')}>依受檢者</Button>
        <Button type="button" variant="outline" aria-pressed={grouping === 'station'} onClick={() => switchGrouping('station')}>依站點</Button>
      </div>
      <label className="analytics-gantt-zoom">時間軸縮放
        <input type="range" min={1} max={4} step={1} value={zoom}
          onChange={event => setZoom(Number(event.currentTarget.value))} aria-label="時間軸縮放" aria-valuetext={`${zoom} 倍`}/>
        <span aria-hidden="true">{zoom}×</span>
      </label>
      <Button type="button" variant="outline" disabled={!rows.length} onClick={() => downloadAnalyticsSvg(
        `排程甘特圖-${report.scenarioId}-${result?.strategy ?? 'baseline'}.svg`, schedulingAnalyticsGanttSvg(report, result, unit, grouping))}>
        <Download size={16} aria-hidden="true"/> 匯出甘特圖 SVG
      </Button>
    </div>
    <p className="hint">左右共用時間範圍、縮放與捲動。選取色條可查看完整檢查名稱及起訖時間。
      {grouping === 'station' && '將滑鼠移至站點名稱可查看完整名稱。'}</p>
    {kinds.length > 0 && <ul className="analytics-gantt-legend" aria-label="檢查類別圖例">
      {kinds.map(kind => <li key={kind.code}><span style={{backgroundColor:kind.color}} aria-hidden="true"/>{kind.name}</li>)}
    </ul>}
    <div className="analytics-gantt-panes">
      {schedulePanel('baseline')}
      {schedulePanel('solver')}
    </div>
    {detail && <div className="analytics-gantt-detail" role="status" aria-label="檢查時段明細">
      <strong>{detail.item.name}</strong>
      <span>{formatAnalyticsTime(detail.item.startSec, unit)}–{formatAnalyticsTime(detail.item.endSec, unit)} {analyticsTimeLabel(unit)}</span>
      <span>{detail.side === 'baseline' ? '一般派工' : 'CP-SAT'} · {detail.visit} · 站點 {detail.station && detail.station !== detail.item.checkpointId
        ? `${detail.station}（${detail.item.checkpointId}）` : detail.item.checkpointId} · 順序 {detail.item.orderNo}</span>
    </div>}
    {pages > 1 && <div className="analytics-gantt-pagination">
      <Button type="button" variant="outline" disabled={page === 0} onClick={() => setPage(page - 1)}>上一頁</Button>
      <span aria-live="polite">顯示 {first + 1}–{first + visible.length}／{rows.length} 組</span>
      <Button type="button" variant="outline" disabled={page >= pages - 1} onClick={() => setPage(page + 1)}>下一頁</Button>
    </div>}
  </section>
}
