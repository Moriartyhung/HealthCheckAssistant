import {expect, it} from 'vitest'
import type {ComparisonCandidate, ComparisonMetrics} from '../../api/v2OneClickApi'
import {
  barPercentages, baselineRow, buildRows, describeDelta, improvementPercent, markersByStrategy, relativeGain,
  objectiveText, solverResultText, validationText, WORSE_THAN_BASELINE,
} from './initialComparisonModel'

const metrics = (overrides: Partial<ComparisonMetrics> = {}): ComparisonMetrics => ({
  makespanSec: 4485, averageWaitingSec: 600, maxWaitingSec: 1800, totalWaitingSec: 9000, tardyVisits: 2,
  totalTardinessSec: 300, averageVisitDurationSec: 900, totalTravelSec: 200, averageTravelSec: 20,
  stationUtilizationPercent: {S001: 50}, ...overrides,
})

function candidate(strategy: string, version: string | null, measures: ComparisonMetrics | null, saved: number | null = null): ComparisonCandidate {
  return {
    candidateVersion: version, assignments: [],
    result: {
      strategy, objective: strategy, status: measures ? 'OPTIMAL' : 'SOLVER_ERROR', javaValidation: version ? 'PASSED' : 'NOT_RUN',
      errorCode: measures ? null : 'SOLVER_EXECUTION_FAILED', inputHash: 'a'.repeat(64), objectiveValue: null, bestBound: null,
      relativeGap: null, optimalityProven: !!measures, elapsedMs: 1, solverRuntimeSec: null, metrics: measures,
      makespanSavedSec: saved, improvementPercent: {},
    },
  }
}

it('marks the strategies that are best on each actual metric, and ties share a mark', () => {
  const rows = buildRows([
    candidate('GENERAL_DISPATCH', 'C0', metrics({makespanSec: 4485, averageWaitingSec: 600, maxWaitingSec: 1800, tardyVisits: 2})),
    candidate('MIN_MAKESPAN', 'C1', metrics({makespanSec: 4410, averageWaitingSec: 700, maxWaitingSec: 1500, tardyVisits: 2})),
    candidate('MIN_TOTAL_WAITING_TIME', 'C2', metrics({makespanSec: 4600, averageWaitingSec: 400, maxWaitingSec: 1500, tardyVisits: 1})),
  ])
  const marks = markersByStrategy(rows)
  // 最長等待 1500 為兩個方案並列，同分者都標記。
  expect(marks.MIN_MAKESPAN).toEqual(['整體完成最快', '最長等待最短'])
  expect(marks.MIN_TOTAL_WAITING_TIME).toEqual(expect.arrayContaining(['平均等待最短', '最長等待最短', '逾時最少']))
  expect(marks.GENERAL_DISPATCH).toBeUndefined()
})

it('does not mark failed or non-selectable rows', () => {
  const rows = buildRows([
    candidate('GENERAL_DISPATCH', 'C0', metrics({makespanSec: 5000})),
    candidate('MIN_MAKESPAN', null, metrics({makespanSec: 1})),
  ])
  expect(markersByStrategy(rows)).toEqual({GENERAL_DISPATCH: ['整體完成最快', '平均等待最短', '最長等待最短', '逾時最少']})
})

it('returns no markers when nothing can be compared', () => {
  expect(markersByStrategy(buildRows([candidate('MIN_MAKESPAN', null, null)]))).toEqual({})
})

it('reports a longer completion time as an increase, not a saving', () => {
  const base = metrics({makespanSec: 4485})
  const worse = metrics({makespanSec: 4600})
  const gain = relativeGain(base, worse)
  expect(gain?.makespanSec).toBe(-115)
  expect(describeDelta(gain!.makespanSec)).toBe('增加 1.9 分鐘')
})

it('does not invent a percentage when the baseline is zero or missing', () => {
  expect(improvementPercent(0, 10)).toBeNull()
  expect(improvementPercent(Number.NaN, 10)).toBeNull()
  expect(relativeGain(null, metrics())).toBeNull()
})

it('computes a percentage from the same baseline value', () => {
  expect(improvementPercent(600, 450)).toBeCloseTo(25)
})

it('finds the baseline row only when it has metrics', () => {
  const rows = buildRows([candidate('GENERAL_DISPATCH', null, null), candidate('MIN_MAKESPAN', 'C1', metrics())])
  expect(baselineRow(rows)).toBeUndefined()
  expect(baselineRow(buildRows([candidate('GENERAL_DISPATCH', 'C0', metrics())]))?.isBaseline).toBe(true)
})

it('scales bars on one shared maximum and leaves missing values empty', () => {
  expect(barPercentages([100, 50, null, 0])).toEqual([100, 50, null, 0])
  expect(barPercentages([null, null])).toEqual([null, null])
})

it('explains an unavailable strategy in plain words without the raw solver code', () => {
  const [row] = buildRows([candidate('MIN_MAX_WAITING_TIME', null, null)])
  expect(solverResultText({...row, solverStatus: 'UNKNOWN'})).toBe('在求解時間上限內未找到可行方案')
  expect(solverResultText(row)).toBe('求解過程發生錯誤，未產生方案')
})

it('carries the backend warm-start flag and defaults it to false', () => {
  const hinted = candidate('MIN_MAKESPAN', 'C1', metrics({makespanSec: 4410}))
  const rows = buildRows([{...hinted, result: {...hinted.result, warmStart: true}},
    candidate('MIN_MAX_WAITING_TIME', 'C2', metrics({makespanSec: 4500}))])
  expect(rows.map(row => row.warmStart)).toEqual([true, false])
})

it('carries the V2.3 engine label and keeps it null when the backend does not send one', () => {
  const engined = candidate('MIN_MAKESPAN', 'C1', metrics({makespanSec: 4410}))
  const rows = buildRows([{...engined, result: {...engined.result, engine: 'V2.3'}},
    candidate('MIN_MAX_WAITING_TIME', 'C2', metrics({makespanSec: 4500}))])
  expect(rows.map(row => row.engine)).toEqual(['V2.3', null])
})

it('describes the strategy objective against the baseline without inventing ratios', () => {
  const base = {objectiveMetric: 'totalTardinessSec', baselineObjectiveValue: 1470, objectiveScore: 0, objectiveImprovementPercent: 100}
  expect(objectiveText(base)).toBe('總逾時時間：基準 24.5 分鐘 → 此方案 0.0 分鐘（改善 100.0%）')
  expect(objectiveText({...base, baselineObjectiveValue: 0, objectiveScore: 0, objectiveImprovementPercent: null}))
    .toContain('與基準相同')
  expect(objectiveText({...base, objectiveScore: 1500, objectiveImprovementPercent: -2.041})).toContain('變差 2.0%')
  expect(objectiveText({...base, objectiveMetric: null})).toBeNull()
})

it('keeps a verified plan that loses to the baseline visible but not applicable', () => {
  const row = {isBaseline: false, selectable: false, solverStatus: 'FEASIBLE', errorCode: WORSE_THAN_BASELINE}
  expect(solverResultText(row)).toContain('不提供套用')
  expect(validationText('PASSED')).toBe('Java 驗算：通過')
  expect(validationText('NOT_RUN')).toContain('未執行')
})

it('shows solver runtime with one decimal', async () => {
  const {runtimeText} = await import('./InitialComparisonPanel')
  expect(runtimeText({solverRuntimeSec: '90.1755012', elapsedMs: 91_000})).toBe('90.2')
  expect(runtimeText({solverRuntimeSec: null, elapsedMs: 2_150})).toBe('2.1')
})
