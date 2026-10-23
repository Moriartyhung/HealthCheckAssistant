import {NavLink, Navigate, Route, Routes, useSearchParams} from 'react-router-dom'
import {StationPage} from './StationPage'
import {useVisitWorkspace} from './visitContext'
import {VisitDetailPage} from './VisitDetailPage'
import {VisitListPage} from './VisitListPage'
import {VisitRegisterPage} from './VisitRegisterPage'
import './visit.css'

/** 受檢者作業的分頁與子路由；Demo 與正式（/admin/v2/visits/*）共用。 */
export function VisitWorkspaceRoutes() {
  const {basePath} = useVisitWorkspace()
  const [params] = useSearchParams()
  const session = params.get('session')
  const suffix = session ? `?session=${encodeURIComponent(session)}` : ''
  return <>
    {/* 用 div＋role，避免套用到側欄 nav 的全域樣式（手機版會變成固定在底部） */}
    <div className="v2-visit-tabs" role="navigation" aria-label="V2 受檢者作業頁面">
      <NavLink to={`${basePath}${suffix}`} end>場次與受檢者</NavLink>
      <NavLink to={`${basePath}/register${suffix}`}>受檢者登記</NavLink>
      <NavLink to={`${basePath}/station${suffix}`}>站點作業</NavLink>
    </div>
    <Routes>
      <Route index element={<VisitListPage/>}/>
      <Route path="register" element={<VisitRegisterPage/>}/>
      <Route path="visits/:visitId" element={<VisitDetailPage/>}/>
      <Route path="station" element={<StationPage/>}/>
      <Route path="*" element={<Navigate to={basePath} replace/>}/>
    </Routes>
  </>
}
