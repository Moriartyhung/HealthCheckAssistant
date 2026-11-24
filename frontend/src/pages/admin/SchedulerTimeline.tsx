import {useState} from 'react'
import type {SchedulerAssignment} from '../../api/v2SchedulerDemoApi'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'

type TimelineAssignment = SchedulerAssignment & {lockKind?: 'ACTUAL' | 'MANUAL' | 'NONE'}
type TimelineGroup = {id: string; label: string; assignments: TimelineAssignment[]}

function lanesFor(assignments: TimelineAssignment[]) {
  const lanes: TimelineAssignment[][] = []
  for (const item of [...assignments].sort((a, b) => a.startSec - b.startSec || a.taskId.localeCompare(b.taskId))) {
    const available = lanes.find(lane => lane[lane.length - 1].endSec <= item.startSec)
    if (available) available.push(item)
    else lanes.push([item])
  }
  return lanes
}

export function SchedulerTimeline({result, extent, title = '排程時間軸'}: {
  result: {byVisit: TimelineGroup[]; byStation: TimelineGroup[]}; extent: number; title?: string
}) {
  const [view, setView] = useState<'visit' | 'station'>('visit')
  const label = view === 'visit' ? '受檢者' : '站點'
  const initial = title === '排程時間軸'
  const groups = view === 'visit' ? result.byVisit : result.byStation
  const ticks = Array.from({length:5}, (_, index) => String(Math.round(extent * index / 4)))
  const available = groups.some(group => group.assignments.length > 0)
  return <Card className="scheduler-card">
    <CardContent>
      <div className="scheduler-section-heading">
        <h2>{title}</h2>
        <div className="scheduler-view-switch" role="group" aria-label="時間軸檢視">
          <Button variant="outline" aria-pressed={view === 'visit'} onClick={() => setView('visit')}>依受檢者</Button>
          <Button variant="outline" aria-pressed={view === 'station'} onClick={() => setView('station')}>依站點</Button>
        </div>
      </div>
      {available ? <>
        <p className="hint">{initial ? '從場次起點顯示至最後一項檢查完成。' : '原始與候選排程使用同一場次時間範圍。'}選取色條可查看起訖秒數。</p>
        <div className="scheduler-timeline-scroll" tabIndex={0} role="region" aria-label={initial ? `${label}排程時間軸` : `${label}・${title}`}>
          <div className="scheduler-timeline">
            <div className="scheduler-timeline-row scheduler-axis" aria-hidden="true">
              <span>{label}</span>
              <div>{ticks.map((tick, index) => <span key={index} style={{left:`${index * 25}%`}}>{tick}{index === 4 && ' 秒'}</span>)}</div>
            </div>
            {groups.map(group => <TimelineRow group={group} horizon={extent} key={`${view}:${group.id}`}/>)}
          </div>
        </div>
      </> : <p role="status">此結果沒有可顯示的服務時段。</p>}
    </CardContent>
  </Card>
}

function TimelineRow({group, horizon}: {group: TimelineGroup; horizon: number}) {
  const [selection, setSelection] = useState<TimelineAssignment | null>(null)
  return <div className="scheduler-timeline-row">
    <div className="scheduler-row-label">{group.label}</div>
    <div>
      {lanesFor(group.assignments).map((lane, index) => <ul className="scheduler-track" key={index} aria-label={group.label}>
        {lane.map(item => {
          const lock = item.lockKind === 'ACTUAL' ? '執行中固定' : item.lockKind === 'MANUAL' ? '人工鎖定' : ''
          const label = `${item.examCode}，${item.startSec} 到 ${item.endSec} 秒${lock ? `，${lock}` : ''}`
          return <li key={item.taskId} aria-label={label} className="scheduler-interval"
            style={{left:`${item.startSec / horizon * 100}%`, width:`${(item.endSec - item.startSec) / horizon * 100}%`}}>
            <button type="button" aria-label={label} title={label} onClick={() => setSelection(item)}>{item.examCode}{lock && ` · ${lock}`}</button>
          </li>
        })}
      </ul>)}
      {selection && <p className="scheduler-interval-detail" role="status">
        {selection.examCode} · {selection.startSec}–{selection.endSec} 秒 · 受檢者 {selection.visitId} · 站點 {selection.checkpointId} · 順序 {selection.orderNo}
        {selection.lockKind === 'ACTUAL' && ' · 執行中固定'}{selection.lockKind === 'MANUAL' && ' · 人工鎖定'}
      </p>}
    </div>
  </div>
}
