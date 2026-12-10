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

/** V2.3: when a completion replans automatically (V2.2: every completion; V2.3: only a completion off its plan). */
export function automaticReplanText(view: Pick<IntegratedDemoView, 'replanPolicy' | 'replanThresholdSec'>): string {
  if (view.replanPolicy === 'DEVIATION' && view.replanThresholdSec !== null) {
    const limit = view.replanThresholdSec % 60 === 0 ? `${view.replanThresholdSec / 60} 分鐘` : `${view.replanThresholdSec} 秒`
    return `檢查完成時間與排程相差 ${limit}以上時，系統會自動調整後續排程；準時完成則維持原排程。`
  }
  return '每次檢查完成後，系統會自動調整後續排程。'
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

  return <Card role="region" aria-label="動態排程調整"><CardHeader><CardTitle>動態排程調整</CardTitle>
    <p className="hint">{automaticReplanText(view)}如需手動調整，可依目前的完成紀錄重新規劃，
      確認變更內容後再套用；重新規劃失敗時，原排程維持不變。</p>
  </CardHeader><CardContent className="space-y-3">
    {!state && <p className="hint">正在讀取目前排程…</p>}
    <Feedback error={planStore.stateError}/>
    <Button disabled={!canPropose} onClick={() => propose.mutate()}><RefreshCcw/>{propose.isPending ? '重新規劃中…（進度見上方）' : '重新規劃排程'}</Button>
    {!busy && view.status !== 'ACTIVE' && view.status !== 'REPLAN_FAILED' && <p className="hint">套用健檢排程後（或排程調整失敗待重試時）才能重新規劃。</p>}
    <Feedback error={planStoreCommandError(propose.error)}/>
    {candidate && <div className="space-y-2" aria-label="重新規劃結果">
      <p><strong>新的排程已規劃完成</strong>（{solverLabel(candidate.solverStatus)}，可行性檢查{candidate.javaValidation === 'PASSED' ? '通過' : '未通過'}），尚未套用。</p>
      <p>共 {candidate.slots.length} 個時段，其中 {changes.length} 項與目前排程不同。</p>
      {changes.length > 0 && <ul className="hint">{changes.slice(0, 8).map(change =>
        <li key={change.taskId}>{change.patientId} {change.examName}：{change.before} → {change.after}</li>)}
        {changes.length > 8 && <li>…另有 {changes.length - 8} 項</li>}</ul>}
      {stale && <p role="alert" className="text-destructive">規劃完成後現場已有新的開始或完成紀錄，這份規劃已過期，請重新規劃。</p>}
      <Button disabled={busy || stale} onClick={() => activate.mutate()}><CheckCircle2/>{activate.isPending ? '套用中…' : '套用排程'}</Button>
    </div>}
    <Feedback error={planStoreCommandError(activate.error)}/>
    {applied && <div className="feedback success" role="status"><CheckCircle2/>
      <span>新的排程已套用，工作人員與受檢者畫面會自動更新。</span></div>}
  </CardContent></Card>
}
