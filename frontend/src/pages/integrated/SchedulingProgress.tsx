import type {IntegratedProgress} from '../../api/v2SchedulerIntegratedDemoApi'

const kindLabel: Record<IntegratedProgress['kind'], string> = {
  INITIAL:'初始排程', REPLAN:'自動重排', CANDIDATE:'重排候選（P5）',
}
const phaseLabel: Record<IntegratedProgress['phase'], string> = {
  SUBMITTED:'已送出', SOLVING:'求解中', VALIDATING:'Java 驗算中', DONE:'完成', FAILED:'失敗',
}
const steps = ['SUBMITTED', 'SOLVING', 'VALIDATING', 'DONE'] as const

/** Server-computed milliseconds as 秒 or 分秒; never a client-side estimate. */
export function formatElapsed(ms: number): string {
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} 秒`
  const seconds = Math.floor(ms / 1000)
  return `${Math.floor(seconds / 60)} 分 ${seconds % 60} 秒`
}

/**
 * V2.1 U2: the latest scheduling job exactly as the server reports it — real phase, server elapsed time, solver status
 * and Java verification. No percentage: the solver does not report one. Updated by the page's regular polling.
 */
export function SchedulingProgress({progress}: {progress: IntegratedProgress | null}) {
  if (!progress) return null
  const running = progress.finishedAt === null
  const reached = progress.phase === 'FAILED' ? -1 : steps.indexOf(progress.phase)
  return <div className="integrated-progress" data-phase={progress.phase} role="status" aria-live="polite"
    aria-label={`${kindLabel[progress.kind]}進度`}>
    <p><strong>{kindLabel[progress.kind]}</strong>：{phaseLabel[progress.phase]}
      {' · '}{running ? '已經過' : '共'} {formatElapsed(progress.elapsedMs)}（伺服器計時）</p>
    <ol className="integrated-progress-steps">
      {steps.map((step, index) => <li key={step} data-done={reached > index || progress.phase === 'DONE' ? 'true' : undefined}
        aria-current={progress.phase === step && running ? 'step' : undefined}>{phaseLabel[step]}</li>)}
    </ol>
    {(progress.solverStatus || progress.javaValidation || !running) && <p className="integrated-progress-result">
      求解 {progress.solverStatus ?? '—'} · Java 驗算 {progress.javaValidation ?? '—'}
      {!running && progress.outcome && <> · 結果 <code>{progress.outcome}</code></>}
    </p>}
  </div>
}
