// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { App } from '../../App'
import { V2ReadonlyPage } from './V2ReadonlyPage'
import { detail,fixtureResponse,version } from '../../test/v2Fixture'

beforeEach(()=>{vi.stubEnv('DEV',true);vi.stubGlobal('fetch',vi.fn(async(url:string)=>fixtureResponse(url)))})
afterEach(() => { cleanup(); vi.unstubAllGlobals();vi.unstubAllEnvs() })
async function login(draft=true) {
  const user=userEvent.setup()
  if(draft) await user.selectOptions(screen.getByLabelText('版本狀態'),'DRAFT')
  await user.type(screen.getByLabelText('測試帳號'),'test-reader')
  await user.type(screen.getByLabelText('測試密碼'),'fixture-only-long-secret')
  await user.click(screen.getByRole('button',{name:'連線並查詢'}))
  return user
}
it('keeps V2 rules directly accessible with only roles in the sidebar', () => {
  vi.stubGlobal('fetch', vi.fn())
  render(<MemoryRouter initialEntries={['/admin/v2']}><App/></MemoryRouter>)
  expect(screen.getByRole('heading', {name:'V2 規則查閱'})).toBeTruthy()
  expect(screen.getByRole('link', {name:'工作人員'}).getAttribute('href')).toBe('/staff')
  expect(screen.getByRole('link', {name:'受檢者'}).getAttribute('href')).toBe('/patient')
  expect(screen.getByRole('link', {name:'管理後台'}).getAttribute('href')).toBe('/admin')
  expect(fetch).not.toHaveBeenCalled()
  const nav = screen.getByRole('navigation', {name:'工作空間導覽'})
  expect(within(nav).getAllByRole('link').map(link => link.getAttribute('href'))).toEqual(['/staff', '/patient', '/admin'])
  expect(within(nav).getByRole('link',{name:'管理後台'}).getAttribute('aria-current')).toBe('page')
})
it('loads eight GET resources, exact teacher counts, DRAFT warning and preserved string IDs',async()=>{
  render(<V2ReadonlyPage/>); const user=await login()
  await screen.findByRole('heading',{name:`版本 ${version}`})
  expect(screen.getByText(/不可視為正式可排程/)).toBeTruthy()
  for(const label of ['檢查項目 28','Checkpoint 43','地點與樓層 5','Offering 對應 43','檢查規則 28','移動時間提示 4']) expect(screen.getByRole('button',{name:label})).toBeTruthy()
  expect(vi.mocked(fetch).mock.calls).toHaveLength(8)
  expect(vi.mocked(fetch).mock.calls.every(call=>call[1]?.method==='GET')).toBe(true)
  await user.click(screen.getByRole('button',{name:'Checkpoint 43'}))
  expect(screen.getByText('櫃檯1')).toBeTruthy()
  await user.type(screen.getByLabelText('搜尋資料'),'PET')
  expect(screen.getByText('顯示 1 / 43 筆')).toBeTruthy()
  expect(screen.getByRole('cell',{name:'未提供'})).toBeTruthy()
  await user.click(screen.getByRole('button',{name:'檢查規則 28'}))
  await user.selectOptions(screen.getByLabelText('分類篩選'),'強制')
  expect(screen.getByText('顯示 2 / 28 筆')).toBeTruthy()
})
it('defaults to explicit APPROVED and presents an empty result without querying DRAFT',async()=>{
  render(<V2ReadonlyPage/>);await login(false)
  await screen.findByText(/此狀態沒有規則版本/)
  expect(vi.mocked(fetch).mock.calls.map(call=>call[0])).toEqual(['/api/v2/rulesets?status=APPROVED'])
})
it.each([401,403,500])('shows safe HTTP %s feedback with no backend details',async status=>{
  vi.stubGlobal('fetch',vi.fn(async()=>new Response('{"message":"private-response-fixture"}',{status})))
  render(<V2ReadonlyPage/>);await login()
  await screen.findByRole('alert')
  expect(screen.queryByText('private-response-fixture')).toBeNull()
  expect((screen.getByLabelText('測試密碼') as HTMLInputElement).value).toBe('')
  if(status===401) expect(screen.queryByRole('button',{name:'重試查詢'})).toBeNull()
  else expect(screen.getByRole('button',{name:'重試查詢'})).toBeTruthy()
})
it('shows loading then discards credentials and data on logout, without browser storage',async()=>{
  const setLocal=vi.spyOn(Storage.prototype,'setItem')
  let resolve!:(value:Response)=>void
  vi.stubGlobal('fetch',vi.fn(()=>new Promise<Response>(done=>{resolve=done})))
  render(<V2ReadonlyPage/>);await login()
  expect(screen.getByRole('status').textContent).toContain('正在載入')
  resolve(fixtureResponse('/api/v2/rulesets?status=APPROVED'))
  await screen.findByRole('button',{name:'登出並清除'})
  await userEvent.click(screen.getByRole('button',{name:'登出並清除'}))
  expect((screen.getByLabelText('測試密碼') as HTMLInputElement).value).toBe('')
  expect(setLocal).not.toHaveBeenCalled();setLocal.mockRestore()
})
it('aborts pending requests on unmount and requires a fresh identity on return',async()=>{
  vi.stubGlobal('fetch',vi.fn(()=>new Promise<Response>(()=>{})))
  const page=render(<V2ReadonlyPage/>);await login()
  const signal=vi.mocked(fetch).mock.calls[0][1]?.signal
  page.unmount();expect(signal?.aborted).toBe(true)
  render(<V2ReadonlyPage/>);
  expect((screen.getByLabelText('測試密碼') as HTMLInputElement).value).toBe('')
  expect(screen.getByRole('button',{name:'連線並查詢'})).toBeTruthy()
})
it('clears the in-memory session on pagehide',async()=>{
  render(<V2ReadonlyPage/>);await login(false)
  await screen.findByRole('button',{name:'登出並清除'})
  window.dispatchEvent(new Event('pagehide'))
  await waitFor(()=>expect(screen.getByRole('button',{name:'連線並查詢'})).toBeTruthy())
})
it('clears stale tables before a failed refresh and recovers by retrying GET',async()=>{
  render(<V2ReadonlyPage/>);const user=await login()
  await screen.findByRole('heading',{name:`版本 ${version}`})
  vi.stubGlobal('fetch',vi.fn(async()=>new Response('{}',{status:500})))
  await user.click(screen.getByRole('button',{name:'重新查詢'}))
  await screen.findByRole('alert')
  expect(screen.queryByRole('heading',{name:`版本 ${version}`})).toBeNull()
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>fixtureResponse(url)))
  await user.click(screen.getByRole('button',{name:'重試查詢'}))
  await screen.findByRole('heading',{name:`版本 ${version}`})
})
it('distinguishes an empty collection from a failed request',async()=>{
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>url.endsWith('/travel-times')
    ? new Response(JSON.stringify({items:[],total:0,versionCode:version,rulesetStatus:'DRAFT',previewOnly:true})) : fixtureResponse(url)))
  render(<V2ReadonlyPage/>);const user=await login()
  await screen.findByRole('heading',{name:`版本 ${version}`})
  await user.click(screen.getByRole('button',{name:'移動時間提示 0'}))
  expect(screen.getByText('此分類沒有資料。')).toBeTruthy()
  expect(screen.queryByRole('alert')).toBeNull()
})
it('never presents DRAFT as schedulable even if readiness flags contradict its status',async()=>{
  vi.stubGlobal('fetch',vi.fn(async(url:string)=>url.endsWith('/'+version)
    ? new Response(JSON.stringify({...detail,schedulingReady:true,operationallyUsable:true})) : fixtureResponse(url)))
  render(<V2ReadonlyPage/>);await login()
  await screen.findByText('可排程：尚未就緒 · 可營運：尚未就緒')
  expect(screen.queryByText('API 回報可用')).toBeNull()
})
it('disables the login form in production builds',()=>{
  vi.stubEnv('DEV',false);render(<V2ReadonlyPage/>);
  expect(screen.getByRole('alert').textContent).toContain('正式建置不提供測試認證')
  expect(screen.queryByLabelText('測試密碼')).toBeNull();expect(fetch).not.toHaveBeenCalled()
})
