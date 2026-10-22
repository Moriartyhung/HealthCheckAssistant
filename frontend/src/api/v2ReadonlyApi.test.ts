// Newly authored fictitious patient name fixtures (2026-10-22); no real patient data.
// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createV2Reader, collections, v2LocalEnabled } from './v2ReadonlyApi'
beforeEach(()=>{vi.stubEnv('DEV',true)})
afterEach(()=>{vi.unstubAllGlobals();vi.unstubAllEnvs()})
const signal = () => new AbortController().signal
it('uses only relative V2 GET with UTF-8 Basic headers; no V1 base URL or cookies', async()=>{
  vi.stubEnv('VITE_API_BASE_URL','https://unrelated.invalid')
  const fetcher=vi.fn(async(_url:string,_options?:RequestInit)=>new Response('{"items":[],"total":0}'))
  vi.stubGlobal('fetch',fetcher)
  const reader=createV2Reader('檢查','fixture-only')
  await reader.list('DRAFT',signal())
  expect(fetcher.mock.calls[0][0]).toBe('/api/v2/rulesets?status=DRAFT')
  const options=fetcher.mock.calls[0][1] as RequestInit
  expect(options).toMatchObject({method:'GET',redirect:'error',credentials:'omit',cache:'no-store',referrerPolicy:'no-referrer'})
  expect((options.headers as Record<string,string>).Authorization).toMatch(/^Basic /)
})
it.each([401,403,500])('preserves HTTP %s without reflecting server message or arbitrary diagnostic IDs',async status=>{
  vi.stubGlobal('fetch',vi.fn(async()=>new Response(JSON.stringify({message:'sensitive-backend-fixture',requestId:'unsafe-fixture'}),{status})))
  const error=await createV2Reader('test','fixture-only').list('DRAFT',signal()).catch(value=>value)
  expect(error.status).toBe(status); expect(error.message.includes('sensitive')).toBe(false);expect(error.requestId).toBeUndefined()
})
it('fails closed outside development before sending any credentials',()=>{
  vi.stubEnv('DEV',false);vi.stubGlobal('fetch',vi.fn())
  expect(v2LocalEnabled()).toBe(false)
  expect(()=>createV2Reader('test','fixture-only')).toThrow()
  expect(fetch).not.toHaveBeenCalled()
})
it('disables Basic credential input in MSW demo mode',async()=>{
  vi.stubEnv('VITE_USE_MSW','true');vi.resetModules();vi.stubGlobal('fetch',vi.fn())
  const api=await import('./v2ReadonlyApi')
  expect(api.v2LocalEnabled()).toBe(false)
  expect(()=>api.createV2Reader('test','fixture-only')).toThrow()
  expect(fetch).not.toHaveBeenCalled()
})
it('rejects an inconsistent response instead of presenting a false empty success',async()=>{
  vi.stubGlobal('fetch',vi.fn(async()=>new Response('{"items":[],"total":28}')))
  await expect(createV2Reader('test','fixture-only').list('DRAFT',signal())).rejects.toMatchObject({status:500})
})
it('allows only the six known collection resources',async()=>{
  vi.stubGlobal('fetch',vi.fn())
  await expect(createV2Reader('test','fixture-only').collection('v','patients' as typeof collections[number],signal())).rejects.toMatchObject({status:400})
  expect(fetch).not.toHaveBeenCalled()
})
