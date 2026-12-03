import {readFileSync} from 'node:fs'
import {expect, it} from 'vitest'
import {formatAnalyticsTime} from './schedulerAnalyticsTime'
import {analyticsCsv} from './schedulerAnalyticsExport'
import type {AnalyticsReport} from '../../api/v2SchedulerAnalyticsApi'

it('converts presentation values while retaining source precision in the export', () => {
  expect(formatAnalyticsTime(90, 'minutes')).toBe('1.5')
  expect(formatAnalyticsTime(5400, 'hours')).toBe('1.5')
  expect(formatAnalyticsTime(undefined, 'seconds')).toBe('—')
  const report: AnalyticsReport = JSON.parse(readFileSync(
    '../backend/src/main/resources/scheduler-analytics-saved/ten-cold-5s.json', 'utf8'))
  const strategy = report.strategies[0]
  strategy.relativeGap = '0.333333333333'
  strategy.improvementPercent.makespanSec = -2.5
  if (!strategy.metrics) throw new Error('Expected archived metrics')
  strategy.metrics.averageWaitingSec = '60.123'
  report.elapsedSec = 31.253
  const before = JSON.stringify(report)
  const csv = analyticsCsv(report)
  expect(csv).toContain('"60.123"')
  expect(csv).toContain('"-2.5"')
  expect(csv).toContain('"0.333333333333"')
  expect(csv).toContain('"31.253"')
  expect(csv).toContain('"GENERAL_DISPATCH"')
  expect(JSON.stringify(report)).toBe(before)
})
