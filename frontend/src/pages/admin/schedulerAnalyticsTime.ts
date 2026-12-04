export type AnalyticsTimeUnit = 'seconds' | 'minutes' | 'hours'

export const analyticsTimeLabels: Record<AnalyticsTimeUnit, string> = {
  seconds: '秒', minutes: '分鐘', hours: '小時',
}

const secondsPerUnit: Record<AnalyticsTimeUnit, number> = {seconds: 1, minutes: 60, hours: 3600}
const secondsFormat = new Intl.NumberFormat('zh-TW', {maximumFractionDigits: 3})
const convertedTimeFormat = new Intl.NumberFormat('zh-TW', {maximumFractionDigits: 2})

export function analyticsTimeLabel(unit: AnalyticsTimeUnit) {
  return analyticsTimeLabels[unit]
}

export function formatAnalyticsTime(value: number | string | null | undefined, unit: AnalyticsTimeUnit) {
  if (value == null || !Number.isFinite(Number(value))) return '—'
  const format = unit === 'seconds' ? secondsFormat : convertedTimeFormat
  return format.format(Number(value) / secondsPerUnit[unit])
}
