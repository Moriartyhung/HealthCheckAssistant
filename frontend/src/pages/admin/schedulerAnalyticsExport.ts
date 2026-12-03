import type {AnalyticsMetric, AnalyticsReport} from '../../api/v2SchedulerAnalyticsApi'

const metrics: AnalyticsMetric[] = [
  'totalWaitingSec', 'averageWaitingSec', 'maxWaitingSec', 'makespanSec', 'averageVisitDurationSec',
  'totalTravelSec', 'averageTravelSec', 'totalTardinessSec', 'tardyVisits',
]
type Cell = number | string | null | undefined
function escapeCsv(value: Cell) {
  let text = value == null ? '' : String(value)
  if (/^[=+@\t\r\n-]/.test(text) && !/^-?\d+(?:\.\d+)?$/.test(text)) text = "'" + text
  return '"' + text.replaceAll('"', '""') + '"'
}

export function analyticsCsv(report: AnalyticsReport) {
  const metadata = [report.scenarioId, report.inputHash, report.mode, report.solverLimits.wallTimeSec,
    report.solverLimits.numWorkers, report.solverLimits.randomSeed, report.solverLimits.maxDeterministicTime, report.recordedAt, report.elapsedSec, report.source]
  const headings = ['scenarioId', 'inputHash', 'mode', 'solverBudgetSec', 'numWorkers', 'randomSeed', 'maxDeterministicTime', 'recordedAt',
    'batchElapsedSec', 'reportSource', 'rowType', 'strategy', 'resultSource', 'solverStatus', 'javaValidation',
    'hardConstraintValidation', 'objectiveValueSec', 'bestBoundSec', 'relativeGap', 'runtimeSec', 'stationId',
    'stationName', 'stationUtilizationPercent', 'utilizationChangePoints',
    ...metrics, ...metrics.map(key => key + 'ImprovementPercent')]
  const rows: Cell[][] = [headings]
  const append = (fields: Cell[], values: Partial<Record<AnalyticsMetric, Cell>> | null,
                  improvements?: Record<string, Cell>) =>
    rows.push([...metadata, ...fields, ...metrics.map(key => values?.[key]), ...metrics.map(key => improvements?.[key])])
  const baseline = report.baseline
  append(['SCHEDULE', '', 'GENERAL_DISPATCH', baseline.status, baseline.javaValidation,
    baseline.hardConstraintValidation, '', '', '', '', '', '', '', ''], baseline.metrics)
  for (const row of report.strategies) {
    append(['SCHEDULE', row.strategy, 'CP_SAT', row.solverStatus, row.javaValidation, row.hardConstraintValidation,
      row.objectiveValue, row.bestBound, row.relativeGap, row.runtimeSec, '', '', '', ''], row.metrics, row.improvementPercent)
    const validationSource = row.selected.source === 'GENERAL_DISPATCH' ? baseline
      : row.selected.source === 'CP_SAT' ? row : null
    append(['SELECTION', row.strategy, row.selected.source, '', validationSource?.javaValidation,
      validationSource?.hardConstraintValidation,
      row.selected.objective, '', '', '', '', '', '', ''], row.selected.metrics)
  }
  for (const [station, rate] of Object.entries(baseline.metrics?.stationUtilizationPercent ?? {})) {
    append(['STATION', '', 'GENERAL_DISPATCH', '', baseline.javaValidation, baseline.hardConstraintValidation,
      '', '', '', '', station, report.stationLabels?.[station], rate, ''], null)
  }
  for (const row of report.strategies) {
    for (const [station, rate] of Object.entries(row.metrics?.stationUtilizationPercent ?? {})) {
      append(['STATION', row.strategy, 'CP_SAT', row.solverStatus, row.javaValidation, row.hardConstraintValidation,
        '', '', '', '', station, report.stationLabels?.[station], rate, row.utilizationChangePoints[station]], null)
    }
  }
  return '\uFEFF' + rows.map(row => row.map(escapeCsv).join(',')).join('\r\n')
}

export function downloadAnalyticsFile(fileName: string, content: string, mime: string) {
  const url = URL.createObjectURL(new Blob([content], {type: mime}))
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
