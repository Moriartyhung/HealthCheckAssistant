/**
 * V2 Demo 頁面的進入點（只在 v2DemoEnabled() 為 true 時由 App.tsx 延遲載入）。
 * 自帶獨立的 QueryClient 與記憶體 Repository，不與正式頁面共用快取、帳密或 API。
 */
import {useState} from 'react'
import {QueryClient, QueryClientProvider} from '@tanstack/react-query'
import {NavLink, Navigate, Route, Routes, useSearchParams} from 'react-router-dom'
import type {VisitRepository} from '../../api/v2/visitRepository'
import {DemoBanner} from './DemoBanner'
import {DemoRepositoryContext} from './demoContext'
import {createDemoVisitRepository} from './demoVisitRepository'
import {DemoRegisterPage} from './pages/DemoRegisterPage'
import {DemoSessionsPage} from './pages/DemoSessionsPage'
import {DemoStationPage} from './pages/DemoStationPage'
import {DemoVisitDetailPage} from './pages/DemoVisitDetailPage'
import './demo.css'

export default function DemoV2App({repository}: {repository?: VisitRepository}) {
  const [repo] = useState(() => repository ?? createDemoVisitRepository())
  const [client] = useState(() => new QueryClient({defaultOptions: {queries: {retry: false, refetchOnWindowFocus: false, refetchOnReconnect: false}, mutations: {retry: false}}}))
  const [params] = useSearchParams()
  const session = params.get('session')
  const suffix = session ? `?session=${encodeURIComponent(session)}` : ''
  return <QueryClientProvider client={client}><DemoRepositoryContext.Provider value={repo}>
    <section className="v2-demo">
      <DemoBanner/>
      {/* 用 div＋role，避免套用到側欄 nav 的全域樣式（手機版會變成固定在底部） */}
      <div className="v2-demo-tabs" role="navigation" aria-label="V2 Demo 頁面">
        <NavLink to={`/demo/v2${suffix}`} end>場次與受檢者</NavLink>
        <NavLink to={`/demo/v2/register${suffix}`}>受檢者登記</NavLink>
        <NavLink to={`/demo/v2/station${suffix}`}>站點作業</NavLink>
      </div>
      <Routes>
        <Route index element={<DemoSessionsPage/>}/>
        <Route path="register" element={<DemoRegisterPage/>}/>
        <Route path="visits/:visitId" element={<DemoVisitDetailPage/>}/>
        <Route path="station" element={<DemoStationPage/>}/>
        <Route path="*" element={<Navigate to="/demo/v2" replace/>}/>
      </Routes>
    </section>
  </DemoRepositoryContext.Provider></QueryClientProvider>
}
