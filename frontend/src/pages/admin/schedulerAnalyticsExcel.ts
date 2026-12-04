import ExcelJS, {type Cell, type CellValue, type Worksheet} from 'exceljs'
import {
  analyticsStrategies,
  type AnalyticsAssignment, type AnalyticsMetric, type AnalyticsReport, type AnalyticsStrategy,
} from '../../api/v2SchedulerAnalyticsApi'
import {strategyLabels, type SchedulerStrategy} from '../../api/v2SchedulerDemoApi'

const unmeasured = '未測量'
const unavailable = '無有效解'
const notApplicable = '不適用'
const minuteFormat = '#,##0.00'
const percentFormat = '+0.00%;-0.00%;0.00%'
const rateFormat = '0.00%'
const pointsFormat = '+0.00;-0.00;0.00'
const validationLabels = {PASSED: '通過', REJECTED: '未通過', NOT_RUN: '未執行'} as const
const selectionLabels = {GENERAL_DISPATCH: '一般派工', CP_SAT: '原始 CP-SAT', NONE: '無可選用排程'} as const

const objectives: Record<SchedulerStrategy, AnalyticsMetric> = {
  MIN_TOTAL_WAITING_TIME: 'totalWaitingSec',
  MIN_MAKESPAN: 'makespanSec',
  MIN_MAX_WAITING_TIME: 'maxWaitingSec',
  MIN_TOTAL_TARDINESS: 'totalTardinessSec',
}

const timeMetrics = [
  ['totalWaitingSec', '總等待時間'],
  ['averageWaitingSec', '平均等待時間'],
  ['maxWaitingSec', '最長等待時間'],
  ['makespanSec', '場次完工時間'],
  ['averageVisitDurationSec', '人均健檢總耗時'],
  ['totalTravelSec', '總移動時間'],
  ['averageTravelSec', '人均移動時間'],
  ['totalTardinessSec', '總逾期時間'],
] as const

function numeric(value: number | string | null | undefined, missing = unmeasured) {
  if (value == null || (typeof value === 'string' && value.trim() === '')) return missing
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : missing
}

function timeCells(value: number | string | null | undefined, missing = unmeasured) {
  const seconds = numeric(value, missing)
  return [typeof seconds === 'number' ? seconds / 60 : seconds, seconds]
}

function percent(value: number | string | null | undefined, missing: string) {
  const points = numeric(value, missing)
  return typeof points === 'number' ? points / 100 : points
}

function signedCell(cell: Cell, format: string, improvement: boolean) {
  if (typeof cell.value !== 'number') return
  cell.numFmt = format
  if (improvement) {
    const argb = cell.value > 0 ? 'FF276549' : cell.value < 0 ? 'FF9C383A' : 'FF525B67'
    cell.font = {bold: true, color: {argb}}
  }
}

function sheet(workbook: ExcelJS.Workbook, name: string, headers: string[], widths: number[], frozenColumns = 1) {
  const ws = workbook.addWorksheet(name, {
    views: [{state: 'frozen', ySplit: 1, xSplit: frozenColumns}],
    properties: {defaultRowHeight: 21, tabColor: {argb: 'FFA3B7A2'}},
  })
  ws.columns = widths.map(width => ({width}))
  const header = ws.addRow(headers)
  header.height = 32
  header.eachCell(cell => {
    cell.font = {bold: true, color: {argb: 'FFFFFFFF'}}
    cell.fill = {type: 'pattern', pattern: 'solid', fgColor: {argb: 'FF3A594A'}}
    cell.alignment = {vertical: 'middle', wrapText: true}
  })
  return ws
}

function addRow(ws: Worksheet, values: CellValue[]) {
  const row = ws.addRow(values)
  row.height = 22
  row.eachCell(cell => {
    cell.alignment = {vertical: 'middle', wrapText: typeof cell.value === 'string'}
    if (row.number % 2 === 0) cell.fill = {type: 'pattern', pattern: 'solid', fgColor: {argb: 'FFF0F4ED'}}
  })
  return row
}

function noValue(strategy: AnalyticsStrategy | undefined) {
  return !strategy ? unmeasured : strategy.metrics ? notApplicable : unavailable
}

function optimality(strategy: AnalyticsStrategy | undefined) {
  if (!strategy) return unmeasured
  if (strategy.solverStatus === 'OPTIMAL' && strategy.optimalityProven
    && strategy.javaValidation === 'PASSED' && strategy.hardConstraintValidation === 'PASSED') return '已證明最佳'
  return strategy.metrics ? '尚未證明最佳' : unavailable
}

