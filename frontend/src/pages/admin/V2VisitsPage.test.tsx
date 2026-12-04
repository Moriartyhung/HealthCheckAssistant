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

const VISITS = '/api/v2/sessions/9007199254740993/visits?page=0&size=20'
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {status, headers: {'Content-Type': 'application/json'}})

it('uses the real session API, keeps DRAFT read-only and reads the Visit list through C02 (V2.1 W1)', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => url === VISITS
    ? json({sessionId: '9007199254740993', rulesetId: '99', versionCode: 'FIXTURE-RULESET', items: [], total: 0, page: 0, size: 20})
    : sessionResponse(url)))
  renderAt('/admin/v2/visits')
  await login()
  await screen.findByRole('heading', {name: '場次：FIXTURE-DRAFT'})
  expect(screen.getByText(/DRAFT（準備中）：不可登記受檢者/)).toBeTruthy()
  expect(screen.getByRole('button', {name: '登記受檢者'}).matches(':disabled')).toBe(true)
  await vi.waitFor(() => expect(vi.mocked(fetch).mock.calls.map(c => String(c[0]))).toContain(VISITS))
  const calls = vi.mocked(fetch).mock.calls
  expect(calls.map(c => String(c[0]))).toEqual(['/api/v2/sessions?page=0&size=20', VISITS])
  expect(new Headers((calls[1][1] as RequestInit).headers).get('Authorization')).toMatch(/^Basic /)
  expect(document.body.textContent).not.toMatch(/DEMO-|示範甲|模擬開場|此 API 尚未對正式 Web 開放（C02/)
}, SLOW)

it('shows a refused Visit list (no trusted scope) as a permission error and never falls back to demo data', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => url === VISITS
    ? json({code: 'FORBIDDEN', message: 'x', requestId: '00000000-0000-0000-0000-000000000000', details: []}, 403)
    : sessionResponse(url)))
  renderAt('/admin/v2/visits')
  await login()
  await vi.waitFor(() => expect(document.body.textContent).toContain('權限不足：目前帳號沒有執行此操作的權限。（FORBIDDEN）'))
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
