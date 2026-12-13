
import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import type { IntegratedAssignment } from '../../api/v2SchedulerIntegratedDemoApi'
import { Feedback } from '../../components/Feedback'
import { Button } from '../../components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '../../components/ui/card'
import { integratedCommandError, integratedTime } from './integratedRole'
import type { IntegratedRoleContext } from './integratedRole'
import { Pager, usePaged } from './integratedPaging'

/**
 * V2.2：已套用的健檢排程明細（可依站點或受檢者篩選），以及動態排程調整失敗時的重試。
 * 產生、比較與套用初始排程改由「健檢排程」比較面板負責。
 */
export function IntegratedDemoSchedule({api, view, refresh}: IntegratedRoleContext) {
  const [station, setStation] = useState('')
  const [patient, setPatient] = useState('')
  const atStation = (rows: IntegratedAssignment[]) => rows.filter(row => (!station || row.stationId === station)
    && (!patient || row.patientId === patient))
  const retry = useMutation({
    mutationFn: () => api.retry(AbortSignal.timeout(15_000)),
    onSettled: refresh,
  })
  if (view.status !== 'ACTIVE' && view.status !== 'REPLAN_FAILED' && view.status !== 'REPLANNING') return null
  return <Card role="region" aria-label="排程明細"><CardHeader><CardTitle>排程明細</CardTitle></CardHeader>
    <CardContent className="space-y-4">
      <p className="hint">{view.patients.length} 位受檢者 · {view.totalCount} 項檢查 · 已完成 {view.completedCount} 項</p>
      {view.status === 'REPLAN_FAILED' && <div className="space-y-2" role="alert">
        <p>動態排程調整未完成，原排程維持不變，下一站指引暫停中。</p>
        <Button disabled={retry.isPending} onClick={() => retry.mutate()}>{retry.isPending ? '重試中…' : '重試排程調整'}</Button>
      </div>}
      {view.status === 'ACTIVE' && <>
        <div className="integrated-filters">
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
        </div>
        <AssignmentList assignments={atStation(view.assignments)} epochAt={view.epochAt}/>
      </>}
      {view.status === 'REPLANNING' && <p className="hint">排程調整完成後會顯示新的排程明細。</p>}
      <Feedback error={integratedCommandError(retry.error)}/>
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
