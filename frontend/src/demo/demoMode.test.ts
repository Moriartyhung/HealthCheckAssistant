import {afterEach, expect, it, vi} from 'vitest'
import {v2DemoEnabled} from './demoMode'

afterEach(() => vi.unstubAllEnvs())
function stub(dev: boolean, msw: string, demo: string) {
  vi.stubEnv('DEV', dev); vi.stubEnv('VITE_USE_MSW', msw); vi.stubEnv('VITE_V2_DEMO', demo)
}

it('is enabled only for Vite dev + MSW mock mode + explicit VITE_V2_DEMO=true', () => {
  stub(true, 'true', 'true')
  expect(v2DemoEnabled()).toBe(true)
})
it.each([
  ['production build', false, 'true', 'true'],
  ['real API mode', true, 'false', 'true'],
  ['ordinary V1 mock mode', true, 'true', ''],
  ['a non-exact flag value', true, 'true', 'TRUE'],
])('stays disabled in %s', (_name, dev, msw, demo) => {
  stub(dev, msw, demo)
  expect(v2DemoEnabled()).toBe(false)
})
