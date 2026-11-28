
import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import type { IntegratedAssignment } from '../../api/v2SchedulerIntegratedDemoApi'
import { Feedback } from '../../components/Feedback'
import { Button } from '../../components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '../../components/ui/card'
import { integratedCommandError, integratedTime } from './integratedRole'
import type { IntegratedRoleContext } from './integratedRole'
import { Pager, solverLabel, usePaged } from './integratedPaging'

type PlanCommand = 'initial' | 'apply' | 'retry'

export function IntegratedDemoSchedule({api, view, refresh}: IntegratedRoleContext) {
  const [station, setStation] = useState('')
  const [patient, setPatient] = useState('')
  const atStation = (rows: IntegratedAssignment[]) => rows.filter(row => (!station || row.stationId === station)
    && (!patient || row.patientId === patient))
  const plan = useMutation({
    mutationFn: (command: PlanCommand) => {
      const signal = AbortSignal.timeout(15_000)
      if (command === 'apply') {
        if (!view.candidateVersion) throw new Error('展示候選已變更，請重新查詢。')
        return api.apply(view.candidateVersion, signal)
      }
      if (command === 'retry') return api.retry(signal)
      return api.initial(signal)
    },
    onSettled: refresh,
  })
  return <Card><CardHeader><CardTitle>展示排程</CardTitle></CardHeader>
    <CardContent className="space-y-4">
      <p className="hint">{view.patients.length} 位合成受檢者 · {view.totalCount} 項檢查 · 已完成 {view.completedCount} 項</p>
      {(view.status === 'INITIAL_READY' || view.status === 'ACTIVE') && <div className="integrated-filters">
        <label className="block">
          篩選站點 <select value={station} onChange={event => setStation(event.target.value)}>
            <option value="">所有站點</option>
            {view.stations.map(item => <option key={item.id} value={item.id}>{item.id} {item.name}</option>)}
          </select>
        </label>
        <label className="block">
          篩選受檢者 <select value={patient} onChange={event => setPatient(event.target.value)}>
            <option value="">所有受檢者</option>
            {view.patients.map(item => <option key={item.patientId} value={item.patientId}>{item.patientId}</option>)}
          </select>
        </label>
      </div>}
      {(view.status === 'NEW' || view.status === 'INITIAL_FAILED') &&
        <Button disabled={plan.isPending} onClick={() => plan.mutate('initial')}>產生初始排程</Button>}
      {view.status === 'INITIAL_READY' && view.candidateVersion && <>
        <p>Java 驗算 {view.javaValidation} · Solver {solverLabel(view.solverStatus)}</p>
        <AssignmentList assignments={atStation(view.candidate)} epochAt={view.epochAt}/>
        <Button disabled={plan.isPending} onClick={() => plan.mutate('apply')}>套用於本次展示</Button>
      </>}
      {view.status === 'REPLAN_FAILED' &&
        <Button disabled={plan.isPending} onClick={() => plan.mutate('retry')}>重試重排</Button>}
      {view.status === 'ACTIVE' && <>
        <p>Java 驗算 {view.javaValidation} · Solver {solverLabel(view.solverStatus)}</p>
        <h3>已套用的安排</h3>
        <AssignmentList assignments={atStation(view.assignments)} epochAt={view.epochAt}/>
      </>}
      <Feedback error={integratedCommandError(plan.error)}/>
    </CardContent></Card>
}

export function AssignmentList({assignments, epochAt, highlight}: {
  assignments: IntegratedAssignment[]; epochAt: string; highlight?: string
}) {
  const paged = usePaged(assignments, 25)
  return <>
    <ul className="exam-list assignment-list">{paged.rows.map(item =>
      <li key={item.taskId} data-selected={item.patientId === highlight || undefined}><div><strong>{item.examName}</strong> <span className="hint">{item.patientId}</span>
        <p>{item.stationName} ({item.stationId}) · {integratedTime(epochAt, item.startSec)}–{integratedTime(epochAt, item.endSec)}</p>
      </div></li>
    )}</ul>
    <Pager {...paged} label="排程安排"/>
  </>
}
