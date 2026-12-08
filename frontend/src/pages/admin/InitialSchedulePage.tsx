import {useMemo, useState} from 'react'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {Feedback} from '../../components/Feedback'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import {createOneClickClient, oneClickLogin, type OneClickSession} from '../../api/v2OneClickApi'
import {InitialComparisonPanel} from './InitialComparisonPanel'
import './initialComparison.css'

/**
 * 管理端「初始排程」：一鍵登入後，產生排程比較、選擇方案並套用。
 * 登入 token 只保存在本頁記憶體中，離開頁面即失效；不要求輸入任何帳密。
 */
export default function InitialSchedulePage() {
  const [session, setSession] = useState<OneClickSession | null>(null)
  const [error, setError] = useState<Error | null>(null)
  const [busy, setBusy] = useState(false)
  const queryClient = useMemo(() => new QueryClient({defaultOptions: {queries: {retry: false, gcTime: 0}}}), [session])
  const client = useMemo(() => session ? createOneClickClient(session) : null, [session])

  async function signIn() {
    if (busy) return
    setBusy(true)
    try {
      const next = await oneClickLogin('ADMIN', {signal: AbortSignal.timeout(15_000)})
      setSession(next)
      setError(null)
    } catch (failure) {
      setError(failure instanceof Error ? failure : new Error('登入失敗，請稍後再試。'))
    } finally {
      setBusy(false)
    }
  }

  return <section aria-label="初始排程" className="space-y-5">
    <div className="integrated-demo-bar">
      <h1>初始排程</h1>
      {session && <Button variant="outline" onClick={() => setSession(null)}>結束管理連線</Button>}
    </div>
    {session && client ? <QueryClientProvider client={queryClient}>
      <InitialComparisonPanel client={client}/>
    </QueryClientProvider> : <Card><CardContent className="space-y-3">
      <p>按下「登入管理系統」即可進入初始排程。</p>
      <Button disabled={busy} onClick={() => void signIn()}>{busy ? '登入中…' : '登入管理系統'}</Button>
      <Feedback error={error}/>
    </CardContent></Card>}
  </section>
}
