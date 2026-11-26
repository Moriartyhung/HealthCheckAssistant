
import { useState } from 'react'
import { ArrowRight, CheckCircle2, Circle } from 'lucide-react'
import { usePatient, useNext } from '../../hooks/queries'
import { Card, CardHeader, CardTitle, CardContent } from '../../components/ui/card'
import { Input } from '../../components/ui/input'
import { Button } from '../../components/ui/button'
import { Badge } from '../../components/ui/badge'
import { Feedback } from '../../components/Feedback'
import { ProgressSummary } from '../../components/ProgressSummary'
import type { IntegratedDemoView, IntegratedPatient } from '../../api/v2SchedulerIntegratedDemoApi'
import { integratedTime, useIntegratedRole } from '../integrated/integratedRole'

function integratedExams(view: IntegratedDemoView, person: IntegratedPatient) {
  return person.exams.map(exam => {
    const done = view.completed.find(row => row.assignment.taskId === exam.taskId)
    const slot = view.status === 'ACTIVE'
      ? view.assignments.find(assignment => assignment.taskId === exam.taskId)
      : undefined
    return {
      key: exam.taskId,
      examName: exam.examName,
      status: done ? 'COMPLETED' : 'PENDING',
      detail: done?.assignment.stationName ?? slot?.stationName,
      completedTime: done ? integratedTime(view.epochAt, done.completedSec) : null,
    }
  })
}

export function PatientPage() {
  const demo = useIntegratedRole()
  const [input, setInput] = useState('P001')
  const [id, setId] = useState('P001')
  const patient = usePatient(id, !demo)
  const next = useNext(id, !demo)
  const person = demo?.view.patients.find(row => row.patientId === id)
  const data = demo ? person : patient.data
  const patientError = demo ? (id && !data ? new Error('找不到展示受檢者') : null) : patient.error

  const scheduled = demo?.view.status === 'ACTIVE' ? demo.view.assignments.find(row => row.patientId === id) : undefined
  const nextExam = demo ? scheduled : next.data?.nextExam
  const nextMessage = demo
    ? (person && person.completedCount === person.totalCount ? '所有檢查已完成。' : scheduled ? '建議前往以下站點。' : '目前無下一站安排。')
    : next.data?.message
  const nextTime = demo && scheduled
    ? '預計檢查時間 ' + integratedTime(demo.view.epochAt, scheduled.startSec) + '–' + integratedTime(demo.view.epochAt, scheduled.endSec)
    : next.data?.nextExam && '開放時間 ' + next.data.nextExam.startTime + '–' + next.data.nextExam.endTime
  const exams = demo ? (person ? integratedExams(demo.view, person) : []) : patient.data?.exams.map(exam => ({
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
      <label htmlFor="lookup">{demo ? '合成受檢者代碼' : '病歷號'}</label>
      {demo ? <select id="lookup" value={input} onChange={event => setInput(event.target.value)}>
        {demo.view.patients.map(row => <option key={row.patientId} value={row.patientId}>{row.patientId}</option>)}
      </select> : <Input id="lookup" value={input} onChange={event => setInput(event.target.value)} required
        placeholder="P001 / P002"/>}
      <Button disabled={!input.trim()}>查看進度</Button>
    </form>
    <Feedback loading={!demo && patient.isPending} error={patientError}
      retry={demo ? undefined : () => void patient.refetch()}/>
    {data && <>
      <div className="patient-overview">
        <Card>
          <CardHeader><div className="flex items-center justify-between gap-4">
            <CardTitle>{data.patientName}</CardTitle><Badge variant="secondary">{data.patientId}</Badge>
          </div></CardHeader>
          <CardContent><ProgressSummary completed={data.completedCount} total={data.totalCount}/>
            {person?.declinedOptional?.length ? <p className="hint">選做項目（未選，不排入）：
              {person.declinedOptional.map(exam => exam.examName).join('、')}</p> : null}
          </CardContent>
        </Card>
        <Card className="next-station" role="region" aria-label="下一站建議">
          <CardHeader><CardTitle>下一站建議</CardTitle></CardHeader>
          <CardContent>
            {!demo && <Feedback loading={next.isPending} error={next.error} retry={() => void next.refetch()}/>}
            {nextMessage && <p>{nextMessage}</p>}
            {nextExam && <div className="next-detail"><div>
              <h2>{nextExam.stationName}</h2>
              <p>{nextExam.examName} · {nextExam.stationId}</p>
              <p className="hint">{nextTime}</p>
            </div><ArrowRight aria-hidden="true"/></div>}
          </CardContent>
        </Card>
      </div>
      <div className="patient-grid">
        {(['PENDING', 'COMPLETED'] as const).map(status => {
          const label = status === 'PENDING' ? '待完成項目' : '已完成項目'
          const rows = exams.filter(exam => exam.status === status)
          return <Card key={status} role="region" aria-label={label}>
            <CardHeader><CardTitle>{label}</CardTitle></CardHeader>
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
