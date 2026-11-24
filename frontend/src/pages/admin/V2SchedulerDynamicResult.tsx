import type {DynamicMetrics, DynamicNext, DynamicPlan, DynamicResult, DynamicStop} from '../../api/v2SchedulerDynamicDemoApi'
import {Card, CardContent} from '../../components/ui/card'
import {Table, TableBody, TableCell, TableHead, TableHeader, TableRow} from '../../components/ui/table'
import {SchedulerTimeline} from './SchedulerTimeline'

const outcomes: Record<string, string> = {
  DATA_INCOMPLETE: '缺少可信資料',
  STALE_SNAPSHOT: '觀測或政策版本已過期',
  POLICY_UNRESOLVED: '排程政策待核定',
  FIXED_ASSIGNMENT_CONFLICT: '固定占用超過可用容量',
  INFEASIBLE: '已證明沒有可行排程',
  UNKNOWN: '求解器未能判定可行性',
  SOLVER_TIMEOUT: '求解逾時',
  SOLVER_ERROR: '求解器執行失敗',
  CHECK_FAILED: 'Java 獨立驗算失敗',
  NO_REMAINING_TASKS: '沒有剩餘項目可重排',
  ACCESS_DENIED: '沒有操作權限',
}

const nextStatuses: Record<string, string> = {
  GO_NOW: '可出發，請依預計時段接受服務',
  WAIT_TO_DEPART: '請等待，尚未到可出發時間',
  PRECEDENCE_BLOCKED: '前置檢查尚未滿足，請等待',
  ALL_COMPLETED: '所有已選檢查已完成',
  NO_REMAINING_TASKS: '沒有剩餘適用的檢查',
  IN_PROGRESS: '檢查仍在執行中',
  AWAITING_EXECUTION_COMPLETION: '等待可信的檢查完成紀錄',
  DATA_INCOMPLETE: '缺少可信資料，無法提供下一站',
  BASELINE_INVALID: '基準排程在目前快照下已失效',
  CANDIDATE_INVALID: '候選排程在目前快照下已失效',
  STALE_SNAPSHOT: '快照版本已過期',
  UNKNOWN_VISIT: '找不到此受檢者',
  ACCESS_DENIED: '沒有查詢權限',
}

const reasons: Record<string, string> = {
  BASELINE_ORDER: '沿用基準順序',
  VERIFIED_CANDIDATE_ORDER: '沿用可行順序',
  CURRENT_SNAPSHOT_REPLAN: '依目前觀測快照重新安排',
  HARD_ANCHOR_UNOBSERVED: '缺少前置檢查的可信時間紀錄',
  FIXED_EXECUTION_OBSERVATION: '依實際執行固定',
  MANUAL_LOCK: '人工鎖定',
}

const taskStates: Record<string, string> = {
  MOVED: '已調整', UNCHANGED: '未變更', COMPLETED_SINCE_BASELINE: '已完成',
  CANCELLED_SINCE_BASELINE: '已取消', SKIPPED_SINCE_BASELINE: '已略過', NOT_SELECTED: '不適用',
}
const changeFields: Record<string, string> = {
  STATION: '站點', LOCATION: '位置', OFFERING: '服務選項', TIME: '時段', ORDER: '順序', REMOVED: '排除',
}

export function dynamicOutcome(outcome: string) {
  return outcomes[outcome] ?? '服務沒有提供可用候選'
}

function examLabel(item: {examDefId: string; occurrenceNo: number}) {
  return `${item.examDefId} · 第 ${item.occurrenceNo} 次`
}

function lockLabel(item: DynamicStop) {
  if (item.lockKind === 'ACTUAL') return '執行中固定'
  if (item.lockKind === 'MANUAL') return '人工鎖定'
  return null
}

