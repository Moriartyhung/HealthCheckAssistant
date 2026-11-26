// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {cleanup, configure, render, screen, within} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter, Route, Routes} from 'react-router-dom'
import {App} from '../../App'
import DemoV2App from './DemoV2App'
import {createDemoVisitRepository} from './demoVisitRepository'

// 第一次延遲載入與記憶體查詢在較慢或忙碌的電腦上可能超過預設 1 秒／5 秒，放寬等待時間（不影響其他測試檔）。
configure({asyncUtilTimeout: 5000})
const SLOW = 30_000

const fetchSpy = vi.fn(async () => { throw new Error('V2 Demo must never call fetch') })
beforeEach(() => {fetchSpy.mockClear(); vi.stubGlobal('fetch', fetchSpy)})
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs()})

function renderDemo(path = '/demo/v2') {
  const repository = createDemoVisitRepository({now: () => new Date('2026-11-02T01:30:00Z')})
  return render(<MemoryRouter initialEntries={[path]}><Routes>
    <Route path="/demo/v2/*" element={<DemoV2App repository={repository}/>}/>
  </Routes></MemoryRouter>)
}
const disabled = (element: Element) => element.matches(':disabled')

it('always shows the demo banner and blocks registration for the DRAFT session', async () => {
  renderDemo()
  await screen.findByRole('heading', {name: '場次：DEMO-DRAFT'})
  expect(screen.getByRole('note', {name: 'Demo 模擬資料標示'}).textContent).toContain('非 Oracle 真實資料')
  expect(screen.getByText(/DRAFT（準備中）：不可登記受檢者/)).toBeTruthy()
  expect(screen.getByText(/規則版本尚未核可/)).toBeTruthy()
  expect(disabled(screen.getByRole('button', {name: '登記受檢者'}))).toBe(true)
  expect(await screen.findByText('DRAFT 場次沒有受檢者登記。')).toBeTruthy()
  expect(fetchSpy).not.toHaveBeenCalled()
}, SLOW)

it('disables the registration form and station operations for DRAFT', async () => {
  renderDemo('/demo/v2/register?session=DEMO-S1')
  await screen.findByText('此場次不可登記（DRAFT 或未就緒），表單已停用')
  expect(disabled(screen.getByLabelText('受檢者'))).toBe(true)
  expect(disabled(screen.getByRole('button', {name: '下一步：確認登記內容'}))).toBe(true)
  cleanup()
  renderDemo('/demo/v2/station?session=DEMO-S1')
  await screen.findByText(/此場次不可執行檢查/)
  expect(disabled(screen.getByLabelText('站點'))).toBe(true)
  expect(fetchSpy).not.toHaveBeenCalled()
}, SLOW)

it('labels the simulated OPEN session as demo-only and lists the seeded visit progress', async () => {
  renderDemo('/demo/v2?session=DEMO-S2')
  await screen.findByRole('heading', {name: '場次：DEMO-OPEN'})
  expect(screen.getByText(/不代表 Oracle 中已有可營運場次/)).toBeTruthy()
  const row = (await screen.findByText('DEMO-P02')).closest('tr')!
  expect(within(row).getByText('2 / 5')).toBeTruthy()
  expect(within(row).getByText('已報到')).toBeTruthy()
}, SLOW)

