
import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import type { IntegratedAssignment } from '../../api/v2SchedulerIntegratedDemoApi'
import { Feedback } from '../../components/Feedback'
import { Button } from '../../components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '../../components/ui/card'
import { integratedCommandError, integratedTime } from './integratedRole'
import type { IntegratedRoleContext } from './integratedRole'

type PlanCommand = 'initial' | 'apply' | 'retry'

export function IntegratedDemoSchedule({api, view, refresh}: IntegratedRoleContext) {
  const [station, setStation] = useState('')
  const atStation = (rows: IntegratedAssignment[]) => rows.filter(row => !station || row.stationId === station)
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
      {(view.status === 'INITIAL_READY' || view.status === 'ACTIVE') && <label className="block">
        篩選站點 <select value={station} onChange={event => setStation(event.target.value)}>
          <option value="">所有站點</option>
          {view.stations.map(item => <option key={item.id} value={item.id}>{item.id} {item.name}</option>)}
        </select>
      </label>}
      {(view.status === 'NEW' || view.status === 'INITIAL_FAILED') &&
        <Button disabled={plan.isPending} onClick={() => plan.mutate('initial')}>產生初始排程</Button>}
      {view.status === 'INITIAL_READY' && view.candidateVersion && <>
        <p>Java 驗算 {view.javaValidation} · Solver {view.solverStatus}</p>
        <AssignmentList assignments={atStation(view.candidate)} epochAt={view.epochAt}/>
        <Button disabled={plan.isPending} onClick={() => plan.mutate('apply')}>套用於本次展示</Button>
      </>}
      {view.status === 'REPLAN_FAILED' &&
        <Button disabled={plan.isPending} onClick={() => plan.mutate('retry')}>重試重排</Button>}
      {view.status === 'ACTIVE' && <>
        <p>Java 驗算 {view.javaValidation} · Solver {view.solverStatus}</p>
        <h3>已套用的安排</h3>
        <AssignmentList assignments={atStation(view.assignments)} epochAt={view.epochAt}/>
      </>}
      <Feedback error={integratedCommandError(plan.error)}/>
    </CardContent></Card>
}

export function AssignmentList({assignments, epochAt}: {assignments: IntegratedAssignment[]; epochAt: string}) {
  return <ul className="exam-list">{assignments.map(item =>
    <li key={item.taskId}><div><strong>{item.examName}</strong> <span className="hint">{item.patientId}</span>
      <p>{item.stationName} ({item.stationId}) · {integratedTime(epochAt, item.startSec)}–{integratedTime(epochAt, item.endSec)}</p>
    </div></li>
  )}</ul>
}