export function NextStation({title, next}: {title: string; next: DynamicNext}) {
  const {versions, stop} = next
  return <Card className="scheduler-card" role="region" aria-label={title}><CardContent>
    <h3>{title}</h3>
    <p className="scheduler-status" role="status">{nextStatuses[next.status] ?? '無法提供下一站'}（{next.status}）</p>
    <p className="hint">狀態依服務查詢時的合成觀測判定，秒數從場次起點計算。</p>
    <dl className="scheduler-details">
      {stop && <>
        <div><dt>檢查／受檢者</dt><dd>{examLabel(stop)} · {stop.visitId}</dd></div>
        <div><dt>站點／位置</dt><dd>{stop.checkpointId} / {stop.locationId}</dd></div>
        <div><dt>預計時段</dt><dd>{stop.startSec}–{stop.endSec} 秒</dd></div>
      </>}
      {next.earliestDepartureSec !== null && <div><dt>最早可出發時間</dt><dd>{next.earliestDepartureSec} 秒</dd></div>}
      {next.plannedDepartureSec !== null && <div><dt>依站點時段建議出發</dt><dd>{next.plannedDepartureSec} 秒</dd></div>}
      <div><dt>原因</dt><dd>{reasons[next.reason] ?? next.reason}</dd></div>
      <div><dt>基準版本</dt><dd>{versions ? `${versions.baselineRunId} / ${versions.baselineRevision}` : '尚未通過版本驗證'}</dd></div>
      {versions?.candidateRunId && <div><dt>候選版本</dt><dd>{versions.candidateRunId} / {versions.candidateRevision}</dd></div>}
      <div><dt>發布狀態</dt><dd>模擬資料／尚未發布（{next.publicationStatus}）</dd></div>
    </dl>
  </CardContent></Card>
}

function timeline(plan: DynamicPlan) {
  function groups(value: DynamicPlan['byVisit']) {
    return value.map(group => ({...group, assignments: group.assignments.map(item => ({
      ...item, examCode: examLabel(item), orderNo: String(item.orderNo),
    }))}))
  }
  return {byVisit: groups(plan.byVisit), byStation: groups(plan.byStation)}
}

function StopCell({item}: {item: DynamicStop | null}) {
  if (!item) return <span>—</span>
  return <>{item.checkpointId} / {item.locationId}<br/>
    {item.startSec}–{item.endSec} 秒 · 順序 {item.orderNo}
    {lockLabel(item) && <><br/><strong>{lockLabel(item)}</strong></>}
  </>
}

const metricFields: [keyof DynamicMetrics, string][] = [
  ['totalWaitingSec', '剩餘總等待（秒）'], ['averageWaitingSec', '剩餘平均等待（秒）'],
  ['maxWaitingSec', '剩餘最長等待（秒）'], ['completionAtSec', '全體完成時點（場次秒）'],
  ['makespanSec', '剩餘排程 Makespan（場次秒）'], ['totalTardinessSec', '總逾時（秒）'], ['tardyVisits', '逾時人數'],
  ['objectiveScore', '策略 Objective Score'],
]

function Metrics({comparison}: {comparison: NonNullable<DynamicResult['comparison']>}) {
  const {metricsComparable, baseline, candidate} = comparison
  return <Card className="scheduler-card"><CardContent>
    <h3>Java 獨立驗算指標</h3>
    <p>{metricsComparable ? '基準與候選使用相同重排時點及剩餘工作範圍。'
      : !baseline.feasible ? '基準排程在目前快照下不可行；基準數值僅供診斷。'
      : '基準與候選指標目前無法比較。'}</p>
    {!baseline.feasible && <ul className="scheduler-diagnostics" aria-label="基準違反條件">
      {baseline.issues.map((issue, index) => <li key={index}>
        <strong>{issue.code}</strong>{issue.checkpointId && ` · 站點 ${issue.checkpointId}`}
        {issue.taskId && ` · Task ${issue.taskId}`}{issue.relatedTaskId && ` / ${issue.relatedTaskId}`}
        {issue.startSec !== null && issue.endSec !== null && ` · ${issue.startSec}–${issue.endSec} 秒`}
      </li>)}
    </ul>}
    <div className="scheduler-dynamic-table" role="region" aria-label="指標表捲動區" tabIndex={0}>
      <Table aria-label="重排前後指標">
        <TableHeader><TableRow><TableHead scope="col">指標</TableHead>
          <TableHead scope="col">{metricsComparable ? '基準' : '基準診斷'}</TableHead>
          <TableHead scope="col">候選</TableHead>
          {metricsComparable && <TableHead scope="col">候選 − 基準</TableHead>}
        </TableRow></TableHeader>
        <TableBody>{metricFields.map(([field, label]) => {
          const before = baseline.metrics?.[field] ?? null
          const after = candidate.metrics?.[field] ?? null
          return <TableRow key={field}>
            <TableCell>{label}</TableCell><TableCell>{before ?? '—'}</TableCell><TableCell>{after ?? '—'}</TableCell>
            {metricsComparable && <TableCell>{before === null || after === null ? '—'
              : Number((Number(after) - Number(before)).toFixed(3))}</TableCell>}
          </TableRow>
        })}</TableBody>
      </Table>
    </div>
  </CardContent></Card>
}

