import {afterEach, expect, it, vi} from 'vitest'
import {createSchedulerDemoApi} from './v2SchedulerDemoApi'

vi.mock('./v2ReadonlyApi', () => ({v2LocalEnabled: () => true}))
afterEach(() => vi.unstubAllGlobals())

it('protects the cookie by completing CSRF and dynamic POST before other scheduler GETs', async () => {
  const paths: string[] = []
  let releaseToken!: () => void
  const token = new Promise<void>(resolve => {releaseToken = resolve})
  vi.stubGlobal('fetch', vi.fn(async (url: string, options: RequestInit) => {
    const path = url.replace('/api/v2/scheduler-demo', '')
    paths.push(path)
    if (path === '/csrf') {
      await token
      return Response.json({token: 'fixture-token'})
    }
    if (options.method === 'POST') {
      expect(new Headers(options.headers).get('X-HC-SCHEDULER-CSRF')).toBe('fixture-token')
      expect(new Headers(options.headers).get('X-HC-Scheduler-Visit')).toBe('SYN-V1')
      return Response.json({code: 'FORBIDDEN'}, {status: 403})
    }
    return Response.json([])
  }))
  const api = createSchedulerDemoApi('test', 'test')
  const signal = new AbortController().signal
  const run = api.dynamic.run('routine', {
    id: 'after-first', label: 'After', baselineRunId: 'base', baselineRevision: '1',
    snapshotHash: 'a'.repeat(64), observationRevision: 'obs', policyRevision: 'policy',
    visitAliases: ['SYN-V1'], replanAtSec: 40, epochAt: '2026-01-01T00:00:00Z',
    timezoneRegion: 'Asia/Taipei', horizonSec: 180, evidenceValidUntilSec: 180, hasT11Evidence: false,
  }, 'SYN-V1', 'MIN_MAKESPAN', signal)
  const rejection = expect(run).rejects.toMatchObject({status:403, operation:'submit'})
  const legacy = createSchedulerDemoApi('test', 'test').catalog(signal)
  releaseToken()
  await Promise.all([rejection, legacy])
  expect(paths).toEqual(['/csrf', '/scenarios/routine/replans/after-first/MIN_MAKESPAN', '/scenarios', '/strategies'])
})

it('rejects an aborted waiter even when an earlier authenticated request is stalled', async () => {
  let release!: (response: Response) => void
  const blocked = new Promise<Response>(resolve => {release = resolve})
  const fetcher = vi.fn(async (path: string) => path.endsWith('/dynamic/scenarios') ? blocked : Response.json([]))
  vi.stubGlobal('fetch', fetcher)
  const api = createSchedulerDemoApi('test', 'test')
  const active = api.dynamic.catalog(new AbortController().signal)
  await vi.waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1))
  const timeout = new AbortController()
  const waiting = api.catalog(timeout.signal)
  try {
    timeout.abort('review deadline')
    await expect(waiting).rejects.toBe('review deadline')
    expect(fetcher).toHaveBeenCalledTimes(1)
  } finally {
    release(Response.json([]))
    await active
  }
})
