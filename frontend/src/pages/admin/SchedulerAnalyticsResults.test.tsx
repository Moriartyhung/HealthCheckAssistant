// @vitest-environment jsdom
import {readFileSync} from 'node:fs'
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, waitFor, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type {AnalyticsReport} from '../../api/v2SchedulerAnalyticsApi'
import {SchedulerAnalyticsResults} from './SchedulerAnalyticsResults'
import {formatAnalyticsTime} from './schedulerAnalyticsTime'

const report = JSON.parse(readFileSync(
  '../backend/src/main/resources/scheduler-analytics-saved/ten-warm-30s-r2.json', 'utf8')) as AnalyticsReport

afterEach(() => {cleanup(); vi.restoreAllMocks(); vi.unstubAllGlobals()})

it('rounds hours and minutes for display without changing second precision', () => {
  expect(formatAnalyticsTime(67.891, 'seconds')).toBe('67.891')
  expect(formatAnalyticsTime(67.891, 'minutes')).toBe('1.13')
  expect(formatAnalyticsTime(67.891, 'hours')).toBe('0.02')
  expect(formatAnalyticsTime(5400, 'hours')).toBe('1.5')
})

it('defines the selected objective and distinguishes solver evidence from validation', async () => {
  const user = userEvent.setup()
  render(<SchedulerAnalyticsResults report={report} visitCount={10} recordLabel={null} unit="minutes"/>)
  for (const [strategy, meaning] of [
    ['MIN_TOTAL_WAITING_TIME', '全體受檢者的累計等待時間。'],
    ['MIN_MAKESPAN', '從場次起點至最後一項檢查完成的時間。'],
    ['MIN_MAX_WAITING_TIME', '等待最久的受檢者之累計等待時間。'],
    ['MIN_TOTAL_TARDINESS', '全體受檢者超過各自截止時間的累計時間。'],
  ]) {
    await user.selectOptions(screen.getByLabelText('目前查看策略'), strategy)
    expect(within(screen.getByRole('tabpanel')).getByText(meaning)).toBeTruthy()
  }

  await user.click(screen.getByRole('tab', {name:'策略比較'}))
  expect(screen.getByRole('columnheader', {name:'總移動時間'})).toBeTruthy()
  expect(within(screen.getByRole('tabpanel')).getByText('總移動時間', {selector:'strong'})).toBeTruthy()
  await user.click(screen.getByRole('tab', {name:'求解證據'}))
  await user.click(screen.getByText('求解證據說明'))
  expect(await screen.findByText(/尚未證明最佳/)).toBeTruthy()
  expect(screen.getByText(/不等於證明無解/)).toBeTruthy()
  expect(screen.getByText(/不代表排程錯誤率/)).toBeTruthy()
  expect(screen.getByText(/不等於證明數學最佳性/)).toBeTruthy()
})

it('changes units and result panels while retaining the selected strategy', async () => {
  const user = userEvent.setup()
  const props = {report, visitCount: 10, recordLabel: null}
  const view = render(<SchedulerAnalyticsResults {...props} unit="minutes"/>)
  expect(screen.getByRole('tablist', {name:'分析結果'})).toBeTruthy()
  expect(within(screen.getByRole('tabpanel')).getByText('15 分鐘')).toBeTruthy()
  expect(screen.getByRole('tab', {name:'成效總覽'}).getAttribute('aria-selected')).toBe('true')

  await user.click(screen.getByRole('tab', {name:'策略比較'}))
  expect(screen.getByRole('table', {name:'一般派工與四種策略比較'})).toBeTruthy()
  await user.click(screen.getByRole('tab', {name:'求解證據'}))
  expect(within(screen.getByRole('tabpanel')).getAllByText('15 分鐘')).toHaveLength(3)
  expect(screen.getByText('27.440 秒')).toBeTruthy()
  view.rerender(<SchedulerAnalyticsResults {...props} unit="hours"/>)
  expect(screen.getByRole('tab', {name:'求解證據'}).getAttribute('aria-selected')).toBe('true')
  expect(within(screen.getByRole('tabpanel')).getAllByText('0.25 小時')).toHaveLength(3)
  expect(screen.getByText('27.440 秒')).toBeTruthy()

  await user.keyboard('{Home}')
  expect(screen.getByRole('tab', {name:'成效總覽'}).getAttribute('aria-selected')).toBe('true')
  expect((screen.getByLabelText('目前查看策略') as HTMLSelectElement).value).toBe('MIN_MAX_WAITING_TIME')
})

it('uses source-provided station labels and keeps unlabeled station numbers', async () => {
  const station = Object.keys(report.baseline.metrics!.stationUtilizationPercent)[0]
  const labelled = {...report, stationLabels:{[station]:'來源站點名稱'}}
  render(<SchedulerAnalyticsResults report={labelled} visitCount={10} recordLabel={null} unit="minutes"/>)
  await userEvent.setup().click(screen.getByRole('tab', {name:'站點分析'}))
  const stationTable = within(screen.getByRole('table', {name:'各站點利用率比較'}))
  expect(stationTable.getByText(`來源站點名稱（${station}）`)).toBeTruthy()
  expect(stationTable.getByText(Object.keys(report.baseline.metrics!.stationUtilizationPercent)[1])).toBeTruthy()
  expect(screen.getByText(/實際排入的資源秒數/)).toBeTruthy()
  expect(screen.getByRole('region', {name:'站點利用率比較圖'})).toBeTruthy()
})


it('preserves the original seconds and solver evidence in an SVG exported in hours', async () => {
  const user = userEvent.setup()
  const blobs: Blob[] = []
  const createUrl = vi.fn((blob: Blob) => {blobs.push(blob); return 'blob:analytics-test'})
  const revokeUrl = vi.fn()
  vi.stubGlobal('URL', class extends URL {
    static createObjectURL = createUrl
    static revokeObjectURL = revokeUrl
  })
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
  render(<SchedulerAnalyticsResults report={report} visitCount={10} recordLabel={null} unit="hours"/>)

  await user.click(screen.getByRole('tab', {name:'策略比較'}))
  await user.click(screen.getByRole('button', {name:'匯出比較圖 SVG'}))
  expect(createUrl).toHaveBeenCalledTimes(1)
  const markup = await new Promise<string>((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result))
    reader.onerror = () => reject(reader.error)
    reader.readAsText(blobs[0])
  })
  const svg = new DOMParser().parseFromString(markup, 'image/svg+xml')
  expect(svg.documentElement.localName).toBe('svg')
  expect(svg.documentElement.textContent).toContain('0.25 小時')
  const metadata = JSON.parse(svg.querySelector('metadata')!.textContent!)
  expect(metadata).toMatchObject({rawUnit:'seconds', solverStatus:'OPTIMAL', runtimeSec:report.strategies[0].runtimeSec,
    inputHash:report.inputHash, javaValidation:'PASSED', source:'SAVED'})
  expect(metadata.rows).toContainEqual({label:'最長等待時間', before:1890, after:900, max:1890})
  await waitFor(() => expect(revokeUrl).toHaveBeenCalledWith('blob:analytics-test'), {timeout:2000})
})
