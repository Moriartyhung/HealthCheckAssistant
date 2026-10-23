import {expect, it} from 'vitest'

// 掃描 Demo 與 V2 前端資料層原始碼（不含測試檔），確認不會碰正式 API、帳密或瀏覽器儲存。
const sources = {
  ...import.meta.glob(['../**/*.{ts,tsx}', '!../**/*.test.{ts,tsx}'], {query: '?raw', import: 'default', eager: true}),
  ...import.meta.glob(['../../api/v2/*.ts', '!../../api/v2/*.test.ts'], {query: '?raw', import: 'default', eager: true}),
} as Record<string, string>

it('scans every demo and V2 data-layer source file', () => {
  const files = Object.keys(sources)
  expect(files.some(file => file.endsWith('demoVisitRepository.ts'))).toBe(true)
  expect(files.some(file => file.endsWith('visitRepository.ts'))).toBe(true)
  expect(files.some(file => file.endsWith('DemoStationPage.tsx'))).toBe(true)
})

it.each([
  ['fetch(', /\bfetch\s*\(/], ['XMLHttpRequest', /XMLHttpRequest/], ['axios', /axios/],
  ['/api/ URL', /['"`]\/api\//], ['official V2 API modules', /v2ReadonlyApi|v2SessionApi/], ['V1 API client', /api\/client/],
  ['MSW', /from ['"]msw/], ['browser storage', /localStorage|sessionStorage|indexedDB/], ['credentials', /Authorization|password|btoa\(/],
])('demo sources never use %s', (_name, pattern) => {
  const offenders = Object.entries(sources).filter(([, text]) => pattern.test(text)).map(([file]) => file)
  expect(offenders).toEqual([])
})

