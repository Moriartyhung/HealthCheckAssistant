import {useState} from 'react'
import {useMutation} from '@tanstack/react-query'
import {CheckCircle2, RefreshCcw} from 'lucide-react'
import type {IntegratedDemoView} from '../../api/v2SchedulerIntegratedDemoApi'
import type {PlanActivation, ReplanCandidate} from '../../api/v2/planStoreApi'
import {Feedback} from '../../components/Feedback'
import {Button} from '../../components/ui/button'
import {Card, CardContent, CardHeader, CardTitle} from '../../components/ui/card'
import {solverLabel} from './integratedPaging'
import {integratedTime, planStoreCommandError, type IntegratedPlanStore} from './integratedRole'

/** Tasks whose slot (time or offering) differs between the applied plan and the candidate. */
export function changedSlots(view: IntegratedDemoView, planStore: IntegratedPlanStore, candidate: ReplanCandidate) {
  const current = new Map((planStore.state?.active?.slots ?? []).map(slot => [slot.taskId, slot]))
  const names = new Map(view.patients.flatMap(person => person.exams.map(exam => [exam.taskId, {patientId: person.patientId, examName: exam.examName}] as const)))
  return candidate.slots.flatMap(slot => {
    const before = current.get(slot.taskId)
    if (before && before.startSec === slot.startSec && before.offeringId === slot.offeringId) return []
    const name = names.get(slot.taskId)
    return [{taskId: slot.taskId, patientId: name?.patientId ?? '—', examName: name?.examName ?? slot.taskId,
      before: before ? integratedTime(view.epochAt, before.startSec) : '—', after: integratedTime(view.epochAt, slot.startSec)}]
  })
}

/**
 * V2.1 W1: the staff's explicit replan path (design review D-8 option A). P5 asks the server to solve and verify a candidate
 * without applying it; P6 applies exactly that candidate. A failed solve or verification leaves the applied plan in force
 * (the server keeps it; this panel only shows the refusal). Progress is the U2 job shown at the top of the workspace.
 */
export function ReplanPanel({view, planStore, refresh}: {
  view: IntegratedDemoView; planStore: IntegratedPlanStore; refresh: () => Promise<void>
}) {
  const state = planStore.state
  const [candidate, setCandidate] = useState<ReplanCandidate | null>(null)
  const [applied, setApplied] = useState<PlanActivation | null>(null)
  const propose = useMutation({
    mutationFn: () => {
      if (!state) throw new Error('排程狀態讀取中，請稍候。')
      return planStore.writer.replan(planStore.sessionId, state.revision)
    },
    onMutate: () => {setCandidate(null); setApplied(null)},
    onSuccess: setCandidate,
    onSettled: () => refresh(),
  })
  const activate = useMutation({
    mutationFn: () => {
      if (!candidate || !state) throw new Error('沒有可套用的候選，請重新產生。')
      return planStore.writer.activatePlan(planStore.sessionId, candidate.candidateVersion, state.revision, AbortSignal.timeout(15_000))
    },
    onSuccess: result => {setApplied(result); setCandidate(null)},
    onSettled: () => refresh(),
  })
  const busy = propose.isPending || activate.isPending
  const canPropose = !!state && (view.status === 'ACTIVE' || view.status === 'REPLAN_FAILED') && !busy
  const stale = !!candidate && !!state && (state.revision !== candidate.baseRevision || (state.active?.version ?? null) !== candidate.baseVersion)
  const changes = candidate ? changedSlots(view, planStore, candidate) : []

  return <Card role="region" aria-label="動態重排（P5／P6）"><CardHeader><CardTitle>動態重排（P5／P6）</CardTitle>
    <p className="hint">由伺服器依目前完成紀錄重新求解並經 Java 驗算，產生候選後由管理者決定是否套用。求解或驗算失敗時，原有排程維持不變。</p>
  </CardHeader><CardContent className="space-y-3">
    <p className="hint">目前排程版本 {state?.active?.version ?? view.planVersion ?? '尚未套用'} · revision {state?.revision ?? '讀取中'}</p>
    <Feedback error={planStore.stateError}/>
    <Button disabled={!canPropose} onClick={() => propose.mutate()}><RefreshCcw/>{propose.isPending ? '求解與驗算中…（進度見上方）' : '產生重排候選'}</Button>
    {!busy && view.status !== 'ACTIVE' && view.status !== 'REPLAN_FAILED' && <p className="hint">排程套用後（或重排失敗待重試時）才能產生候選。</p>}
    <Feedback error={planStoreCommandError(propose.error)}/>
    {candidate && <div className="space-y-2" aria-label="重排候選">
      <p><strong>候選 {candidate.candidateVersion}</strong>（以版本 {candidate.baseVersion ?? '—'}、revision {candidate.baseRevision} 為基礎）</p>
      <p>Solver {solverLabel(candidate.solverStatus)} · Java 驗算 {candidate.javaValidation} · 尚未套用、未發布</p>
      <p>{candidate.slots.length} 個時段，其中 {changes.length} 項與目前排程不同。</p>
      {changes.length > 0 && <ul className="hint">{changes.slice(0, 8).map(change =>
        <li key={change.taskId}>{change.patientId} {change.examName}：{change.before} → {change.after}</li>)}
        {changes.length > 8 && <li>…另有 {changes.length - 8} 項</li>}</ul>}
      {stale && <p role="alert" className="text-destructive">候選產生後排程已變更（有人開始或完成檢查），套用會被拒絕，請重新產生。</p>}
      <Button disabled={busy || stale} onClick={() => activate.mutate()}><CheckCircle2/>{activate.isPending ? '套用中…' : '套用此候選'}</Button>
    </div>}
    <Feedback error={planStoreCommandError(activate.error)}/>
    {applied && <div className="feedback success" role="status"><CheckCircle2/>
      <span>已套用版本 {applied.version}（前一版 {applied.parentVersion ?? '—'}）· revision {applied.revision}。三端畫面會在下次更新時換成新版本。</span></div>}
  </CardContent></Card>
}
