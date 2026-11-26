// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {cleanup, configure, render, screen} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter, Route, Routes} from 'react-router-dom'
import {App} from '../../App'
import {V2VisitsPage} from './V2VisitsPage'
import {sessionResponse} from '../../test/sessionFixture'

configure({asyncUtilTimeout: 5000})
const SLOW = 30_000
beforeEach(() => {vi.stubEnv('DEV', true); vi.stubGlobal('fetch', vi.fn(async (url: string) => sessionResponse(url)))})
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs()})

function renderAt(path: string) {
  return render(<MemoryRouter initialEntries={[path]}><Routes><Route path="/admin/v2/visits/*" element={<V2VisitsPage/>}/></Routes></MemoryRouter>)
}
async function login() {
  const user = userEvent.setup()
  await user.type(screen.getByLabelText('測試帳號'), 'fixture-reader')
  await user.type(screen.getByLabelText('測試密碼'), 'fixture-only-password')
  await user.click(screen.getByRole('button', {name: '連線並開啟受檢者作業'}))
  return user
}

it('uses the real session API, keeps DRAFT read-only and reports Visit APIs as not yet available', async () => {
  renderAt('/admin/v2/visits')
  await login()
  await screen.findByRole('heading', {name: '場次：FIXTURE-DRAFT'})
  expect(screen.getByText(/DRAFT（準備中）：不可登記受檢者/)).toBeTruthy()
  expect(screen.getByRole('button', {name: '登記受檢者'}).matches(':disabled')).toBe(true)
  expect(await screen.findByText(/此 API 尚未對正式 Web 開放（C02／V01/)).toBeTruthy()
  const urls = vi.mocked(fetch).mock.calls.map(c => String(c[0]))
  expect(urls).toEqual(['/api/v2/sessions?page=0&size=20'])
  expect(document.body.textContent).not.toMatch(/DEMO-|示範甲|模擬開場/)
}, SLOW)

it('keeps the registration form disabled for DRAFT and never falls back to demo data', async () => {
  renderAt('/admin/v2/visits/register')
  await login()
  await screen.findByText('此場次不可登記（DRAFT 或未就緒），表單已停用')
  expect(screen.getByRole('button', {name: '下一步：確認登記內容'}).matches(':disabled')).toBe(true)
  expect(await screen.findByText(/受檢者名冊無法取得/)).toBeTruthy()
  expect(document.body.textContent).not.toMatch(/DEMO-|示範/)
}, SLOW)

it('disables station operations for DRAFT', async () => {
  renderAt('/admin/v2/visits/station')
  await login()
  expect(await screen.findByText(/此場次不可執行檢查/)).toBeTruthy()
  expect(screen.getByLabelText('站點').matches(':disabled')).toBe(true)
}, SLOW)

it('clears credentials and data on logout', async () => {
  renderAt('/admin/v2/visits')
  const user = await login()
  await screen.findByRole('heading', {name: '場次：FIXTURE-DRAFT'})
  await user.click(screen.getByRole('button', {name: '登出並清除'}))
  expect(screen.queryByRole('heading', {name: '場次：FIXTURE-DRAFT'})).toBeNull()
  expect((screen.getByLabelText('測試帳號') as HTMLInputElement).value).toBe('')
}, SLOW)

it('keeps the direct visits route without a sidebar entry', () => {
  vi.stubGlobal('fetch', vi.fn())
  render(<MemoryRouter initialEntries={['/admin/v2/visits']}><App/></MemoryRouter>)
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(Array.from(nav.querySelectorAll('a'), link => link.getAttribute('href'))).toEqual(['/staff', '/patient', '/admin'])
  expect(screen.getByRole('heading', {name: 'V2 受檢者作業（正式 API）'})).toBeTruthy()
  expect(fetch).not.toHaveBeenCalled()
})
