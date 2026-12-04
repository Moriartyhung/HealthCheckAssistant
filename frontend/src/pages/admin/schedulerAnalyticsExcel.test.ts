import {readFileSync, writeFileSync} from 'node:fs'
import ExcelJS from 'exceljs'
import {describe, expect, it} from 'vitest'
import {analyticsStrategies, type AnalyticsReport} from '../../api/v2SchedulerAnalyticsApi'
import {strategyLabels} from '../../api/v2SchedulerDemoApi'
import {analyticsCsv} from './schedulerAnalyticsExport'
import {buildSchedulingAnalyticsWorkbook, writeSchedulingAnalyticsXlsx} from './schedulerAnalyticsExcel'

const archive = '../backend/src/main/resources/scheduler-analytics-saved'
const readReport = (path: string): AnalyticsReport => JSON.parse(readFileSync(path, 'utf8'))
const largeReportPath = process.env.ANALYTICS_LARGE_REPORT

describe('scheduling analytics Excel report', () => {
  it('round-trips six formatted worksheets and preserves the same source values as JSON and CSV', async () => {
    const report = readReport(`${archive}/ten-warm-30s-r2.json`)
    const original = JSON.stringify(report)
    const csv = analyticsCsv(report)
    const binary = await writeSchedulingAnalyticsXlsx(report, 10, '歷史測試')
    expect([...new Uint8Array(binary).subarray(0, 4)]).toEqual([0x50, 0x4B, 0x03, 0x04])
    const workbook = new ExcelJS.Workbook()
    await workbook.xlsx.load(binary)
    expect(workbook.worksheets.map(sheet => sheet.name)).toEqual([
      '實驗基本資訊', '最佳化成效摘要', '四種策略比較', '站點利用率', '求解與驗算證據', '完整排程明細',
    ])
    for (const sheet of workbook.worksheets) {
      expect(sheet.views[0]).toMatchObject({state: 'frozen', ySplit: 1})
      expect(sheet.getColumn(1).width).toBeGreaterThan(10)
      expect(sheet.getRow(1).height).toBe(32)
    }

    const basics = workbook.getWorksheet('實驗基本資訊')!
    expect(basics.getCell('B4').value).toBe('歷史測試')
    expect(basics.getCell('B5').value).toBe(10)
    expect(basics.getCell('B6').value).toBe(Object.keys(report.taskLabels).length)
    expect(basics.getCell('B9').value).toBe(.5)
    expect(basics.getCell('C9').value).toBe(30)
    expect(basics.getCell('B11').value).toBe('未測量')

    const summary = workbook.getWorksheet('最佳化成效摘要')!
    const objective = summary.getRow(4)
    expect(objective.getCell(3).value).toBe(31.5)
    expect(objective.getCell(4).value).toBe(1890)
    expect(objective.getCell(5).value).toBe(15)
    expect(objective.getCell(6).value).toBe(900)
    expect(objective.getCell(7).value).toBeCloseTo(.52381)
    expect(objective.getCell(8).value).toBe('已證明最佳')
    expect(summary.getCell('F2').value).toBe('未測量')

    const counters = workbook.getWorksheet('四種策略比較')!
    expect(counters.getCell('M1').value).toBe('人均健檢總耗時（原始秒）')
    expect(counters.getCell('N1').value).toBe('總移動時間（分鐘）')
    expect(counters.getCell('I5').value).toBe(900)
    expect(counters.getCell('J5').value).toBe(Number(report.strategies[0].metrics?.makespanSec) / 60)

    const proof = workbook.getWorksheet('求解與驗算證據')!
    expect(proof.getCell('B4').value).toBe('OPTIMAL')
    expect(proof.getCell('G4').value).toBe(900)
    expect(proof.getCell('H4').value).toBe(0)
    expect(proof.getCell('I4').value).toBe(Number(report.strategies[0].runtimeSec))
    expect(proof.getCell('J4').value).toBe('通過')
    expect(proof.getCell('L4').value).toBe('原始 CP-SAT')
    expect(proof.getCell('Q4').value).toBe(report.inputHash)
    expect(proof.getCell('R4').value).toBe('不適用')
    expect(csv).toContain('"OPTIMAL","PASSED","PASSED","900","900","0.000000000000","27.439630400000002"')

    const schedule = workbook.getWorksheet('完整排程明細')!
    const first = report.baseline.assignments[0]
    expect(schedule.rowCount).toBe(1 + report.baseline.assignments.length
      + report.strategies[0].assignments.length + report.strategies[0].selected.assignments.length)
    expect(schedule.getCell('D2').value).toBe(first.visitId)
    expect(schedule.getCell('G2').value).toBe(first.checkpointId)
    expect(schedule.getCell('J2').value).toBe(first.startSec)
    expect(schedule.getCell('N2').value).toBe(first.endSec - first.startSec)
    expect(JSON.stringify(report)).toBe(original)
    expect(analyticsCsv(report)).toBe(csv)
  })

  it('preserves negative and zero improvements and distinguishes an unavailable solve from an untested strategy', () => {
    const report = readReport(`${archive}/ten-cold-5s.json`)
    const waiting = report.strategies.find(row => row.strategy === 'MIN_TOTAL_WAITING_TIME')!
    const zero = report.strategies.find(row => row.strategy === 'MIN_TOTAL_TARDINESS')!
    const unknown = report.strategies.find(row => row.strategy === 'MIN_MAX_WAITING_TIME')!
    expect(waiting.improvementPercent.totalWaitingSec).toBeLessThan(0)
    zero.improvementPercent.totalTardinessSec = 0
    unknown.solverStatus = 'UNKNOWN'
    unknown.metrics = null
    unknown.objectiveValue = null
    unknown.bestBound = null
    unknown.relativeGap = null
    report.strategies = report.strategies.filter(row => row.strategy !== 'MIN_MAKESPAN')
    const workbook = buildSchedulingAnalyticsWorkbook(report)
    const summary = workbook.getWorksheet('最佳化成效摘要')!
    expect(summary.getCell('G2').value).toBe(Number(waiting.improvementPercent.totalWaitingSec) / 100)
    expect(summary.getCell('G2').font.color?.argb).toBe('FF9C383A')
    expect(summary.getCell('G5').value).toBe(0)
    expect(summary.getCell('G5').font.color?.argb).toBe('FF525B67')
    expect(summary.getCell('G3').value).toBe('未測量')
    expect(summary.getCell('G4').value).toBe('無有效解')
    const proof = workbook.getWorksheet('求解與驗算證據')!
    expect(proof.getCell('B4').value).toBe('UNKNOWN')
    expect(proof.getCell('G4').value).toBe('無有效解')
  })

  it.skipIf(!largeReportPath)('exports every baseline, original CP-SAT and selected assignment from the 100-person archive', async () => {
    const report = readReport(largeReportPath!)
    expect(report.source).toBe('SAVED')
    expect(Object.keys(report.visitLabels)).toHaveLength(100)
    const binary = await writeSchedulingAnalyticsXlsx(report, 100, '100 人暖啟動實測')
    const workbook = new ExcelJS.Workbook()
    await workbook.xlsx.load(binary)
    const schedule = workbook.getWorksheet('完整排程明細')!
    const expected = new Map<string, number>([['一般派工基準:不適用', report.baseline.assignments.length]])
    for (const key of analyticsStrategies) {
      const strategy = report.strategies.find(row => row.strategy === key)!
      expected.set(`原始 CP-SAT:${strategyLabels[key]}`, strategy.assignments.length)
      expected.set(`保底選擇:${strategyLabels[key]}`, strategy.selected.assignments.length)
    }
    const actual = new Map<string, number>()
    schedule.eachRow((row, number) => {
      if (number === 1) return
      const key = `${row.getCell(1).value}:${row.getCell(3).value}`
      actual.set(key, (actual.get(key) ?? 0) + 1)
      expect(row.getCell(10).type).toBe(ExcelJS.ValueType.Number)
      expect(row.getCell(12).type).toBe(ExcelJS.ValueType.Number)
    })
    expect(actual).toEqual(expected)
    expect(schedule.rowCount).toBe(5689)
    const target = process.env.ANALYTICS_LARGE_XLSX
    if (target) writeFileSync(target, Buffer.from(binary))
  }, 20_000)
})
