import type {AnalyticsReport, AnalyticsStrategy} from '../../api/v2SchedulerAnalyticsApi'

export function escapeAnalyticsSvg(value: string | number) {
  return String(value).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&apos;')
}

export function analyticsSvgProvenance(report: AnalyticsReport, result?: AnalyticsStrategy) {
  const mode = report.mode === 'WARM' ? '暖啟動 (WARM)' : '冷啟動 (COLD)'
  const source = report.source === 'SAVED' ? '保存紀錄 (SAVED)' : '即時結果 (LIVE)'
  const execution = report.elapsedSec == null ? '不適用' : `${report.elapsedSec} s`
  const limits = report.solverLimits
  return [
    `情境 ${report.scenarioId} · ${source} · ${mode} · ${report.recordedAt}`,
    `求解設定 ${limits.wallTimeSec} s／策略 · seed ${limits.randomSeed} · worker ${limits.numWorkers} · deterministic limit ${limits.maxDeterministicTime ?? '不適用'} · 批次耗時 ${execution}`,
    `輸入雜湊 ${report.inputHash}`,
    `一般派工 ${report.baseline.status} · Java ${report.baseline.javaValidation} · 硬限制 ${report.baseline.hardConstraintValidation}`,
    result
      ? `CP-SAT ${result.strategy} · ${result.solverStatus} · Java ${result.javaValidation} · 硬限制 ${result.hardConstraintValidation} · 已證明最佳 ${result.optimalityProven ? '是' : '否'}`
      : 'CP-SAT 未測量',
    ...(result ? [`原始目標值 ${result.objectiveValue ?? '不適用'} s · 界限 ${result.bestBound ?? '不適用'} s · 差距 ${result.relativeGap ?? '不適用'} · 耗時 ${result.runtimeSec ?? '不適用'} s`,
      `保底來源 ${result.selected.source} · 保底目標 ${result.selected.objective ?? '不適用'} s`] : []),
  ]
}

export function downloadAnalyticsSvg(filename: string, contents: string) {
  const blob = new Blob([contents], {type:'image/svg+xml;charset=utf-8'})
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename.endsWith('.svg') ? filename : `${filename}.svg`
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
