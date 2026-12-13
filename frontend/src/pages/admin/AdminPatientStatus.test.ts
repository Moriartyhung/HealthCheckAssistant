import {expect, it} from 'vitest'
import {patientStatusText} from './AdminPage'

it('does not call a patient with nothing done yet "in progress"', () => {
  expect(patientStatusText({completedCount: 0, totalCount: 7})).toBe('未開始')
  expect(patientStatusText({completedCount: 1, totalCount: 7})).toBe('進行中')
  expect(patientStatusText({completedCount: 7, totalCount: 7})).toBe('已完成')
})
