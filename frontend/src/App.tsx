import { lazy, Suspense } from 'react'
import { Link, NavLink, Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { HeartPulse, ScanLine, UserRound, ClipboardList, ChevronRight, Sparkles, CalendarDays, ChartNoAxesGantt } from 'lucide-react'
import { StaffPage } from './pages/staff/StaffPage'
import { PatientPage } from './pages/patient/PatientPage'
import { AdminPage } from './pages/admin/AdminPage'
import { USE_MSW } from './config/runtime'
import { V2ReadonlyPage } from './pages/admin/V2ReadonlyPage'
import { V2SessionsPage } from './pages/admin/V2SessionsPage'
import { V2VisitsPage } from './pages/admin/V2VisitsPage'
import { v2DemoEnabled } from './demo/demoMode'
import { integratedDemoEnabled, integratedDemoPath } from './config/integratedDemoMode'
import { v2LocalEnabled } from './api/v2ReadonlyApi'
const workflowRoles = [
  {path: '/staff', label: '工作人員', detail: '現場檢查作業', icon: ScanLine},
  {path: '/patient', label: '受檢者', detail: '個人健檢進度', icon: UserRound},
  {path: '/admin', label: '管理後台', detail: '受檢者、排程與進度', icon: ClipboardList},
]
const v2Tools = [
  {path: '/admin/v2', label: 'V2規則查閱', detail: '定義資料唯讀預覽', icon: ClipboardList},
  {path: '/admin/v2/sessions', label: 'V2場次查閱', detail: '場次與開場條件唯讀', icon: CalendarDays},
  {path: '/admin/v2/visits', label: 'V2 登記與站點', detail: '場次受檢者作業', icon: UserRound},
]
// V2 Demo：只在 npm run dev:demo 時啟用。正式建置時 import.meta.env.DEV 為 false，Demo 程式不會被打包。
const DemoV2App = import.meta.env.DEV ? lazy(() => import('./demo/v2/DemoV2App')) : null
const demoRole = import.meta.env.DEV ? {path: '/demo/v2', label: 'V2 Demo', detail: '模擬資料，非正式', icon: Sparkles} : null
const IntegratedDemoWorkspace = import.meta.env.DEV ? lazy(() => import('./pages/integrated/IntegratedDemoWorkspace')) : null
const SchedulerDemoPage = import.meta.env.DEV ? lazy(() => import('./pages/admin/V2SchedulerDemoPage')) : null
const schedulerRole = {path: '/admin/v2/scheduler-demo', label: '排程演算法分析', detail: '策略比較、甘特圖與驗算', icon: ChartNoAxesGantt}
export function App() {
  const location = useLocation()
  const demoEnabled = v2DemoEnabled() && DemoV2App !== null && demoRole !== null
  const schedulerEnabled = v2LocalEnabled() && SchedulerDemoPage !== null
  const integratedEnabled = integratedDemoEnabled() && IntegratedDemoWorkspace !== null
  const toolLinks = [...v2Tools]
  if (schedulerEnabled) toolLinks.unshift(schedulerRole)
  if (demoEnabled && demoRole) toolLinks.push(demoRole)
  const navGroups = [
    {label: '角色作業', links: workflowRoles},
    {label: '分析與 V2 工具', links: toolLinks},
  ]
  const onDemo = demoEnabled && location.pathname.startsWith('/demo/v2')
  const role = [...workflowRoles, ...toolLinks].find(item => item.path === location.pathname) ?? (onDemo && demoRole ? demoRole : undefined)
    ?? v2Tools.find(item => item.path === '/admin/v2/visits' && location.pathname.startsWith('/admin/v2/visits/'))
  const roleRoutes = <>
    <Route path="/staff" element={<StaffPage/>}/>
    <Route path="/patient" element={<PatientPage/>}/>
    <Route path="/admin" element={<AdminPage/>}/>
  </>
  return <div className="app-shell">
    <aside className="sidebar">
      <Link className="brand" to="/staff"><span className="brand-mark"><HeartPulse/></span><div>健檢助手<small>HealthCheck Assistant</small></div></Link>
      <nav className="sidebar-nav" aria-label="工作空間導覽" tabIndex={0}>
        {navGroups.map(({label, links}) => <div className="sidebar-nav-group" key={label}>
          <p className="nav-caption">{label}</p>
          {links.map(({path, label: name, detail, icon: Icon}) =>
            <NavLink key={path} to={path} end aria-label={name}>
              <Icon aria-hidden="true"/>
              <span>{name}<small>{detail}</small></span>
              <ChevronRight className="nav-arrow" aria-hidden="true"/>
            </NavLink>)}
        </div>)}
      </nav>
    </aside>
    <div className="workspace">
      <header className="topbar"><div className="breadcrumb"><span>健檢現場流程助手</span><ChevronRight/><strong>{role?.label ?? '首頁'}</strong></div><div className="topbar-meta"><span className="today"><CalendarDays/>{new Date().toLocaleDateString('zh-TW', {timeZone: 'Asia/Taipei', month: '2-digit', day: '2-digit'})}</span>{USE_MSW && <span className="demo-pill"><span/>DEMO 環境</span>}<span className="profile-mark" aria-hidden="true">HC</span></div></header>
      <main>
        <Routes>
          <Route path="/" element={<Navigate to="/staff" replace/>}/>
          {integratedEnabled && IntegratedDemoWorkspace
            ? <Route element={<Suspense fallback={<p role="status">正在載入三角色排程展示…</p>}><IntegratedDemoWorkspace/></Suspense>}>
              {roleRoutes}
            </Route>
            : roleRoutes}
          {integratedEnabled && <>
            <Route path={integratedDemoPath + '/staff'} element={<Navigate to="/staff" replace/>}/>
            <Route path={integratedDemoPath + '/patient'} element={<Navigate to="/patient" replace/>}/>
            <Route path={integratedDemoPath + '/*'} element={<Navigate to="/admin" replace/>}/>
          </>}
          <Route path="/admin/v2" element={<V2ReadonlyPage/>}/>
          <Route path="/admin/v2/sessions" element={<V2SessionsPage/>}/>
          <Route path="/admin/v2/visits/*" element={<V2VisitsPage/>}/>
          {schedulerEnabled && SchedulerDemoPage && <Route path={schedulerRole.path}
            element={<Suspense fallback={<p role="status">正在載入排程分析…</p>}><SchedulerDemoPage/></Suspense>}/>}
          {demoEnabled && DemoV2App && <Route path="/demo/v2/*" element={<Suspense fallback={<p role="status">正在載入 V2 Demo…</p>}><DemoV2App/></Suspense>}/>}
          <Route path="*" element={<div className="page-intro"><h1>找不到此頁面</h1><NavLink to="/staff">返回工作人員頁面</NavLink></div>}/>
        </Routes>
        {USE_MSW && !onDemo && <div className="demo-note"><Sparkles/><p>目前使用模擬資料，檢查時間固定 10:30。重新整理頁面會重設進度。</p></div>}
      </main>
      <footer><span>HealthCheck Assistant</span><span>清楚掌握每一步 · 2026</span></footer>
    </div>
  </div>
}

