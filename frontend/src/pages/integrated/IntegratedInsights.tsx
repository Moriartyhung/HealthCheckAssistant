import { AlertTriangle, CheckCircle2, Info, XCircle } from 'lucide-react'
import type { IntegratedAssignment, IntegratedDemoView } from '../../api/v2SchedulerIntegratedDemoApi'
import { Card, CardContent, CardHeader, CardTitle } from '../../components/ui/card'

/** Assignments that describe the plan currently in force (or the candidate awaiting approval). */
export function planRows(view: IntegratedDemoView) {
  if (view.status === 'ACTIVE') return view.assignments
  if (view.status === 'INITIAL_READY') return view.candidate
  return []
}

/** Earliest scheduled assignment per patient in the active plan. */
export function nextByPatient(view: IntegratedDemoView) {
  const next = new Map<string, IntegratedAssignment>()
  if (view.status !== 'ACTIVE') return next
  for (const row of view.assignments) {
    const current = next.get(row.patientId)
    if (!current || row.startSec < current.startSec) next.set(row.patientId, row)
  }
  return next
}

export function unscheduledPatients(view: IntegratedDemoView) {
  const next = nextByPatient(view)
  return view.status === 'ACTIVE'
    ? view.patients.filter(person => person.completedCount < person.totalCount && !next.has(person.patientId))
    : []
}

export function StationLoad({view}: {view: IntegratedDemoView}) {
  const rows = planRows(view)
  const load = view.stations.map(station => ({
    ...station,
    pending: rows.filter(row => row.stationId === station.id).length,
    done: view.completed.filter(row => row.assignment.stationId === station.id).length,
  }))
  const max = Math.max(1, ...load.map(row => row.pending + row.done))
  return <Card role="region" aria-label="站點負載" className="ops-card">
    <CardHeader><CardTitle>站點負載</CardTitle>
      <p className="hint">{view.status === 'INITIAL_READY' ? '候選排程（尚未套用）' : view.status === 'ACTIVE'
        ? '目前排程的待檢與已完成人次' : '排程套用後顯示各站待檢人次'}</p>
    </CardHeader>
    <CardContent>
      <ul className="load-list">{load.map(row => <li key={row.id}>
        <div className="load-name"><strong>{row.name}</strong><small>{row.id}</small></div>
        <div className="load-bar" aria-hidden="true">
          <span className="load-done" style={{width: row.done / max * 100 + '%'}}/>
          <span className="load-pending" style={{width: row.pending / max * 100 + '%'}}/>
        </div>
        <span className="load-count">待檢 {row.pending} · 已完成 {row.done}</span>
      </li>)}</ul>
      <p className="load-legend hint"><span className="load-done"/>已完成<span className="load-pending"/>待檢</p>
    </CardContent>
  </Card>
}

type Tone = 'error' | 'warning' | 'info' | 'ok'
const icons = {error: XCircle, warning: AlertTriangle, info: Info, ok: CheckCircle2}

export function planAlerts(view: IntegratedDemoView): {tone: Tone; text: string}[] {
  const alerts: {tone: Tone; text: string}[] = []
  if (view.status === 'INITIAL_FAILED') alerts.push({tone: 'error', text: '初始排程未能產生，請重新產生；錯誤代碼見上方狀態列。'})
  if (view.status === 'REPLAN_FAILED') alerts.push({tone: 'error', text: '重排未通過，受檢者端已停止顯示下一站，請重試重排。'})
  if (view.status === 'REPLANNING' || view.status === 'INITIAL_RUNNING')
    alerts.push({tone: 'info', text: '求解器計算中，完成後會自動更新各角色畫面。'})
  if (view.javaValidation && view.javaValidation !== 'PASSED')
    alerts.push({tone: 'error', text: '排程未通過 Java 驗算，不可作為現場指引。'})
  const missing = unscheduledPatients(view)
  if (missing.length) alerts.push({tone: 'warning', text: missing.length + ' 位受檢者尚有待檢項目但沒有排入下一站：'
    + missing.slice(0, 5).map(person => person.patientId).join('、') + (missing.length > 5 ? ' 等' : '')})
  const idle = view.status === 'ACTIVE' ? view.stations.filter(station =>
    !view.assignments.some(row => row.stationId === station.id)
    && view.patients.some(person => person.completedCount < person.totalCount)) : []
  if (idle.length && view.assignments.length) alerts.push({tone: 'info', text: '目前沒有待檢安排的站點：' + idle.map(station => station.name).join('、')})
  return alerts
}

export function PlanAlerts({view}: {view: IntegratedDemoView}) {
  const alerts = planAlerts(view)
  return <Card role="region" aria-label="異常提醒" className="ops-card">
    <CardHeader><CardTitle>異常提醒</CardTitle><p className="hint">排程與現場流程需要注意的狀況</p></CardHeader>
    <CardContent>
      <ul className="alert-list">{(alerts.length ? alerts : [{tone: 'ok' as Tone, text: '目前沒有需要處理的異常。'}])
        .map(alert => {
          const Icon = icons[alert.tone]
          return <li key={alert.text} data-tone={alert.tone}><Icon aria-hidden="true"/><span>{alert.text}</span></li>
        })}</ul>
    </CardContent>
  </Card>
}
