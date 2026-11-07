// @vitest-environment jsdom
import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {cleanup, render, screen} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {V2SessionsPage} from './V2SessionsPage'
import {sessionFixture, sessionReadiness, sessionResponse} from '../../test/sessionFixture'

const report = (status = 'BLOCKED') => ({
  sessionId: sessionFixture.sessionId, versionCode: 'FIXTURE-RULESET', rulesetRowVersion: '3', sessionRowVersion: '0', stateRev: '0',
  activeCalRev: null, evaluatedAt: '2026-10-23T08:00:00+08:00', assessmentStatus: 'PARTIALLY_EVALUATED', readiness: sessionReadiness,
  checks: [
    {code: 'RULESET_NOT_APPROVED', feature: 'REGISTER_VISIT', field: 'rulesetStatus', status, reasonCode: 'RULESET_NOT_APPROVED', sourceRef: 'HC_RULESET.STATUS'},
    {code: 'SESSION_DATE_MISSING', feature: 'PREPARATION', field: 'startsAt', status: 'PASS', reasonCode: 'SESSION_DATE_MISSING', sourceRef: null},
  ],
})
let preparation: () => Response
beforeEach(() => {
  vi.stubEnv('DEV', true)
  preparation = () => new Response(JSON.stringify(report()), {headers: {'Content-Type': 'application/json'}})
  vi.stubGlobal('fetch', vi.fn(async (url: string) => url.endsWith('/preparation-report') ? preparation() : sessionResponse(url)))
})
afterEach(() => {cleanup(); vi.unstubAllGlobals(); vi.unstubAllEnvs()})

async function openDetail() {
  const user = userEvent.setup()
  render(<V2SessionsPage/>)
  await user.type(screen.getByLabelText('測試帳號'), 'fixture-reader')
  await user.type(screen.getByLabelText('測試密碼'), 'fixture-only-password')
  await user.click(screen.getByRole('button', {name: '連線並查詢場次'}))
  await user.click(await screen.findByRole('button', {name: '查看 FIXTURE-DRAFT'}))
  await screen.findByRole('heading', {name: 'Readiness 開場條件評估'})
  return user
}

it('loads the preparation report only on demand and shows each check without summarising it as ready', async () => {
  const user = await openDetail()
  expect(vi.mocked(fetch).mock.calls.some(c => String(c[0]).endsWith('/preparation-report'))).toBe(false)
  await user.click(screen.getByRole('button', {name: '查看缺件診斷'}))
  expect(await screen.findByText('未通過')).toBeTruthy()
  expect(screen.getByText('通過')).toBeTruthy()
  expect(screen.getByText('HC_RULESET.STATUS')).toBeTruthy()
  expect(screen.getByText(/不代表完整營運核准/)).toBeTruthy()
  const call = vi.mocked(fetch).mock.calls.find(c => String(c[0]).endsWith('/preparation-report'))!
  expect(call[0]).toBe(`/api/v2/sessions/${sessionFixture.sessionId}/preparation-report`)
  expect(call[1]).toMatchObject({method: 'GET', credentials: 'omit'})
})

it('shows an unknown check status conservatively instead of treating it as PASS', async () => {
  preparation = () => new Response(JSON.stringify(report('SOMETHING_NEW')), {headers: {'Content-Type': 'application/json'}})
  const user = await openDetail()
  await user.click(screen.getByRole('button', {name: '查看缺件診斷'}))
  expect(await screen.findByText('尚待確認（SOMETHING_NEW）')).toBeTruthy()
})

it.each([[403, '權限不足'], [500, '暫時無法使用']])('shows a safe message when the report returns HTTP %s', async (status, text) => {
  preparation = () => new Response(JSON.stringify({code: 'X', message: 'ORA-00942 secret'}), {status, headers: {'Content-Type': 'application/json'}})
  const user = await openDetail()
  await user.click(screen.getByRole('button', {name: '查看缺件診斷'}))
  expect((await screen.findByText(new RegExp(text))).textContent).not.toContain('ORA-')
})

it('rejects a malformed report body', async () => {
  preparation = () => new Response(JSON.stringify({...report(), checks: [{code: 1}]}), {headers: {'Content-Type': 'application/json'}})
  const user = await openDetail()
  await user.click(screen.getByRole('button', {name: '查看缺件診斷'}))
  expect(await screen.findByText(/暫時無法使用/)).toBeTruthy()
})
