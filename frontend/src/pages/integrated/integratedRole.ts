
import {useOutletContext} from 'react-router-dom'
import type {IntegratedDemoApi, IntegratedDemoView} from '../../api/v2SchedulerIntegratedDemoApi'

export interface IntegratedRoleContext {
  api: IntegratedDemoApi
  view: IntegratedDemoView
  refresh: () => Promise<void>
  fetching: boolean
  fetchedAt: number
}

export function useIntegratedRole() {
  return useOutletContext<IntegratedRoleContext | null>()
}

const clock = new Intl.DateTimeFormat('zh-TW', {
  timeZone:'Asia/Taipei', hour:'2-digit', minute:'2-digit', second:'2-digit', hourCycle:'h23',
})

export function integratedTime(epochAt: string, seconds: number) {
  return clock.format(Date.parse(epochAt) + seconds * 1_000)
}

export function integratedCommandError(error: Error | null) {
  if (!error || !('code' in error)) return error
  if (error.code === 'STALE_PLAN') return new Error('展示排程版本已變更，請重新判斷。')
  if (error.code === 'CODE_ALREADY_USED') return new Error('確認碼已使用。')
  return error
}
