/**
 * V2 受檢者作業（正式模式）。
 * - 帳密只存在本頁記憶體，與規則查閱、場次查閱頁不共用；離開、登出或 pagehide 即清除。
 * - 場次與規則定義透過已實作的 GET API 取得；Visit／Task（C02／C04）自 V2.1 W1 起經後端唯讀 API 取得（需要可信 scope）。
 * - 報到、排入、開始／完成、中止、結束受檢在這個頁面不可操作，按鈕停用，不會改用 Demo 資料，也不會假裝送出成功。
 */
import {useEffect, useState} from 'react'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {createHttpVisitRepository} from '../../api/v2/httpVisitRepository'
import {createV2VisitReader} from '../../api/v2/visitReadApi'
import {ENDPOINT_STATUS_TEXT, endpointStatus, V2_ENDPOINTS} from '../../api/v2/plannedEndpoints'
import {createV2Reader, v2LocalEnabled} from '../../api/v2ReadonlyApi'
import {createV2SessionReader} from '../../api/v2SessionApi'
import {Button} from '../../components/ui/button'
import {Card, CardContent} from '../../components/ui/card'
import type {VisitWorkspace} from '../v2/visit/visitContext'
import {VisitWorkspaceContext} from '../v2/visit/visitContext'
import {VisitWorkspaceRoutes} from '../v2/visit/VisitWorkspaceRoutes'
import './v2Readonly.css'

export function V2VisitsPage() {
  const [username, setUsername] = useState(''), [password, setPassword] = useState('')
  const [workspace, setWorkspace] = useState<VisitWorkspace | null>(null)
  const [error, setError] = useState<string | null>(null)
  function disconnect() {setWorkspace(null); setUsername(''); setPassword(''); setError(null)}
  useEffect(() => {window.addEventListener('pagehide', disconnect); return () => window.removeEventListener('pagehide', disconnect)}, [])
  function login(event: React.FormEvent) {
    event.preventDefault()
    try {
      const repository = createHttpVisitRepository(createV2SessionReader(username, password), createV2Reader(username, password),
        undefined, createV2VisitReader(username, password))
      setWorkspace({repository, basePath: '/admin/v2/visits', mode: 'official'})
      setError(null)
    } catch {
      setError('僅限本機 Vite 開發且關閉 MSW；正式建置不提供測試認證。')
    }
    setUsername(''); setPassword('')
  }
  const pending = Object.values(V2_ENDPOINTS).filter(item => !item.frontendAvailable)
  return <section className="v2-visit">
    <div className="v2-readonly">
    <div className="page-intro"><span className="eyebrow">V2 VISITS</span><h1>V2 受檢者作業（正式 API）</h1><p>受檢者登記、檢查進度與站點作業。</p></div>
    <p className="v2-notice">正式模式：資料來自後端 API，不使用 Demo 資料。帳密只留在本頁記憶體，離開、登出或重新整理即清除。</p>
    <details className="v2-warning"><summary>正式 Web 尚未開放的 API（{pending.length} 項）：後端已實作的項目尚未啟用；尚未實作的項目屬 V2.1 待完成。對應的按鈕一律停用，不送請求。</summary>
      <ul>{pending.map(item => <li key={item.id + item.path}>{item.id} {item.method} {item.path} — {item.note}（{ENDPOINT_STATUS_TEXT[endpointStatus(item)]}{'requires' in item ? `；需要 ${item.requires}` : ''}）</li>)}</ul>
    </details>
    {!v2LocalEnabled() && <p role="alert">僅限本機 Vite 開發且關閉 MSW；正式建置不提供測試認證。</p>}
    {v2LocalEnabled() && workspace && <div className="v2-controls"><Button variant="outline" onClick={disconnect}>登出並清除</Button></div>}
    {v2LocalEnabled() && !workspace && <Card><CardContent><form className="v2-login" autoComplete="off" onSubmit={login}>
        <label>測試帳號<input value={username} onChange={e => setUsername(e.target.value)} autoComplete="off" required maxLength={64}/></label>
        <label>測試密碼<input type="password" value={password} onChange={e => setPassword(e.target.value)} autoComplete="off" required maxLength={256}/></label>
        <Button type="submit">連線並開啟受檢者作業</Button>
      </form>{error && <p role="alert" className="v2-error">{error}</p>}</CardContent></Card>}
    </div>
    {v2LocalEnabled() && workspace && <OfficialWorkspace workspace={workspace}/>}
  </section>
}

function OfficialWorkspace({workspace}: {workspace: VisitWorkspace}) {
  const [client] = useState(() => new QueryClient({defaultOptions: {queries: {retry: false, refetchOnWindowFocus: false, refetchOnReconnect: false, gcTime: 0}, mutations: {retry: false}}}))
  useEffect(() => () => {void client.cancelQueries(); client.clear()}, [client])
  return <QueryClientProvider client={client}><VisitWorkspaceContext.Provider value={workspace}>
    <VisitWorkspaceRoutes/>
  </VisitWorkspaceContext.Provider></QueryClientProvider>
}