it('walks register → check-in → station work → finish entirely in memory', async () => {
  const user = userEvent.setup()
  renderDemo('/demo/v2/register?session=DEMO-S2')
  await screen.findByRole('option', {name: 'DEMO-P01 示範甲'})
  await user.selectOptions(screen.getByLabelText('受檢者'), 'DEMO-P01')
  await user.click(screen.getByRole('checkbox', {name: '抽血（示範）'}))
  expect(screen.getByText(/報到服務（示範）（首站服務）、離場服務（示範）（末站服務）/)).toBeTruthy()
  await user.click(screen.getByRole('button', {name: '下一步：確認登記內容'}))
  await user.click(screen.getByRole('button', {name: '確認登記（模擬）'}))
  await screen.findByRole('heading', {name: '登記成功（模擬）'})
  expect(screen.getByText(/共 3 個檢查項目/)).toBeTruthy()

  await user.click(screen.getByRole('link', {name: '查看檢查進度'}))
  await screen.findByRole('heading', {name: '檢查進度：示範甲'})
  expect(screen.getByText('必做項目完成 0 / 3（0%）')).toBeTruthy()
  expect(screen.getByText('尚無執行紀錄。沒有執行紀錄的項目不顯示開始時間或站點。')).toBeTruthy()
  await user.click(screen.getByRole('button', {name: '報到（模擬）'}))
  await screen.findByRole('button', {name: '結束受檢（模擬）'})
  expect(disabled(screen.getByRole('button', {name: '結束受檢（模擬）'}))).toBe(true)

  await user.click(screen.getByRole('link', {name: '前往站點作業'}))
  await screen.findByRole('heading', {name: '站點作業（Demo）'})
  await user.click(await screen.findByRole('button', {name: /示範甲/}))
  for (const checkpoint of ['DEMO-C1', 'DEMO-C3', 'DEMO-C5']) {
    await user.selectOptions(screen.getByLabelText('站點'), checkpoint)
    await user.click(await screen.findByRole('button', {name: '排入此站'}))
    await user.click(await screen.findByRole('button', {name: '開始檢查'}))
    await user.click(await screen.findByRole('button', {name: '完成檢查'}))
    await screen.findByText('已完成', {selector: 'span'})
  }

  await user.click(screen.getByRole('link', {name: '場次與受檢者'}))
  const row = (await screen.findByText('DEMO-P01')).closest('tr')!
  expect(within(row).getByText('3 / 3')).toBeTruthy()
  await user.click(within(row).getByRole('link', {name: '查看 DEMO-P01 的檢查進度'}))
  await screen.findByText('必做項目完成 3 / 3（100%）')
  await user.click(screen.getByRole('button', {name: '結束受檢（模擬）'}))
  await screen.findByText('已完成', {selector: '.v2-visit-status'})
  expect(fetchSpy).not.toHaveBeenCalled()
}, SLOW)

it('shows provisional rule errors instead of pretending success', async () => {
  const user = userEvent.setup()
  renderDemo('/demo/v2/station?session=DEMO-S2')
  await user.click(await screen.findByRole('button', {name: /示範乙/}))
  await user.selectOptions(screen.getByLabelText('站點'), 'DEMO-C5')
  await user.click(await screen.findByRole('button', {name: '排入此站'}))
  expect((await screen.findByRole('alert')).textContent).toContain('其他必做項目完成後才能進行末站服務（暫定規則）')
}, SLOW)

it('is not routed or linked unless the demo mode is explicitly enabled', () => {
  render(<MemoryRouter initialEntries={['/demo/v2']}><App/></MemoryRouter>)
  expect(screen.getByRole('heading', {name: '找不到此頁面'})).toBeTruthy()
  expect(document.querySelector('a[href="/demo/v2"]')).toBeNull()
  expect(fetchSpy).not.toHaveBeenCalled()
}, SLOW)

it('keeps the lazy V2 Demo route accessible in demo mode with only roles in the sidebar', async () => {
  vi.stubEnv('VITE_USE_MSW', 'true'); vi.stubEnv('VITE_V2_DEMO', 'true')
  render(<MemoryRouter initialEntries={['/demo/v2']}><App/></MemoryRouter>)
  await screen.findByRole('heading', {name: '場次：DEMO-DRAFT'})
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(Array.from(nav.querySelectorAll('a'), link => link.getAttribute('href'))).toEqual(['/staff', '/patient', '/admin'])
  expect(fetchSpy).not.toHaveBeenCalled()
}, SLOW)
