// @vitest-environment jsdom
import {cleanup, fireEvent, render, screen, within} from '@testing-library/react'
import {afterEach, describe, expect, it} from 'vitest'
import type {AnalyticsAssignment, AnalyticsReport, AnalyticsStrategy} from '../../api/v2SchedulerAnalyticsApi'
import {SchedulerAnalyticsGantt, schedulingAnalyticsGanttSvg} from './SchedulerAnalyticsGantt'

afterEach(cleanup)

function fixture(visits: number, appointments = 1) {
  const slotSec = appointments === 1 ? 60 : 20
  const assignments: AnalyticsAssignment[] = Array.from({length:visits * appointments}, (_, index) => ({
    visitId:String(Math.floor(index / appointments) + 1), taskId:`task-${index + 1}`, checkpointId:'300',
    startSec:index * slotSec, endSec:(index + 1) * slotSec, orderNo:String(index % appointments + 1),
  }))
  const result: AnalyticsStrategy = {
    strategy:'MIN_MAKESPAN', solverStatus:'FEASIBLE', objectiveValue:visits * 60, bestBound:60,
    relativeGap:0.2, runtimeSec:'1.008', optimalityProven:false, javaValidation:'PASSED',
    hardConstraintValidation:'PASSED', errorCode:null, inputHash:'a'.repeat(64), metrics:null,
    baselineObjective:visits * 60, improvementPercent:{}, utilizationChangePoints:{},
    assignments:assignments.map(task => ({...task, checkpointId:'301', startSec:task.startSec + 15, endSec:task.endSec + 15})),
    selected:{source:'GENERAL_DISPATCH', objective:visits * 60, metrics:null, assignments},
  }
  const report: AnalyticsReport = {
    scenarioId:'integrated-scale-100', mode:'WARM', recordedAt:'2026-12-03T02:00:00.000Z', source:'SAVED',
    horizonSec:14400, inputHash:'a'.repeat(64),
    solverLimits:{wallTimeSec:90, numWorkers:1, randomSeed:42, maxDeterministicTime:null},
    baseline:{status:'COMPLETE', javaValidation:'PASSED', hardConstraintValidation:'PASSED', errorCode:null,
      inputHash:'a'.repeat(64), metrics:null, assignments, unassignedTaskIds:[]},
    strategies:[result],
    taskLabels:Object.fromEntries(assignments.map((task, index) => [task.taskId, index % 2 ? 'VISION' : 'BLOOD'])),
    visitLabels:Object.fromEntries(assignments.map(task => [task.visitId, `受檢者 ${task.visitId}`])),
  }
  return {report, result}
}

describe('analytics-only Gantt', () => {
  it('uses consistent exam colors and shared zoom, time units and scrolling', () => {
    const {report, result} = fixture(2)
    const {rerender} = render(<SchedulerAnalyticsGantt report={report} result={result} unit="minutes"/>)
    const left = screen.getByRole('region', {name:'一般派工甘特圖'})
    const right = screen.getByRole('region', {name:'CP-SAT 甘特圖'})
    const leftBlood = within(left).getByRole('button', {name:/抽血/})
    const rightBlood = within(right).getByRole('button', {name:/抽血/})
    expect(leftBlood.style.backgroundColor).toBe(rightBlood.style.backgroundColor)
    expect(leftBlood.style.backgroundColor).not.toBe(within(left).getByRole('button', {name:/視力/}).style.backgroundColor)
    expect(screen.getByRole('list', {name:'檢查類別圖例'}).textContent).toContain('視力')
    fireEvent.click(leftBlood)
    expect(screen.getByLabelText('檢查時段明細').textContent).toMatch(/抽血.*0.*1.*分鐘/s)
    fireEvent.change(screen.getByLabelText('時間軸縮放'), {target:{value:'3'}})
    expect(left.firstElementChild?.getAttribute('style')).toContain('1080px')
    expect(left.firstElementChild?.getAttribute('style')).toBe(right.firstElementChild?.getAttribute('style'))
    left.scrollLeft = 115
    left.scrollTop = 30
    fireEvent.scroll(left)
    expect(right.scrollLeft).toBe(115)
    expect(right.scrollTop).toBe(30)
    rerender(<SchedulerAnalyticsGantt report={report} result={result} unit="seconds"/>)
    expect(screen.getByLabelText('檢查時段明細').textContent).toMatch(/抽血.*60.*秒/s)
    fireEvent.click(rightBlood)
    const revised = {...result, assignments:result.assignments.map((task, index) => index === 0
      ? {...task, startSec:30, endSec:90} : task)}
    rerender(<SchedulerAnalyticsGantt report={report} result={revised} unit="seconds"/>)
    expect(screen.getByLabelText('檢查時段明細').textContent).toMatch(/抽血.*30.*90.*秒/s)
    fireEvent.click(screen.getByRole('button', {name:'依站點'}))
    expect(within(left).getByText('300')).toBeTruthy()
    expect(within(right).getByText('301')).toBeTruthy()
  })

  it('pages the 100-visit view and exports both complete schedules with provenance', () => {
    const {report, result} = fixture(100, 6)
    render(<SchedulerAnalyticsGantt report={report} result={result} unit="hours"/>)
    const left = screen.getByRole('region', {name:'一般派工甘特圖'})
    const right = screen.getByRole('region', {name:'CP-SAT 甘特圖'})
    expect(within(left).getAllByRole('button')).toHaveLength(72)
    expect(within(right).getAllByRole('button')).toHaveLength(72)
    fireEvent.click(screen.getByRole('button', {name:'下一頁'}))
    expect(within(left).getByText('受檢者 13')).toBeTruthy()
    expect(within(right).getByText('受檢者 13')).toBeTruthy()
    const svg = schedulingAnalyticsGanttSvg(report, result, 'hours', 'visit')
    const doc = new DOMParser().parseFromString(svg, 'image/svg+xml')
    expect(doc.querySelector('parsererror')).toBeNull()
    expect(doc.querySelectorAll('rect[data-task]')).toHaveLength(1200)
    expect(doc.querySelector('[data-task="task-600"] > title')?.textContent).toContain('視力')
    expect(doc.querySelector('desc')?.textContent).toContain(report.inputHash)
    expect(doc.querySelector('desc')?.textContent).toContain('FEASIBLE')
  })

  it('exposes the full station name in the row tooltip and appointment details', () => {
    const {report, result} = fixture(2)
    const name = '來源資料的完整健檢服務站點名稱'
    render(<SchedulerAnalyticsGantt report={{...report, stationLabels:{'300':name}}} result={result} unit="minutes"/>)
    fireEvent.click(screen.getByRole('button', {name:'依站點'}))
    const left = within(screen.getByRole('region', {name:'一般派工甘特圖'}))
    expect(left.getByText(`${name}（300）`).title).toBe(`${name}（300）`)
    expect(screen.getByText(/將滑鼠移至站點名稱/)).toBeTruthy()
    fireEvent.click(left.getByRole('button', {name:/抽血/}))
    expect(screen.getByLabelText('檢查時段明細').textContent).toContain(`${name}（300）`)
  })
})
