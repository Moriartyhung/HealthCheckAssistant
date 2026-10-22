// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {createV2SessionReader} from './v2SessionApi'
import {sessionFixture, sessionResponse} from '../test/sessionFixture'
beforeEach(() => {vi.stubEnv('DEV', true); vi.stubGlobal('fetch', vi.fn(async (url: string) => sessionResponse(url)))})
afterEach(() => {vi.unstubAllGlobals(); vi.unstubAllEnvs()})
const signal = () => new AbortController().signal
it('uses only the three relative session GET routes and preserves large string IDs', async () => {
  const reader = createV2SessionReader('fixture-reader', 'fixture-only-password')
  const list = await reader.list('DRAFT', 0, signal())
  expect(list.items[0].sessionId).toBe('9007199254740993')
  await reader.detail(list.items[0].sessionId, signal())
  await reader.readiness(list.items[0].sessionId, signal())
  expect(vi.mocked(fetch).mock.calls.map(c => c[0])).toEqual([
    '/api/v2/sessions?status=DRAFT&page=0&size=20', '/api/v2/sessions/9007199254740993', '/api/v2/sessions/9007199254740993/readiness'])
  for (const [, options] of vi.mocked(fetch).mock.calls) expect(options).toMatchObject({method: 'GET', credentials: 'omit', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer'})
})
it('accepts a paginated total larger than the current page', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({items: [sessionFixture], total: 21, page: 0, size: 20}))))
  expect((await createV2SessionReader('f', 'fixture-only').list('', 0, signal())).total).toBe(21)
})
it.each([401,403,404,500])('keeps HTTP %s and never reflects backend details', async status => {
  vi.stubGlobal('fetch', vi.fn(async () => new Response('{"message":"private-detail"}', {status})))
  await expect(createV2SessionReader('f', 'fixture-only').detail('1', signal())).rejects.toMatchObject({status})
  try {await createV2SessionReader('f', 'fixture-only').detail('1', signal())} catch (error) {expect(String(error)).not.toContain('private-detail')}
})
it('blocks invalid IDs and pagination before sending credentials', async () => {
  const reader = createV2SessionReader('f', 'fixture-only')
  await expect(reader.detail('../rulesets', signal())).rejects.toMatchObject({status:400})
  await expect(reader.list('DRAFT', -1, signal())).rejects.toMatchObject({status:400})
  expect(fetch).not.toHaveBeenCalled()
})
it('fails closed on wrong readiness IDs and malformed payloads', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({...sessionFixture.readiness, sessionId:'2'}))))
  await expect(createV2SessionReader('f', 'fixture-only').readiness('1', signal())).rejects.toMatchObject({status:500})
})
it('rejects Basic outside local development', () => {
  vi.stubEnv('DEV', false)
  expect(() => createV2SessionReader('f', 'fixture-only')).toThrow()
  expect(fetch).not.toHaveBeenCalled()
})
