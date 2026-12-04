// @vitest-environment jsdom
import {afterEach, expect, it, vi} from 'vitest'
import {cleanup, configure, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {MemoryRouter, Route, Routes} from 'react-router-dom'
import {fromHttpStatus} from '../../../api/v2/v2Errors'
import type {VisitRepository} from '../../../api/v2/visitRepository'
import {createDemoVisitRepository} from '../../../demo/v2/demoVisitRepository'
import type {Visit, VisitPage} from '../../../types/v2Visit'
import {VisitWorkspaceContext} from './visitContext'
import {VisitWorkspaceRoutes} from './VisitWorkspaceRoutes'

configure({asyncUtilTimeout: 5000})
const SLOW = 30_000
afterEach(() => {cleanup(); vi.unstubAllGlobals()})

function renderWith(repository: VisitRepository, path = '/w?session=DEMO-S2', mode: 'demo' | 'official' = 'official') {
  vi.stubGlobal('fetch', vi.fn())
  const client = new QueryClient({defaultOptions: {queries: {retry: false}, mutations: {retry: false}}})
  return render(<QueryClientProvider client={client}><VisitWorkspaceContext.Provider value={{repository, basePath: '/w', mode}}>
    <MemoryRouter initialEntries={[path]}><Routes><Route path="/w/*" element={<VisitWorkspaceRoutes/>}/></Routes></MemoryRouter>
  </VisitWorkspaceContext.Provider></QueryClientProvider>)
}
/** 以 Demo 資料為基礎、指定方法回傳錯誤的測試替身（只在測試中使用）。 */
async function emptyVisits(id: string): Promise<VisitPage> {
  const parent = await createDemoVisitRepository().getSession(id)
  return {sessionId: id, rulesetId: parent.rulesetId, versionCode: parent.versionCode, items: [], total: 0, page: 0, size: 20}
}
function failing(overrides: Partial<VisitRepository>): VisitRepository {
  return {...createDemoVisitRepository({now: () => new Date('2026-11-02T01:30:00Z')}), ...overrides}
}

it.each([
  [401, '尚未認證'], [403, '權限不足'], [404, '找不到資料'], [409, '資料衝突'], [422, '資料不符合條件'], [500, '伺服器錯誤'], [0, '網路失敗'],
])('shows a clear %s state for the visit list', async (status, title) => {
  renderWith(failing({listVisits: () => Promise.reject(fromHttpStatus(status))}))
  expect((await screen.findByText(`${title}：`)).closest('[role="alert"]')).toBeTruthy()
}, SLOW)

it('shows an empty state and a session-list failure', async () => {
  renderWith(failing({listVisits: emptyVisits}))
  expect(await screen.findByText('沒有符合條件的受檢者。')).toBeTruthy()
  cleanup()
  renderWith(failing({listSessions: () => Promise.reject(fromHttpStatus(0))}))
  expect(await screen.findByText('網路失敗：')).toBeTruthy()
  cleanup()
  renderWith(failing({listSessions: async page => ({items: [], total: 0, page, size: 20})}))
  expect(await screen.findByText('目前沒有可查看的場次。')).toBeTruthy()
}, SLOW)

it('searches, filters and paginates the visit list', async () => {
  const base = createDemoVisitRepository()
  const one = await base.getVisit('DEMO-V1')
  const many: Visit[] = Array.from({length: 12}, (_, i) => ({...one, visitId: `V${i + 1}`, patientId: `PT-${String(i + 1).padStart(2, '0')}`,
    status: i % 3 === 0 ? 'PLANNED' : 'CHECKED_IN'}))
  const user = userEvent.setup()
  renderWith(failing({listVisits: async id => ({...await emptyVisits(id), items: many, total: many.length}), listTasks: async id => ({...await emptyVisits('DEMO-S2'), visitId: id, items: []}), listPatients: async () => []}))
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
  // 排入（D04）在正式模式屬 V2.1 待完成、按鈕停用；錯誤顯示以 Demo 模式驗證。
  renderWith(failing({queueTask: () => Promise.reject(fromHttpStatus(409, {code: 'STALE_ROW_VERSION'}))}), '/w/station?session=DEMO-S2', 'demo')
  await screen.findByRole('option', {name: /抽血站/})
  await user.selectOptions(screen.getByLabelText('站點'), 'DEMO-C3')
  await user.type(screen.getByLabelText('受檢者登記編號'), 'DEMO-V1')
  await user.click(screen.getByRole('button', {name: '查詢'}))
  await user.click(await screen.findByRole('button', {name: '排入此站'}))
  const alert = await screen.findByText('資料衝突：')
  expect(alert.closest('[role="alert"]')?.textContent).toContain('STALE_ROW_VERSION')
  expect(screen.queryByText('排隊中')).toBeNull()
}, SLOW)

it('disables station commands that are not open in official mode and never calls them', async () => {
  const queueTask = vi.fn(), startTask = vi.fn(), completeTask = vi.fn(), abortExecution = vi.fn()
  const user = userEvent.setup()
  renderWith(failing({queueTask, startTask, completeTask, abortExecution}), '/w/station?session=DEMO-S2')
  const note = await screen.findByRole('note', {name: '尚未開放的操作'})
  // V2.1 W1: P2／P3 are open for the Web but operated on the three-role staff page; here they stay disabled and unsent.
  expect(note.textContent).toContain('開始檢查（P2／D05）：此頁不提供，請在三角色工作人員頁操作')
  expect(note.textContent).toContain('完成檢查（P3／D07）：此頁不提供，請在三角色工作人員頁操作')
  expect(note.textContent).toContain('排入站點（D04）：尚未實作（V2.1 待完成（未取消））')
  expect(note.textContent).toContain('中止檢查（D08）：尚未實作（V2.1 待完成（未取消））')
  await screen.findByRole('option', {name: /抽血站/})
  await user.selectOptions(screen.getByLabelText('站點'), 'DEMO-C3')
  await user.type(screen.getByLabelText('受檢者登記編號'), 'DEMO-V1')
  await user.click(screen.getByRole('button', {name: '查詢'}))
  const queue = await screen.findByRole('button', {name: '排入此站'})
  expect((queue as HTMLButtonElement).disabled).toBe(true)
  await user.click(queue)
  for (const call of [queueTask, startTask, completeTask, abortExecution]) expect(call).not.toHaveBeenCalled()
  expect(fetch).not.toHaveBeenCalled()
}, SLOW)

/** 25 個場次（超過一頁 20 筆）的測試替身：listSessions 依頁回傳、getSession 依 ID 查詢。 */
async function manySessions() {
  const base = createDemoVisitRepository()
  const open = (await base.listSessions(0)).items.find(item => item.status === 'OPEN')!
  const all = Array.from({length: 25}, (_, i) => ({...open, sessionId: `S${i + 1}`, sessionCode: `CODE-${i + 1}`}))
  const getSession = vi.fn(async (id: string) => {
    const found = all.find(item => item.sessionId === id)
    if (!found) throw fromHttpStatus(404)
    return found
  })
  const listSessions = vi.fn(async (page: number) => ({items: all.slice(page * 20, page * 20 + 20), total: all.length, page, size: 20}))
  return {repo: failing({listSessions, getSession, listVisits: async id => ({sessionId: id, rulesetId: open.rulesetId, versionCode: open.versionCode, items: [], total: 0, page: 0, size: 20}), listPatients: async () => []}), listSessions, getSession}
}

it('pages through more than 20 sessions and lets the user select a later one', async () => {
  const {repo, listSessions} = await manySessions()
  const user = userEvent.setup()
  renderWith(repo, '/w')
  expect(await screen.findByText('場次第 1 ／ 2 頁（共 25 筆）')).toBeTruthy()
  expect(screen.getByRole('heading', {name: '場次：CODE-1'})).toBeTruthy()
  await user.click(screen.getByRole('button', {name: '下一頁場次'}))
  expect(await screen.findByText('場次第 2 ／ 2 頁（共 25 筆）')).toBeTruthy()
  expect(listSessions).toHaveBeenLastCalledWith(1)
  // 翻頁不會偷偷換掉已選場次
  expect(await screen.findByRole('heading', {name: '場次：CODE-1'})).toBeTruthy()
  await user.selectOptions(screen.getByLabelText('選擇場次'), 'S23')
  expect(await screen.findByRole('heading', {name: '場次：CODE-23'})).toBeTruthy()
}, SLOW)

it('loads a URL-selected session that is not on the first page', async () => {
  const {repo, getSession} = await manySessions()
  renderWith(repo, '/w?session=S24')
  expect(await screen.findByRole('heading', {name: '場次：CODE-24'})).toBeTruthy()
  expect(getSession).toHaveBeenCalledWith('S24')
  expect((screen.getByLabelText('選擇場次') as HTMLSelectElement).value).toBe('S24')
  expect(screen.queryByRole('heading', {name: '場次：CODE-1'})).toBeNull()
}, SLOW)

it('never falls back to another session when the URL-selected session cannot be found', async () => {
  const {repo} = await manySessions()
  renderWith(repo, '/w?session=S999')
  expect(await screen.findByText(/無法載入網址指定的場次（S999）/)).toBeTruthy()
  expect(screen.queryByRole('heading', {name: /^場次：/})).toBeNull()
  expect((screen.getByLabelText('選擇場次') as HTMLSelectElement).value).toBe('')
  expect(screen.queryByRole('link', {name: '登記受檢者'})).toBeNull()
}, SLOW)