export function buildSchedulingAnalyticsWorkbook(report: AnalyticsReport, visitCount?: number, recordLabel?: string) {
  const workbook = new ExcelJS.Workbook()
  const strategies = new Map(report.strategies.map(strategy => [strategy.strategy, strategy]))
  const stationName = (id: string) => report.stationLabels?.[id] || id
  const taskName = (id: string) => report.taskNames?.[id] || report.taskLabels[id] || id
  const visits = visitCount ?? Object.keys(report.visitLabels).length
  const tasks = new Set([...Object.keys(report.taskLabels), ...Object.keys(report.taskNames ?? {})])

  const basics = sheet(workbook, '實驗基本資訊', ['項目', '數值或說明', '原始秒數'], [32, 76, 18])
  const details: CellValue[][] = [
    ['情境名稱', visits > 0 ? `${visits} 人合成排程` : report.scenarioId],
    ['情境編號', report.scenarioId],
    ['實測紀錄名稱', recordLabel || notApplicable],
    ['受檢人數', visits || unmeasured],
    ['檢查數量', tasks.size || unmeasured],
    ['一般派工已指派檢查數', report.baseline.assignments.length],
    ['求解方式', report.mode === 'WARM' ? '暖啟動（WARM）' : '冷啟動（COLD）'],
    ['每策略求解預算（分鐘）', ...timeCells(report.solverLimits.wallTimeSec)],
    ['四策略合計求解預算（分鐘）', ...timeCells(report.solverLimits.wallTimeSec * analyticsStrategies.length)],
    ['整批實際耗時（分鐘）', ...timeCells(report.elapsedSec)],
    ['實驗時間', report.recordedAt],
    ['輸入雜湊', report.inputHash],
    ['隨機種子（seed）', numeric(report.solverLimits.randomSeed)],
    ['求解工作執行緒（worker）', numeric(report.solverLimits.numWorkers)],
    ['確定性求解限制', numeric(report.solverLimits.maxDeterministicTime, notApplicable)],
    ['資料來源', report.source === 'SAVED' ? '先前實測紀錄（SAVED）' : '即時比較（LIVE）'],
    ['實驗重複序號', numeric(report.experiment?.repetition)],
    ['一般派工執行狀態', report.baseline.status],
    ['一般派工 Java 獨立驗算', validationLabels[report.baseline.javaValidation]],
    ['一般派工硬限制驗算', validationLabels[report.baseline.hardConstraintValidation]],
  ]
  for (const values of details) {
    const row = addRow(basics, values)
    if (values.length === 3) row.getCell(2).numFmt = minuteFormat
  }

  const summary = sheet(workbook, '最佳化成效摘要', [
    '最佳化目標', '策略代碼', '一般派工（分鐘）', '一般派工（原始秒）', 'CP-SAT（分鐘）',
    'CP-SAT（原始秒）', '改善率', '最佳性', 'Java 獨立驗算', '硬限制驗算',
  ], [27, 31, 19, 19, 19, 19, 17, 22, 18, 18])

  const metrics = sheet(workbook, '四種策略比較', [
    '排程來源', '策略', '狀態',
    ...timeMetrics.flatMap(([, label]) => [`${label}（分鐘）`, `${label}（原始秒）`]), '逾期人數',
  ], [19, 28, 18, ...timeMetrics.flatMap(() => [21, 21]), 14])

  const metricRow = (source: string, label: string, status: string,
    values: AnalyticsReport['baseline']['metrics'], missing: string) => {
    const row = addRow(metrics, [source, label, status,
      ...timeMetrics.flatMap(([key]) => timeCells(values?.[key], missing)), numeric(values?.tardyVisits, missing)])
    timeMetrics.forEach((_, index) => { row.getCell(index * 2 + 4).numFmt = minuteFormat })
  }
  metricRow('一般派工', notApplicable, report.baseline.status, report.baseline.metrics, unavailable)

  for (const key of analyticsStrategies) {
    const strategy = strategies.get(key)
    const missing = noValue(strategy)
    const objective = objectives[key]
    const label = strategyLabels[key]
    const java = strategy ? validationLabels[strategy.javaValidation] : unmeasured
    const hard = strategy ? validationLabels[strategy.hardConstraintValidation] : unmeasured
    const baselineMissing = report.baseline.metrics ? unmeasured : unavailable
    const baselineValue = strategy?.baselineObjective ?? report.baseline.metrics?.[objective]
    const improvement = strategy?.metrics && report.baseline.metrics ? strategy.improvementPercent[objective] : undefined
    const summaryRow = addRow(summary, [label, key, ...timeCells(baselineValue, baselineMissing),
      ...timeCells(strategy?.objectiveValue, missing),
      percent(improvement, missing), optimality(strategy), java, hard])
    for (const column of [3, 5]) summaryRow.getCell(column).numFmt = minuteFormat
    signedCell(summaryRow.getCell(7), percentFormat, true)
    metricRow('原始 CP-SAT', label, strategy?.solverStatus ?? unmeasured, strategy?.metrics ?? null, missing)

  }

  const stations = sheet(workbook, '站點利用率', [
    '站點名稱', '站點編號', '策略', '一般派工利用率', '原始 CP-SAT 利用率', '差異（百分點）',
  ], [34, 20, 28, 22, 24, 20], 2)
  const baselineRates = report.baseline.metrics?.stationUtilizationPercent ?? {}
  const stationIds = new Set([...Object.keys(report.stationLabels ?? {}), ...Object.keys(baselineRates)])
  for (const strategy of report.strategies) {
    for (const id of Object.keys(strategy.metrics?.stationUtilizationPercent ?? {})) stationIds.add(id)
    for (const id of Object.keys(strategy.utilizationChangePoints)) stationIds.add(id)
  }
  for (const id of [...stationIds].sort((a, b) => a.localeCompare(b, 'zh-TW', {numeric: true}))) {
    for (const key of analyticsStrategies) {
      const strategy = strategies.get(key)
      const missing = noValue(strategy)
      const row = addRow(stations, [
        stationName(id), id, strategyLabels[key],
        percent(baselineRates[id], report.baseline.metrics ? notApplicable : unavailable),
        percent(strategy?.metrics?.stationUtilizationPercent[id], missing),
        numeric(strategy?.utilizationChangePoints[id], missing),
      ])
      row.getCell(4).numFmt = rateFormat
      row.getCell(5).numFmt = rateFormat
      signedCell(row.getCell(6), pointsFormat, false)
    }
  }

  const evidence = sheet(workbook, '求解與驗算證據', [
    '策略', '求解狀態', '最佳性', '目標值（分鐘）', '目標值（原始秒）', '最佳界限（分鐘）',
    '最佳界限（原始秒）', '相對差距', '求解耗時（秒）', 'Java 獨立驗算', '硬限制驗算',
    '保底選擇來源', '保底目標（分鐘）', '保底目標（原始秒）', '保底 Java 驗算', '保底硬限制驗算',
    '輸入雜湊', '錯誤代碼',
  ], [28, 18, 21, 17, 19, 19, 21, 17, 17, 18, 18, 22, 18, 19, 18, 18, 72, 24])
  for (const key of analyticsStrategies) {
    const strategy = strategies.get(key)
    const missing = noValue(strategy)
    const selection = strategy?.selected.source === 'GENERAL_DISPATCH' ? report.baseline
      : strategy?.selected.source === 'CP_SAT' ? strategy : undefined
    const selectionMissing = strategy ? unavailable : unmeasured
    const proof = addRow(evidence, [
      strategyLabels[key], strategy?.solverStatus ?? unmeasured, optimality(strategy),
      ...timeCells(strategy?.objectiveValue, missing), ...timeCells(strategy?.bestBound, missing),
      numeric(strategy?.relativeGap, missing), numeric(strategy?.runtimeSec),
      strategy ? validationLabels[strategy.javaValidation] : unmeasured,
      strategy ? validationLabels[strategy.hardConstraintValidation] : unmeasured,
      strategy ? selectionLabels[strategy.selected.source] : unmeasured,
      ...timeCells(strategy?.selected.objective, selectionMissing),
      selection ? validationLabels[selection.javaValidation] : selectionMissing,
      selection ? validationLabels[selection.hardConstraintValidation] : selectionMissing,
      strategy?.inputHash ?? unmeasured, strategy?.errorCode ?? (strategy ? notApplicable : unmeasured),
    ])
    for (const column of [4, 6, 13]) proof.getCell(column).numFmt = minuteFormat
    proof.getCell(8).numFmt = rateFormat
  }

  const schedule = sheet(workbook, '完整排程明細', [
    '排程來源', '保底選擇來源', '策略', '受檢者代碼', '檢查名稱', '檢查編號', '站點名稱', '站點編號',
    '開始（分鐘）', '開始（原始秒）', '結束（分鐘）', '結束（原始秒）', '持續時間（分鐘）', '持續時間（原始秒）',
  ], [20, 20, 28, 20, 35, 26, 32, 18, 16, 18, 16, 18, 20, 22], 3)
  const appendSchedule = (source: string, selected: string, label: string, assignments: AnalyticsAssignment[]) => {
    for (const assignment of assignments) {
      const {visitId, taskId, checkpointId, startSec, endSec} = assignment
      const row = addRow(schedule, [source, selected, label, visitId, taskName(taskId), taskId, stationName(checkpointId),
        checkpointId, ...timeCells(startSec), ...timeCells(endSec), ...timeCells(endSec - startSec)])
      for (const column of [9, 11, 13]) row.getCell(column).numFmt = minuteFormat
    }
  }
  appendSchedule('一般派工基準', notApplicable, notApplicable, report.baseline.assignments)
  for (const key of analyticsStrategies) {
    const strategy = strategies.get(key)
    if (!strategy) continue
    const label = strategyLabels[key]
    appendSchedule('原始 CP-SAT', notApplicable, label, strategy.assignments)
    appendSchedule('保底選擇', selectionLabels[strategy.selected.source], label, strategy.selected.assignments)
  }
  return workbook
}

export async function writeSchedulingAnalyticsXlsx(report: AnalyticsReport, visitCount?: number, recordLabel?: string) {
  const buffer = await buildSchedulingAnalyticsWorkbook(report, visitCount, recordLabel).xlsx.writeBuffer()
  return new Uint8Array(buffer).buffer
}

export async function downloadSchedulingAnalyticsExcel(report: AnalyticsReport, visitCount?: number, recordLabel?: string) {
  const bytes = await writeSchedulingAnalyticsXlsx(report, visitCount, recordLabel)
  const url = URL.createObjectURL(new Blob([bytes], {type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'}))
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = `${report.scenarioId}-${report.mode}.xlsx`
  document.body.append(anchor)
  anchor.click()
  anchor.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
