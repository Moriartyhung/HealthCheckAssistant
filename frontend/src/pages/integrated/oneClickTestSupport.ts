/**
 * 測試共用：模擬 V2.2 一鍵登入端點，並在每個測試之間清除記憶體中的登入狀態。
 * 只供測試匯入，不會被應用程式使用。
 */
import {screen} from '@testing-library/react'
import type {UserEvent} from '@testing-library/user-event'
import {clearSessions} from '../../api/oneClickSessions'

export const tokenFor = (role: string, patientId?: string) =>
  'token-' + role.toLowerCase() + (patientId ? '-' + patientId : '')
export const bearerFor = (role: string, patientId?: string) => 'Bearer ' + tokenFor(role, patientId)

/** 若請求是一鍵登入，回傳登入回應；否則回傳 null。 */
export function loginReply(url: string, init?: RequestInit): Response | null {
  if (!url.endsWith('/api/v2/scheduler-demo/integrated/login')) return null
  const headers = new Headers(init?.headers)
  if (init?.method !== 'POST' || headers.get('X-HC-Demo-Login') !== 'synthetic') return Response.json({code:'FORBIDDEN'}, {status:403})
  const body = JSON.parse(String(init.body ?? '{}')) as {role: string; patientId?: string}
  return Response.json({tokenType:'Bearer', accessToken:tokenFor(body.role, body.patientId),
    expiresAt:new Date(Date.now() + 8 * 3_600_000).toISOString(), role:body.role,
    subject:body.role === 'PATIENT' ? body.patientId : body.role === 'ADMIN' ? 'synthetic-admin' : 'synthetic-staff'})
}

export async function signIn(user: UserEvent) {
  await user.click(await screen.findByRole('button', {name:'登入'}))
}

export function resetSessions() {
  clearSessions()
}
