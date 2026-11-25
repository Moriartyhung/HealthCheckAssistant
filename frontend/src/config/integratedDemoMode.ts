import {v2LocalEnabled} from '../api/v2ReadonlyApi'

export const integratedDemoPath = '/demo/integrated'

export function integratedDemoEnabled(): boolean {
  return import.meta.env.VITE_SCHEDULER_INTEGRATED_ENABLED === 'true' && v2LocalEnabled()
}
