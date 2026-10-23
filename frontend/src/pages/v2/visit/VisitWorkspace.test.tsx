// @vitest-environment jsdom
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, configure, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {MemoryRouter, Route, Routes} from 'react-router-dom'
import {fromHttpStatus} from '../../../api/v2/v2Errors'
import type {VisitRepository} from '../../../api/v2/visitRepository'
import {createDemoVisitRepository} from '../../../demo/v2/demoVisitRepository'
import type {VisitDetail} from '../../../types/v2Visit'
import {VisitWorkspaceContext} from './visitContext'
import {VisitWorkspaceRoutes} from './VisitWorkspaceRoutes'

configure({asyncUtilTimeout: 5000})
const SLOW = 30_000
afterEach(() => {cleanup(); vi.unstubAllGlobals()})

function renderWith(repository: VisitRepository, path = '/w?session=DEMO-S2') {
  vi.stubGlobal('fetch', vi.fn())
  const client = new QueryClient({defaultOptions: {queries: {retry: false}, mutations: {retry: false}}})
  return render(<QueryClientProvider client={client}><VisitWorkspaceContext.Provider value={{repository, basePath: '/w', mode: 'official'}}>
    <MemoryRouter initialEntries={[path]}><Routes><Route path="/w/*" element={<VisitWorkspaceRoutes/>}/></Routes></MemoryRouter>
  </VisitWorkspaceContext.Provider></QueryClientProvider>)
}
/** 以 Demo 資料為基礎、指定方法回傳錯誤的測試替身（只在測試中使用）。 */
function failing(overrides: Partial<VisitRepository>): VisitRepository {
  return {...createDemoVisitRepository({now: () => new Date('2026-11-02T01:30:00Z')}), ...overrides}
}

it.each([
  [403, '權限不足'], [404, '找不到資料'], [409, '資料衝突'], [422, '資料不符合條件'], [500, '伺服器錯誤'], [0, '網路失敗'],
])('shows a clear %s state for the visit list', async (status, title) => {
  renderWith(failing({listVisits: () => Promise.reject(fromHttpStatus(status))}))
  expect((await screen.findByText(`${title}：`)).closest('[role="alert"]')).toBeTruthy()
}, SLOW)

it('shows an empty state and a session-list failure', async () => {
  renderWith(failing({listVisits: async () => []}))
  expect(await screen.findByText('沒有符合條件的受檢者。')).toBeTruthy()
  cleanup()
  renderWith(failing({listSessions: () => Promise.reject(fromHttpStatus(0))}))
  expect(await screen.findByText('網路失敗：')).toBeTruthy()
  cleanup()
  renderWith(failing({listSessions: async () => []}))
  expect(await screen.findByText('目前沒有可查看的場次。')).toBeTruthy()
}, SLOW)

it('searches, filters and paginates the visit list', async () => {
  const base = createDemoVisitRepository()
  const one = await base.getVisit('DEMO-V1')
  const many: VisitDetail[] = Array.from({length: 12}, (_, i) => ({...one, visitId: `V${i + 1}`, patientId: `PT-${String(i + 1).padStart(2, '0')}`,
    status: i % 3 === 0 ? 'PLANNED' : 'CHECKED_IN'}))
  const user = userEvent.setup()
  renderWith(failing({listVisits: async () => many, listPatients: async () => []}))
  expect(await screen.findByText('第 1 ／ 2 頁')).toBeTruthy()
  expect(screen.getAllByRole('link', {name: /的檢查進度$/})).toHaveLength(10)
  await user.click(screen.getByRole('button', {name: '下一頁'}))
  expect(screen.getAllByRole('link', {name: /的檢查進度$/})).toHaveLength(2)
  await user.type(screen.getByLabelText('搜尋病歷號或姓名'), 'PT-1')
  expect(screen.getAllByRole('link', {name: /的檢查進度$/}).map(link => link.getAttribute('aria-label')).sort()).toEqual(
    ['查看 PT-10 的檢查進度', '查看 PT-11 的檢查進度', '查看 PT-12 的檢查進度'])
  await user.clear(screen.getByLabelText('搜尋病歷號或姓名'))
  await user.selectOptions(screen.getByLabelText('依狀態篩選'), 'PLANNED')
  const rows = screen.getAllByRole('row').slice(1)
  expect(rows).toHaveLength(4)
  for (const row of rows) expect(within(row).getByText('已登記')).toBeTruthy()
  expect(screen.queryByText('第 1 ／ 2 頁')).toBeNull()
}, SLOW)

it('shows a conflict returned by a station command instead of pretending success', async () => {
  const user = userEvent.setup()
  renderWith(failing({queueTask: () => Promise.reject(fromHttpStatus(409, {code: 'STALE_ROW_VERSION'}))}), '/w/station?session=DEMO-S2')
  await screen.findByRole('option', {name: /抽血站/})
  await user.selectOptions(screen.getByLabelText('站點'), 'DEMO-C3')
  await user.type(screen.getByLabelText('受檢者登記編號'), 'DEMO-V1')
  await user.click(screen.getByRole('button', {name: '查詢'}))
  await user.click(await screen.findByRole('button', {name: '排入此站'}))
  const alert = await screen.findByText('資料衝突：')
  expect(alert.closest('[role="alert"]')?.textContent).toContain('STALE_ROW_VERSION')
  expect(screen.queryByText('排隊中')).toBeNull()
}, SLOW)
