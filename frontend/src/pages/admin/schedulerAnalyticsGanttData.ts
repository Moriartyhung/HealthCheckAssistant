import type {AnalyticsAssignment, AnalyticsReport, AnalyticsStrategy} from '../../api/v2SchedulerAnalyticsApi'
import {analyticsSvgProvenance, escapeAnalyticsSvg as xml} from './schedulerAnalyticsSvg'
import {analyticsTimeLabel, formatAnalyticsTime, type AnalyticsTimeUnit} from './schedulerAnalyticsTime'

export type AnalyticsGanttGrouping = 'visit' | 'station'

interface ExamKind {
  code: string
  name: string
  color: string
}
export interface GanttItem extends AnalyticsAssignment {
  name: string
  kind: ExamKind
}
export interface GanttRow {
  id: string
  label: string
  baseline: GanttItem[][]
  solver: GanttItem[][]
  laneCount: number
}

const catalog: Record<string, {name: string; color: string}> = {
  // Exact fixture codes and names from INTEGRATED_EXAMS and IntegratedDemoFixture.EXAM_NAMES.
  BLOOD:{name:'抽血', color:'#893750'},
  VISION:{name:'視力', color:'#365E82'},
  BODY:{name:'身高體重', color:'#405F42'},
  PRESSURE:{name:'血壓', color:'#8A4A2E'},
  ECG:{name:'心電圖', color:'#66478A'},
  IMAGING:{name:'影像檢查', color:'#226963'},
  ULTRASOUND:{name:'超音波', color:'#6C5B28'},
  HEARING:{name:'聽力', color:'#79536C'},
  URINE:{name:'尿液', color:'#8C4A63'},
  BONE:{name:'骨密度', color:'#4F636C'},
}
const collator = new Intl.Collator('zh-TW', {numeric:true})

function kindFor(code: string, actualName?: string): ExamKind {
  const normalized = code.replace(/^SYN-INTEGRATED-R2-EXAM-/, '')
  const known = Object.hasOwn(catalog, normalized) ? catalog[normalized] : undefined
  if (known) return {code:normalized, ...known}
  let hue = 0
  for (const character of normalized) hue = (hue * 31 + (character.codePointAt(0) ?? 0)) % 360
  return {code:normalized, name:actualName ?? normalized, color:`hsl(${hue} 38% 36%)`}
}

function lanesFor(items: GanttItem[]) {
  const lanes: GanttItem[][] = []
  for (const item of items.sort((a, b) => a.startSec - b.startSec || collator.compare(a.taskId, b.taskId))) {
    const open = lanes.find(lane => lane[lane.length - 1].endSec <= item.startSec)
    if (open) open.push(item)
    else lanes.push([item])
  }
  return lanes
}

export function analyticsGanttRows(report: AnalyticsReport, result: AnalyticsStrategy | undefined,
                                    grouping: AnalyticsGanttGrouping) {
  const rows = new Map<string, {baseline: GanttItem[]; solver: GanttItem[]}>()
  const kinds = new Map<string, ExamKind>()
  let extent = 1
  const add = (assignments: AnalyticsAssignment[], side: 'baseline' | 'solver') => {
    for (const assignment of assignments) {
      const key = grouping === 'visit' ? assignment.visitId : assignment.checkpointId
      let pair = rows.get(key)
      if (!pair) {
        pair = {baseline:[], solver:[]}
        rows.set(key, pair)
      }
      const actualName = report.taskNames?.[assignment.taskId]
      const kind = kindFor(report.taskLabels[assignment.taskId] ?? assignment.taskId, actualName)
      kinds.set(kind.code, kind)
      pair[side].push({...assignment, kind, name:actualName ?? kind.name})
      extent = Math.max(extent, assignment.endSec)
    }
  }
  add(report.baseline.assignments, 'baseline')
  add(result?.assignments ?? [], 'solver')

  const grouped: GanttRow[] = [...rows].map(([id, pair]) => {
    const baseline = lanesFor(pair.baseline)
    const solver = lanesFor(pair.solver)
    const name = grouping === 'visit' ? report.visitLabels[id] : report.stationLabels?.[id]
    const label = grouping === 'station' && name && name !== id ? `${name}（${id}）` : name ?? id
    return {id, label, baseline, solver, laneCount:Math.max(baseline.length, solver.length, 1)}
  })
  grouped.sort((a, b) => collator.compare(a.label, b.label) || collator.compare(a.id, b.id))
  return {rows:grouped, extent, kinds:[...kinds.values()].sort((a, b) => collator.compare(a.name, b.name))}
}

export function analyticsGanttTicks(extent: number) {
  return Array.from({length:5}, (_, index) => extent * index / 4)
}

