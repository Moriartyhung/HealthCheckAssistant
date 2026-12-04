import {expect, it} from 'vitest'

// 掃描 Demo、共用受檢者作業頁與 V2 前端資料層原始碼（不含測試檔），確認不會直接碰網路、帳密或瀏覽器儲存。
// 正式 HTTP 實作（httpVisitRepository.ts、planStoreApi.ts、V2.1 W1 的 visitReadApi.ts）與端點清單（plannedEndpoints.ts）另外檢查：Demo 不得引用它們。
// P1–P4 的型別與驗證（planStoreContract.ts）不碰網路，屬資料層，一樣接受掃描。
const demo = import.meta.glob(['../**/*.{ts,tsx}', '!../**/*.test.{ts,tsx}'], {query: '?raw', import: 'default', eager: true}) as Record<string, string>
const shared = import.meta.glob(['../../pages/v2/visit/*.{ts,tsx}', '!../../pages/v2/visit/*.test.{ts,tsx}'], {query: '?raw', import: 'default', eager: true}) as Record<string, string>
const dataLayer = import.meta.glob(['../../api/v2/*.ts', '!../../api/v2/*.test.ts', '!../../api/v2/httpVisitRepository.ts', '!../../api/v2/planStoreApi.ts', '!../../api/v2/plannedEndpoints.ts', '!../../api/v2/visitReadApi.ts'], {query: '?raw', import: 'default', eager: true}) as Record<string, string>
const sources = {...demo, ...shared, ...dataLayer}

it('scans every demo, shared visit page and V2 data-layer source file', () => {
  const files = Object.keys(sources)
  for (const name of ['demoVisitRepository.ts', 'visitRepository.ts', 'StationPage.tsx', 'VisitRegisterPage.tsx', 'v2Errors.ts', 'planStoreContract.ts'])
    expect(files.some(file => file.endsWith(name))).toBe(true)
})

it.each([
  ['fetch(', /\bfetch\s*\(/], ['XMLHttpRequest', /XMLHttpRequest/], ['axios', /axios/],
  ['/api/ URL', /['"`]\/api\//], ['official V2 API modules', /v2ReadonlyApi|v2SessionApi/], ['V1 API client', /api\/client/],
  ['MSW', /from ['"]msw/], ['browser storage', /localStorage|sessionStorage|indexedDB/], ['credentials', /Authorization|password|btoa\(/],
])('demo and shared sources never use %s', (_name, pattern) => {
  const offenders = Object.entries(sources).filter(([, text]) => pattern.test(text)).map(([file]) => file)
  expect(offenders).toEqual([])
})

it('keeps demo code away from the official HTTP repository, and shared pages away from demo data', () => {
  expect(Object.entries(demo).filter(([, text]) => /httpVisitRepository|planStoreApi|visitReadApi|plannedEndpoints|pages\/admin/.test(text)).map(([file]) => file)).toEqual([])
  expect(Object.entries(shared).filter(([, text]) => /demo\/|demoData|demoVisitRepository/.test(text)).map(([file]) => file)).toEqual([])
})
