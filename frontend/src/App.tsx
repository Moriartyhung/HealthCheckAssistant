import { lazy, Suspense } from 'react'
import { Link, NavLink, Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { HeartPulse, ScanLine, UserRound, ClipboardList, ChevronRight, Sparkles, CalendarDays } from 'lucide-react'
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
const v2Pages = [
  {path: '/admin/v2', label: '規則查閱'},
  {path: '/admin/v2/sessions', label: '場次查閱'},
  {path: '/admin/v2/visits', label: '登記與站點'},
]
// V2 Demo：只在 npm run dev:demo 時啟用。正式建置時 import.meta.env.DEV 為 false，Demo 程式不會被打包。
const DemoV2App = import.meta.env.DEV ? lazy(() => import('./demo/v2/DemoV2App')) : null
const IntegratedDemoWorkspace = import.meta.env.DEV ? lazy(() => import('./pages/integrated/IntegratedDemoWorkspace')) : null
const IntegratedPatientPage = import.meta.env.DEV ? lazy(() => import('./pages/integrated/IntegratedPatientPage')) : null
const SchedulerDemoPage = import.meta.env.DEV ? lazy(() => import('./pages/admin/V2SchedulerDemoPage')) : null
const schedulerPage = {path: '/admin/v2/scheduler-demo', label: '排程成效分析（進階）'}
export function App() {
  const location = useLocation()
  const demoEnabled = v2DemoEnabled() && DemoV2App !== null
  const schedulerEnabled = v2LocalEnabled() && SchedulerDemoPage !== null
  const integratedEnabled = integratedDemoEnabled() && IntegratedDemoWorkspace !== null && IntegratedPatientPage !== null
  const onDemo = demoEnabled && location.pathname.startsWith('/demo/v2')
  const page = [...workflowRoles, ...v2Pages, ...(schedulerEnabled ? [schedulerPage] : [])].find(
    item => item.path === location.pathname
      || (item.path === '/admin/v2/visits' && location.pathname.startsWith(item.path + '/')))
  const breadcrumb = onDemo ? 'V2 Demo' : page?.label ?? '首頁'
  // V2.1 U1: in the integrated demo the patient page is outside the staff/admin workspace and has its own login.
  const staffRoute = <Route path="/staff" element={<StaffPage/>}/>
  const adminRoute = <Route path="/admin" element={<AdminPage schedulerAnalysisPath={schedulerEnabled ? schedulerPage.path : undefined}/>}/>
  const patientRoute = integratedEnabled && IntegratedPatientPage
    ? <Route path="/patient" element={<Suspense fallback={<p role="status">正在載入受檢者頁面…</p>}><IntegratedPatientPage/></Suspense>}/>
    : <Route path="/patient" element={<PatientPage/>}/>
  return <div className="app-shell">
    <aside className="sidebar">
      <Link className="brand" to="/staff"><span className="brand-mark"><HeartPulse/></span><div>健檢助手<small>HealthCheck Assistant</small></div></Link>
      <nav className="sidebar-nav" aria-label="工作空間導覽" tabIndex={0}>
        <div className="sidebar-nav-group">
          <p className="nav-caption">角色作業</p>
          {workflowRoles.map(({path, label: name, detail, icon: Icon}) =>
            <NavLink key={path} to={path} end={path !== '/admin'} aria-label={name}>
              <Icon aria-hidden="true"/>
              <span>{name}<small>{detail}</small></span>
              <ChevronRight className="nav-arrow" aria-hidden="true"/>
            </NavLink>)}
        </div>
      </nav>
    </aside>
    <div className="workspace">
      <header className="topbar"><div className="breadcrumb"><span>健檢現場流程助手</span><ChevronRight/><strong>{breadcrumb}</strong></div><div className="topbar-meta"><span className="today"><CalendarDays/>{new Date().toLocaleDateString('zh-TW', {timeZone: 'Asia/Taipei', month: '2-digit', day: '2-digit'})}</span>{USE_MSW && <span className="demo-pill"><span/>DEMO 環境</span>}<span className="profile-mark" aria-hidden="true">HC</span></div></header>
      <main>
        <Routes>
          <Route path="/" element={<Navigate to="/staff" replace/>}/>
          {integratedEnabled && IntegratedDemoWorkspace
            ? <>
              <Route element={<Suspense key="STAFF" fallback={<p role="status">正在載入工作人員工作站…</p>}><IntegratedDemoWorkspace key="STAFF" role="STAFF"/></Suspense>}>
                {staffRoute}
              </Route>
              <Route element={<Suspense key="ADMIN" fallback={<p role="status">正在載入健檢管理系統…</p>}><IntegratedDemoWorkspace key="ADMIN" role="ADMIN"/></Suspense>}>
                {adminRoute}
              </Route>
            </>
            : <>{staffRoute}{adminRoute}</>}
          {patientRoute}
          {integratedEnabled && <>
            <Route path={integratedDemoPath + '/staff'} element={<Navigate to="/staff" replace/>}/>
            <Route path={integratedDemoPath + '/patient'} element={<Navigate to="/patient" replace/>}/>
            <Route path={integratedDemoPath + '/*'} element={<Navigate to="/admin" replace/>}/>
          </>}
          <Route path="/admin/v2" element={<V2ReadonlyPage/>}/>
          <Route path="/admin/v2/sessions" element={<V2SessionsPage/>}/>
          <Route path="/admin/v2/visits/*" element={<V2VisitsPage/>}/>
          {schedulerEnabled && SchedulerDemoPage && <Route path={schedulerPage.path}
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

