import { useState } from 'react'
import { useAdmin } from '../../hooks/queries'
import { Link } from 'react-router-dom'
import { Card, CardContent, CardHeader } from '../../components/ui/card'
import { Button } from '../../components/ui/button'
import { Badge } from '../../components/ui/badge'
import { Table, TableHeader, TableRow, TableHead, TableBody, TableCell } from '../../components/ui/table'
import { Progress } from '../../components/ui/progress'
import { Feedback } from '../../components/Feedback'
import { PatientManagement } from './PatientManagement'
import { IntegratedDemoSchedule } from '../integrated/IntegratedDemoSchedule'
import { useIntegratedRole } from '../integrated/integratedRole'
import { Pager, usePaged } from '../integrated/integratedPaging'
import { PlanAlerts, StationLoad, nextByPatient } from '../integrated/IntegratedInsights'
import { ReplanPanel } from '../integrated/ReplanPanel'
import { InitialComparisonPanel } from './InitialComparisonPanel'

export function AdminPage({schedulerAnalysisPath}: {schedulerAnalysisPath?: string}) {
  const demo = useIntegratedRole()
  const query = useAdmin(!demo)
  const patients = demo ? demo.view.patients : query.data
  const isFetching = demo ? demo.fetching : query.isFetching
  const dataUpdatedAt = demo ? demo.fetchedAt : query.dataUpdatedAt
  const refresh = () => void (demo ? demo.refresh() : query.refetch())
  const completed = patients?.filter(patient => patient.completedCount === patient.totalCount).length ?? 0
  const [search, setSearch] = useState('')
  const [progress, setProgress] = useState<'ALL' | 'ACTIVE' | 'DONE' | 'UNSCHEDULED'>('ALL')
  const next = demo ? nextByPatient(demo.view) : new Map()
  const planned = demo?.view.status === 'ACTIVE'
  const term = search.trim().toUpperCase()
  const visible = (patients ?? []).filter(patient => {
    const done = patient.completedCount === patient.totalCount
    return (!term || patient.patientId.toUpperCase().includes(term) || patient.patientName.toUpperCase().includes(term))
      && (progress === 'ALL' || (progress === 'UNSCHEDULED' ? !done && !next.has(patient.patientId) : (progress === 'DONE') === done))
  })
  const paged = usePaged(visible, 20)
  const examTotal = patients?.reduce((sum, patient) => sum + patient.totalCount, 0) ?? 0
  const examDone = patients?.reduce((sum, patient) => sum + patient.completedCount, 0) ?? 0
  const percent = examTotal ? examDone / examTotal * 100 : 0
  // One decimal below 10% so early progress (e.g. 1 of 700 exams) is not shown as 0.
  const rate = percent > 0 && percent < 10 ? Math.round(percent * 10) / 10 : Math.round(percent)

  return <>
    <div className="page-intro">
      <span className="eyebrow">DAILY OVERVIEW</span>
      <h1>當日健檢進度</h1>
      <p>{demo ? '掌握今日健檢場次的受檢者進度，產生、比較並套用健檢排程。' : '查看受檢者完成狀態，每 5 秒自動更新。'}</p>
    </div>
    <div className="admin-toolbar">
      <span className="hint" role="status">{isFetching ? '正在同步進度…' : dataUpdatedAt
        ? '上次更新 ' + new Date(dataUpdatedAt).toLocaleTimeString('zh-TW')
        : '等待資料'}</span>
      <Button variant="outline" disabled={isFetching} onClick={refresh}>重新整理</Button>
    </div>
    {!demo && <Feedback loading={query.isPending} error={query.error} retry={refresh}/>}
    {patients && <>
      <div className="metrics">
        {([['受檢者總數', patients.length, '位'], ['已完成', completed, '位'], ['尚未完成', patients.length - completed, '位'],
          ['檢查完成率', rate, '%']] as const)
          .map(([label, count, unit]) => <Card key={label}><CardContent><p>{label}</p>
            <strong>{count}<small>{unit}</small></strong>
            {label === '檢查完成率' && <Progress value={rate} aria-label="整體檢查完成率"/>}
          </CardContent></Card>)}
      </div>
      {demo?.scheduling && <InitialComparisonPanel client={demo.scheduling} appliedVersion={demo.view.planVersion}
        onApplied={demo.refresh}/>}
      {demo && <div className="ops-grid"><StationLoad view={demo.view}/><PlanAlerts view={demo.view}/></div>}
      <Card className="admin-table">
        <div className="table-heading"><h2>受檢者一覽</h2><span>即時掌握每一位受檢者的進度</span></div>
        <CardContent>
          {patients.length > 20 && <div className="integrated-filters">
            <label className="block">搜尋受檢者 <input value={search} placeholder="例如 P042"
              onChange={event => {setSearch(event.target.value); paged.setPage(0)}}/></label>
            <label className="block">進度 <select value={progress}
              onChange={event => {setProgress(event.target.value as typeof progress); paged.setPage(0)}}>
              <option value="ALL">全部</option><option value="ACTIVE">尚未完成</option><option value="DONE">已完成</option>
              {planned && <option value="UNSCHEDULED">未排入下一站</option>}
            </select></label>
          </div>}
          <Table>
            <TableHeader><TableRow>
              <TableHead>病歷號</TableHead><TableHead>姓名</TableHead><TableHead>已完成 / 總項目</TableHead>
              <TableHead>進度</TableHead>{planned && <TableHead>下一站</TableHead>}<TableHead>狀態</TableHead>
            </TableRow></TableHeader>
            <TableBody>{paged.rows.map(patient => {
              const percent = patient.totalCount ? Math.round(patient.completedCount / patient.totalCount * 100) : 0
              const done = patient.completedCount === patient.totalCount
              const upcoming = next.get(patient.patientId)
              return <TableRow key={patient.patientId}>
                <TableCell className="font-medium">{patient.patientId}</TableCell>
                <TableCell><div className="table-name">
                  <span className="table-avatar">{patient.patientName.slice(-1)}</span><span>{patient.patientName}</span>
                </div></TableCell>
                <TableCell>{patient.completedCount} / {patient.totalCount}</TableCell>
                <TableCell><div className="table-progress">
                  <Progress value={percent} aria-label={patient.patientName + '完成進度'}/><span>{percent}%</span>
                </div></TableCell>
                {planned && <TableCell>{upcoming ? upcoming.stationName : done ? '—' : <span className="text-destructive">未排入</span>}</TableCell>}
                <TableCell><Badge variant={done ? 'default' : 'secondary'}>{patientStatusText(patient)}</Badge></TableCell>
              </TableRow>
            })}</TableBody>
          </Table>
          <Pager {...paged} label="受檢者一覽"/>
          {!patients.length && <p className="feedback">當日沒有受檢者</p>}
          {patients.length > 0 && !visible.length && <p className="feedback">沒有符合條件的受檢者</p>}
        </CardContent>
      </Card>
    </>}
    {demo ? <IntegratedDemoSchedule {...demo}/> : <PatientManagement/>}
    {demo?.planStore && <ReplanPanel view={demo.view} planStore={demo.planStore} refresh={demo.refresh}/>}
    {schedulerAnalysisPath && <section aria-labelledby="admin-advanced-tools">
      <Card>
        <CardHeader><h2 id="admin-advanced-tools" className="text-lg font-semibold">進階工具</h2></CardHeader>
        <CardContent className="space-y-3">
          <p>深入研究用：詳細甘特圖、求解器指標、Java 驗算資訊與完整策略比較。</p>
          <Button asChild variant="outline"><Link to={schedulerAnalysisPath}>排程成效分析（進階）</Link></Button>
        </CardContent>
      </Card>
    </section>}
  </>
}

/** 受檢者狀態：還沒有完成任何項目時是「未開始」，不是「進行中」。 */
export function patientStatusText(patient: {completedCount: number; totalCount: number}): string {
  if (patient.totalCount > 0 && patient.completedCount === patient.totalCount) return '已完成'
  return patient.completedCount > 0 ? '進行中' : '未開始'
}