export function DynamicDemoResult({result, comparison, candidate, horizon}: {
  result: DynamicResult; comparison: NonNullable<DynamicResult['comparison']>; candidate: DynamicNext; horizon: number
}) {
  return <>
    <Card className="scheduler-card"><CardContent>
      <h3>動態重排結果</h3>
      <p className="scheduler-result-status" role="status">工作已完成・Java 驗算通過・模擬資料／尚未發布（{result.publicationStatus}）</p>
      <p>求解狀態 {result.solverStatus} · 變動項目 {comparison.changedCount} 項</p>
    </CardContent></Card>
    <NextStation title="動態候選下一站" next={candidate}/>
    <SchedulerTimeline title="原始排程時間軸" result={timeline(comparison.baseline)} extent={horizon}/>
    <SchedulerTimeline title="動態候選排程時間軸" result={timeline(comparison.candidate)} extent={horizon}/>
    <Card className="scheduler-card"><CardContent>
      <h3>新舊路線差異</h3>
      <div className="scheduler-dynamic-table" role="region" aria-label="路線差異表捲動區" tabIndex={0}>
        <Table aria-label="Task occurrence 路線差異">
          <TableHeader><TableRow>
            {['受檢者／檢查', '狀態', '原指派', '候選指派', '變更項目', '原因'].map(label => <TableHead scope="col" key={label}>{label}</TableHead>)}
          </TableRow></TableHeader>
          <TableBody>{comparison.changes.map(item => <TableRow key={`${item.visitId}:${item.taskId}:${item.occurrenceNo}`}>
            <TableCell>{item.visitId} · {examLabel(item)}<br/><small>Task {item.taskId}</small></TableCell>
            <TableCell>{(item.after && lockLabel(item.after)) || (taskStates[item.status] ?? item.status)}</TableCell>
            <TableCell><StopCell item={item.before}/></TableCell><TableCell><StopCell item={item.after}/></TableCell>
            <TableCell>{item.fields.map(field => changeFields[field] ?? field).join('、') || '—'}</TableCell>
            <TableCell>{reasons[item.reason] ?? item.reason}</TableCell>
          </TableRow>)}</TableBody>
        </Table>
      </div>
    </CardContent></Card>
    <Metrics comparison={comparison}/>
    {result.t11 && <Card className="scheduler-card"><CardContent>
      <h3>T11 合成證據</h3>
      <p>動態 SOFT 權重待核定，Objective Score 尚未納入 T11。</p>
      <ul className="scheduler-diagnostics">
        {result.t11.findings.map(finding => <li key={`${finding.visitId}:${finding.taskId}:${finding.occurrenceNo}`}>
          {finding.visitId} · Task {finding.taskId} · 第 {finding.occurrenceNo} 次 · {finding.applicability} · {finding.evidence}
          {finding.foodIntakeAtSec !== null && ` · 進食觀測 ${finding.foodIntakeAtSec} 秒`} · {finding.dynamicScoring}
        </li>)}
      </ul>
    </CardContent></Card>}
  </>
}