export function ganttItemText(item: GanttItem, unit: AnalyticsTimeUnit) {
  return `${item.name}，${formatAnalyticsTime(item.startSec, unit)}–${formatAnalyticsTime(item.endSec, unit)} ${analyticsTimeLabel(unit)}`
}

export function schedulingAnalyticsGanttSvg(report: AnalyticsReport, result: AnalyticsStrategy | undefined,
                                           unit: AnalyticsTimeUnit, grouping: AnalyticsGanttGrouping) {
  const {rows, extent, kinds} = analyticsGanttRows(report, result, grouping)
  const provenance = analyticsSvgProvenance(report, result)
  const width = 1560, margin = 24, chartGap = 32
  const timelineWidth = (width - margin * 2 - chartGap) / 2
  const nameWidth = 144, timeWidth = timelineWidth - nameWidth - 15
  const legendY = 90 + provenance.length * 22
  const legendHeight = Math.max(1, Math.ceil(kinds.length / 5)) * 28
  const chartHeadingY = legendY + legendHeight + 30
  const axisY = chartHeadingY + 26
  const bodyY = axisY + 14
  const laneHeight = 24, rowPadding = 8
  const chartHeight = rows.reduce((height, row) => height + row.laneCount * laneHeight + rowPadding, 0)
  const height = bodyY + Math.max(chartHeight, 80) + margin
  const legend = kinds.map((kind, index) => {
    const x = margin + (index % 5) * 300
    const y = legendY + Math.floor(index / 5) * 28
    return `<rect x="${x}" y="${y - 11}" width="14" height="14" fill="${xml(kind.color)}" rx="3"/><text x="${x + 22}" y="${y}">${xml(kind.name)}</text>`
  }).join('')
  const chart = (side: 'baseline' | 'solver', left: number, title: string) => {
    const timeLeft = left + nameWidth
    const ticks = analyticsGanttTicks(extent).map((tick, index) => {
      const x = timeLeft + tick / extent * timeWidth
      return `<line x1="${x}" x2="${x}" y1="${bodyY}" y2="${bodyY + chartHeight}" stroke="#dce5da"/><text x="${x}" y="${axisY}" text-anchor="${index === 4 ? 'end' : 'middle'}">${xml(formatAnalyticsTime(tick, unit))}</text>`
    }).join('')
    let top = bodyY
    const schedule = rows.map(row => {
      const rowHeight = row.laneCount * laneHeight + rowPadding
      const slots = row[side].map((lane, index) => lane.map(item => {
        const x = timeLeft + item.startSec / extent * timeWidth
        const y = top + index * laneHeight + 4
        const w = (item.endSec - item.startSec) / extent * timeWidth
        const text = ganttItemText(item, unit)
        const label = w >= item.name.length * 14 + 8
          ? `<text x="${x + 4}" y="${y + 14}" fill="#fff">${xml(item.name)}</text>` : ''
        return `<rect data-task="${xml(item.taskId)}" data-start-sec="${item.startSec}" data-end-sec="${item.endSec}" x="${x}" y="${y}" width="${w}" height="18" rx="3" fill="${xml(item.kind.color)}"><title>${xml(`${row.label} · ${text}`)}</title></rect>${label}`
      }).join('')).join('')
      const name = row.label.length > 14 ? `${row.label.slice(0, 13)}…` : row.label
      const out = `<line x1="${left}" x2="${left + timelineWidth}" y1="${top}" y2="${top}" stroke="#e1e8dd"/><text x="${left}" y="${top + 17}"><title>${xml(row.label)}</title>${xml(name)}</text>${slots}`
      top += rowHeight
      return out
    }).join('')
    const missing = side === 'baseline' ? !report.baseline.assignments.length : !result?.assignments.length
    return `<text x="${left}" y="${chartHeadingY}" font-size="20" font-weight="700">${xml(title)}</text><text x="${left}" y="${axisY}">${xml(analyticsTimeLabel(unit))}</text>${ticks}${schedule}${missing ? `<text x="${timeLeft}" y="${bodyY + 20}">此結果沒有可顯示的時段</text>` : ''}`
  }
  const text = provenance.map((line, index) => `<text x="${margin}" y="${79 + index * 22}">${xml(line)}</text>`).join('')
  const heading = grouping === 'visit' ? '排程甘特圖 · 依受檢者' : '排程甘特圖 · 依站點'
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}" role="img"><title>${xml(heading)}</title><desc>${xml(provenance.join('\n'))}</desc><rect width="100%" height="100%" fill="#f7f8f2"/><g fill="#17392d" font-family="Segoe UI, Microsoft JhengHei, sans-serif" font-size="13"><text x="${margin}" y="42" font-size="26" font-weight="700">${xml(heading)}</text>${text}${legend}${chart('baseline', margin, '一般派工甘特圖')}${chart('solver', margin + timelineWidth + chartGap, 'CP-SAT 甘特圖')}</g></svg>`
}
