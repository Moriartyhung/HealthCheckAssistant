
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

export function AdminPage({schedulerAnalysisPath}: {schedulerAnalysisPath?: string}) {
  const demo = useIntegratedRole()
  const query = useAdmin(!demo)
  const patients = demo ? demo.view.patients : query.data
  const isFetching = demo ? demo.fetching : query.isFetching
  const dataUpdatedAt = demo ? demo.fetchedAt : query.dataUpdatedAt
  const refresh = () => void (demo ? demo.refresh() : query.refetch())
  const completed = patients?.filter(patient => patient.completedCount === patient.totalCount).length ?? 0

  return <>
    <div className="page-intro">
      <span className="eyebrow">DAILY OVERVIEW</span>
      <h1>當日健檢進度</h1>
      <p>{demo ? '查看本場次各合成受檢者的進度，產生並套用本次展示排程。' : '查看受檢者完成狀態，每 5 秒自動更新。'}</p>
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
        {([['受檢者總數', patients.length], ['已完成', completed], ['進行中', patients.length - completed]] as const)
          .map(([label, count]) => <Card key={label}><CardContent><p>{label}</p><strong>{count}</strong></CardContent></Card>)}
      </div>
      <Card className="admin-table">
        <div className="table-heading"><h2>受檢者一覽</h2><span>即時掌握每一位受檢者的進度</span></div>
        <CardContent>
          <Table>
            <TableHeader><TableRow>
              <TableHead>病歷號</TableHead><TableHead>姓名</TableHead><TableHead>已完成 / 總項目</TableHead>
              <TableHead>進度</TableHead><TableHead>狀態</TableHead>
            </TableRow></TableHeader>
            <TableBody>{patients.map(patient => {
              const percent = patient.totalCount ? Math.round(patient.completedCount / patient.totalCount * 100) : 0
              const done = patient.completedCount === patient.totalCount
              return <TableRow key={patient.patientId}>
                <TableCell className="font-medium">{patient.patientId}</TableCell>
                <TableCell><div className="table-name">
                  <span className="table-avatar">{patient.patientName.slice(-1)}</span><span>{patient.patientName}</span>
                </div></TableCell>
                <TableCell>{patient.completedCount} / {patient.totalCount}</TableCell>
                <TableCell><div className="table-progress">
                  <Progress value={percent} aria-label={patient.patientName + '完成進度'}/><span>{percent}%</span>
                </div></TableCell>
                <TableCell><Badge variant={done ? 'default' : 'secondary'}>{done ? '已完成' : '進行中'}</Badge></TableCell>
              </TableRow>
            })}</TableBody>
          </Table>
          {!patients.length && <p className="feedback">當日沒有受檢者</p>}
        </CardContent>
      </Card>
    </>}
    {demo ? <IntegratedDemoSchedule {...demo}/> : <PatientManagement/>}
    {schedulerAnalysisPath && <section aria-labelledby="admin-advanced-tools">
      <Card>
        <CardHeader><h2 id="admin-advanced-tools" className="text-lg font-semibold">進階工具</h2></CardHeader>
        <CardContent className="space-y-3">
          <p>比較排程策略，查看甘特圖、求解與 Java 驗算指標。</p>
          <Button asChild variant="outline"><Link to={schedulerAnalysisPath}>排程演算法分析</Link></Button>
        </CardContent>
      </Card>
    </section>}
  </>
}
