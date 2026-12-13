/**
 * 一鍵登入的 token 只存在此分頁的記憶體中：同一角色在頁面之間切換不必重新登入，
 * 重新整理、關閉分頁或按下登出即失效。不寫入 localStorage 或 cookie。
 */
import type {OneClickSession} from './v2OneClickApi'

const sessions = new Map<string, OneClickSession>()

export function storedSession(key: string): OneClickSession | null {
  const session = sessions.get(key)
  if (!session) return null
  if (!(Date.parse(session.expiresAt) > Date.now())) {
    sessions.delete(key)
    return null
  }
  return session
}

export function storeSession(key: string, session: OneClickSession | null) {
  if (session) sessions.set(key, session)
  else sessions.delete(key)
}

export function clearSessions() {
  sessions.clear()
}
