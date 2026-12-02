
import { useState } from 'react'
import { ArrowRight, CheckCircle2, Circle } from 'lucide-react'
import { usePatient, useNext } from '../../hooks/queries'
import { Card, CardHeader, CardTitle, CardContent } from '../../components/ui/card'
import { Input } from '../../components/ui/input'
import { Button } from '../../components/ui/button'
import { Badge } from '../../components/ui/badge'
import { Feedback } from '../../components/Feedback'
import { ProgressSummary } from '../../components/ProgressSummary'

/**
 * V1 patient page over the existing HTTP paths. The synthetic integrated demo no longer routes here: since V2.1 U1
 * each synthetic patient logs in on its own page (IntegratedPatientPage) and there is no roster to pick from.
 */
export function PatientPage() {
  const [input, setInput] = useState('P001')
  const [id, setId] = useState('P001')
  const patient = usePatient(id, true)
  const next = useNext(id, true)
  const data = patient.data
  const nextExam = next.data?.nextExam
  const exams = patient.data?.exams.map(exam => ({
    key: exam.examId,
    examName: exam.examName,
    status: exam.status,
    detail: exam.stationName + ' · ' + exam.startTime + '–' + exam.endTime,
    completedTime: exam.completedAt ? new Date(exam.completedAt).toLocaleTimeString('zh-TW') : null,
  })) ?? []

  return <>
    <div className="page-intro">
      <span className="eyebrow">MY HEALTH CHECK</span>
      <h1>我的健檢進度</h1>
      <p>掌握已完成的檢查，找到下一個站點。</p>
    </div>
    <form className="patient-search" onSubmit={event => {event.preventDefault(); setId(input.trim().toUpperCase())}}>
      <label htmlFor="lookup">病歷號</label>
      <Input id="lookup" value={input} onChange={event => setInput(event.target.value)} required placeholder="P001 / P002"/>
      <Button disabled={!input.trim()}>查看進度</Button>
    </form>
    <Feedback loading={patient.isPending} error={patient.error} retry={() => void patient.refetch()}/>
    {data && <>
      <div className="patient-overview">
        <Card>
          <CardHeader><div className="flex items-center justify-between gap-4">
            <CardTitle>{data.patientName}</CardTitle><Badge variant="secondary">{data.patientId}</Badge>
          </div></CardHeader>
          <CardContent><ProgressSummary completed={data.completedCount} total={data.totalCount}/></CardContent>
        </Card>
        <Card className="next-station" role="region" aria-label="下一站建議">
          <CardHeader><CardTitle>下一站建議</CardTitle></CardHeader>
          <CardContent>
            <Feedback loading={next.isPending} error={next.error} retry={() => void next.refetch()}/>
            {next.data?.message && <p>{next.data.message}</p>}
            {nextExam && <div className="next-detail"><div>
              <h2>{nextExam.stationName}</h2>
              <p>{nextExam.examName} · {nextExam.stationId}</p>
              <p className="hint">開放時間 {nextExam.startTime}–{nextExam.endTime}</p>
            </div><ArrowRight aria-hidden="true"/></div>}
          </CardContent>
        </Card>
      </div>
      <div className="patient-grid">
        {(['PENDING', 'COMPLETED'] as const).map(status => {
          const label = status === 'PENDING' ? '待完成項目' : '已完成項目'
          const rows = exams.filter(exam => exam.status === status)
          return <Card key={status} role="region" aria-label={label}>
            <CardHeader><div className="flex items-center justify-between gap-4">
              <CardTitle>{label}</CardTitle><span className="count-chip">{rows.length} 項</span>
            </div></CardHeader>
            <CardContent>
              {!rows.length && <p className="hint">{status === 'PENDING' ? '已完成所有檢查' : '尚無已完成項目'}</p>}
              <ul className="exam-list">{rows.map(exam => <li key={exam.key}>
                {status === 'COMPLETED' ? <CheckCircle2 className="text-primary"/> : <Circle className="text-muted-foreground"/>}
                <div>
                  <strong>{exam.examName}</strong>
                  {exam.detail && <p>{exam.detail}</p>}
                  {exam.completedTime && <p>完成於 {exam.completedTime}</p>}
                </div>
              </li>)}</ul>
            </CardContent>
          </Card>
        })}
      </div>
    </>}
  </>
}
