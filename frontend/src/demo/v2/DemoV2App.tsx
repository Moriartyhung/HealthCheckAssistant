/**
 * V2 Demo 頁面的進入點（只在 v2DemoEnabled() 為 true 時由 App.tsx 延遲載入）。
 * 自帶獨立的 QueryClient 與記憶體 Repository，不與正式頁面共用快取、帳密或 API。
 * 畫面元件與正式受檢者作業頁共用（pages/v2/visit），差別只在 Repository 與 mode。
 */
import {useState} from 'react'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import type {VisitRepository} from '../../api/v2/visitRepository'
import {VisitWorkspaceContext} from '../../pages/v2/visit/visitContext'
import {VisitWorkspaceRoutes} from '../../pages/v2/visit/VisitWorkspaceRoutes'
import {DemoBanner} from './DemoBanner'
import {createDemoVisitRepository} from './demoVisitRepository'
import './demo.css'

export default function DemoV2App({repository}: {repository?: VisitRepository}) {
  const [workspace] = useState(() => ({repository: repository ?? createDemoVisitRepository(), basePath: '/demo/v2', mode: 'demo' as const}))
  const [client] = useState(() => new QueryClient({defaultOptions: {queries: {retry: false, refetchOnWindowFocus: false, refetchOnReconnect: false}, mutations: {retry: false}}}))
  return <QueryClientProvider client={client}><VisitWorkspaceContext.Provider value={workspace}>
    <section className="v2-visit v2-demo">
      <DemoBanner/>
      <VisitWorkspaceRoutes/>
    </section>
  </VisitWorkspaceContext.Provider></QueryClientProvider>
}
