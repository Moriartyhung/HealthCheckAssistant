// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen, waitFor} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {MemoryRouter} from 'react-router-dom'
import {V2SessionsPage} from './V2SessionsPage'
import {App} from '../../App'
import {sessionResponse, sessionReadiness} from '../../test/sessionFixture'
import {StrictMode} from 'react'
beforeEach(() => {vi.stubEnv('DEV', true); vi.stubGlobal('fetch', vi.fn(async (url:string) => sessionResponse(url)))})
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs(); vi.restoreAllMocks()})
async function login() {
  const user = userEvent.setup()
  await user.type(screen.getByLabelText('測試帳號'), 'fixture-reader')
  await user.type(screen.getByLabelText('測試密碼'), 'fixture-only-password')
  await user.click(screen.getByRole('button', {name:'連線並查詢場次'}))
  return user
}
it('keeps the direct sessions route without a sidebar entry or an automatic request', () => {
  render(<MemoryRouter initialEntries={['/admin/v2/sessions']}><App/></MemoryRouter>)
  expect(screen.getByRole('heading', {name:'V2 場次查閱'})).toBeTruthy()
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(Array.from(nav.querySelectorAll('a'), link => link.getAttribute('href'))).toEqual(['/staff', '/patient', '/admin'])
  expect(fetch).not.toHaveBeenCalled()
})
it('loads list, detail and readiness, marks LIVE DRAFT as unopened and leaves unknown times empty', async () => {
  render(<V2SessionsPage/>); const user=await login()
  await user.click(await screen.findByRole('button', {name:'查看 FIXTURE-DRAFT'}))
  await screen.findByRole('heading', {name:'場次詳情：FIXTURE-DRAFT'})
  await screen.findByText(/規則版本尚未核可/)
  expect(screen.getByText(/站點容量尚未確認/)).toBeTruthy()
  expect(screen.getAllByText(/DRAFT — 尚未開場/).length).toBeGreaterThan(0)
  expect(screen.getByText(/LIVE 僅是資料模式/)).toBeTruthy()
  expect(screen.getAllByText('未提供').length).toBeGreaterThan(0)
  expect(vi.mocked(fetch).mock.calls.every(c=>c[1]?.method==='GET')).toBe(true)
  expect(vi.mocked(fetch).mock.calls).toHaveLength(3)
  expect(screen.queryByRole('button',{name:/建立|刪除|開場/})).toBeNull()
})
it('handles empty lists', async () => {
  vi.stubGlobal('fetch',vi.fn(async()=>new Response('{"items":[],"total":0,"page":0,"size":20}')))
  render(<V2SessionsPage/>); await login()
  await screen.findByText('沒有符合條件的場次。')
})
it.each([401,403,500])('shows safe list error %s and clears secret inputs', async status => {
  vi.stubGlobal('fetch',vi.fn(async()=>new Response('{"message":"private-detail"}',{status})))
  render(<V2SessionsPage/>); await login()
  await screen.findByRole('alert')
  expect(screen.queryByText('private-detail')).toBeNull()
  if(status===401) await waitFor(()=>expect(screen.getByRole('button',{name:'連線並查詢場次'})).toBeTruthy())
  else expect(screen.getByRole('button',{name:'重新查詢'})).toBeTruthy()
})
it.each([404,403,500])('keeps list usable when detail fails with %s', async status => {
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>url.includes('?') ? sessionResponse(url) : new Response('{}',{status})))
  render(<V2SessionsPage/>); const user=await login()
  await user.click(await screen.findByRole('button',{name:'查看 FIXTURE-DRAFT'}))
  await screen.findByRole('alert')
  expect(screen.getByRole('button',{name:'查看 FIXTURE-DRAFT'})).toBeTruthy()
  if(status===404) expect(screen.getByText(/找不到此場次/)).toBeTruthy()
})
it('does not treat a contradictory DRAFT readiness flag as ready for operation', async()=>{
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>url.endsWith('/readiness') ? new Response(JSON.stringify({...sessionReadiness,canOpen:true,schedulingReady:true})) : sessionResponse(url)))
  render(<V2SessionsPage/>);const user=await login()
  await user.click(await screen.findByRole('button',{name:'查看 FIXTURE-DRAFT'}))
  await screen.findByText('開場條件：尚未就緒')
  expect(screen.getByText('排程條件：尚未就緒')).toBeTruthy()
})
it('clears private queries and credentials on logout and requires a new identity on return',async()=>{
  const storage=vi.spyOn(Storage.prototype,'setItem')
  const page=render(<V2SessionsPage/>);const user=await login()
  await screen.findByRole('button',{name:'查看 FIXTURE-DRAFT'})
  await user.click(screen.getByRole('button',{name:'登出並清除'}))
  expect(screen.queryByRole('button',{name:'查看 FIXTURE-DRAFT'})).toBeNull()
  expect((screen.getByLabelText('測試密碼') as HTMLInputElement).value).toBe('')
  page.unmount(); render(<V2SessionsPage/>)
  expect(screen.getByRole('button',{name:'連線並查詢場次'})).toBeTruthy()
  expect(storage).not.toHaveBeenCalled()
})
it('aborts loading on unmount',async()=>{
  vi.stubGlobal('fetch',vi.fn(()=>new Promise<Response>(()=>{})))
  const page=render(<V2SessionsPage/>);await login()
  await screen.findByText('正在載入場次…')
  const signal=vi.mocked(fetch).mock.calls[0][1]?.signal
  page.unmount();expect(signal?.aborted).toBe(true)
})
it('clears identity on pagehide and disables production credential input',async()=>{
  render(<V2SessionsPage/>);await login()
  await screen.findByRole('button',{name:'查看 FIXTURE-DRAFT'})
  window.dispatchEvent(new Event('pagehide'))
  await waitFor(()=>expect(screen.getByRole('button',{name:'連線並查詢場次'})).toBeTruthy())
  cleanup();vi.stubEnv('DEV',false);render(<V2SessionsPage/>)
  expect(screen.queryByLabelText('測試密碼')).toBeNull()
})
it('supports search, status filters and server pagination without making up rows',async()=>{
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>{
    if(url.includes('page=1')) return new Response('{"items":[],"total":21,"page":1,"size":20}')
    const response=await sessionResponse(url).json()
    return new Response(JSON.stringify({...response,total:21}))
  }))
  render(<V2SessionsPage/>);const user=await login()
  await screen.findByRole('button',{name:'查看 FIXTURE-DRAFT'})
  await user.type(screen.getByLabelText('搜尋本頁代碼或規則版本'),'not-in-fixture')
  expect(screen.queryByRole('button',{name:'查看 FIXTURE-DRAFT'})).toBeNull()
  await user.clear(screen.getByLabelText('搜尋本頁代碼或規則版本'))
  await user.click(screen.getByRole('button',{name:'下一頁'}))
  await screen.findByText(/第 2 頁/)
  await user.selectOptions(screen.getByLabelText('場次狀態'),'OPEN')
  await waitFor(()=>expect(vi.mocked(fetch).mock.calls.some(c=>c[0]==='/api/v2/sessions?status=OPEN&page=0&size=20')).toBe(true))
})
it('survives StrictMode mount cleanup and keeps GETs working',async()=>{
  render(<StrictMode><V2SessionsPage/></StrictMode>);await login()
  await screen.findByRole('button',{name:'查看 FIXTURE-DRAFT'})
})
it('clears all data when the readiness request loses authentication',async()=>{
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>url.endsWith('/readiness') ? new Response('{}',{status:401}) : sessionResponse(url)))
  render(<V2SessionsPage/>);const user=await login()
  await user.click(await screen.findByRole('button',{name:'查看 FIXTURE-DRAFT'}))
  await screen.findByRole('button',{name:'連線並查詢場次'})
  expect(screen.queryByRole('heading',{name:'場次詳情：FIXTURE-DRAFT'})).toBeNull()
  expect(screen.getByRole('alert').textContent).toContain('認證失敗')
})
