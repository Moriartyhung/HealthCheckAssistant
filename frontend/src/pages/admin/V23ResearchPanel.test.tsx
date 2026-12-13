// @vitest-environment jsdom
import {fireEvent, render, screen, waitFor} from '@testing-library/react'
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup} from '@testing-library/react'
import {V23ResearchPanel, isSummary} from './V23ResearchPanel'

const summary = {
  generatedAt: '2026-12-09', environment: '雲端工作區 2 vCPU',
  lowerBounds: [{fixture: 'scale-100', visits: 100, makespanLowerBoundSec: 6645, bestMakespanSec: 6810, gapPercent: 2.4}],
  initial100: [{strategy: 'MIN_MAKESPAN', label: '場次完工', baseline: 7740, v22: {best: 7215, median: 7260, worst: 7365},
    v23: {best: 6810, median: 6825, worst: 6825}, v23Bound: '6645', v23Status: '可行'}],
  dynamic: [{size: '030', scenario: 'combined', label: 'C V2.3', makespanSec: 8884, totalWaitingSec: 91000, maxWaitingSec: 6244,
    tardyVisits: 12, replans: 14, appliedReplans: 4, nextStationChanged: 4, solveSecTotal: 19.1}],
  conclusions: ['結論一'],
}

afterEach(() => { cleanup(); vi.restoreAllMocks() })

it('accepts only the generated summary shape', () => {
  expect(isSummary(summary)).toBe(true)
  expect(isSummary({...summary, dynamic: null})).toBe(false)
  expect(isSummary(null)).toBe(false)
})

it('renders the bounds, the three-run table and the dynamic comparison from the generated file', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(JSON.stringify(summary), {status: 200}))
  render(<V23ResearchPanel source="/summary.json"/>)
  expect(globalThis.fetch).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', {name: '顯示 V2.3 研究成果'}))
  expect(await screen.findByText('結論一')).toBeTruthy()
  expect(screen.getByText('110.8 分')).toBeTruthy()
  expect(screen.getByText('2.4%')).toBeTruthy()
  expect(screen.getByText('113.5 分／113.8 分／113.8 分')).toBeTruthy()
  expect(screen.getByRole('columnheader', {name: '總等待'})).toBeTruthy()
  expect(screen.getByText('91,000 秒')).toBeTruthy()
  expect(screen.getByText('14（4）')).toBeTruthy()
})

it('says so plainly when the summary is missing', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('no', {status: 404}))
  render(<V23ResearchPanel source="/missing.json"/>)
  fireEvent.click(screen.getByRole('button', {name: '顯示 V2.3 研究成果'}))
  await waitFor(() => expect(screen.getByText('尚未產生研究摘要。')).toBeTruthy())
})
