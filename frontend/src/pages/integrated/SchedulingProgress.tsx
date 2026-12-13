import type {IntegratedProgress} from '../../api/v2SchedulerIntegratedDemoApi'
import {JobProgress} from '../../components/JobProgress'

export const STRATEGY_NAMES: Record<string, string> = {
  GENERAL_DISPATCH: '規則式派工（基準）',
  MIN_TOTAL_WAITING_TIME: '最小化總等待時間',
  MIN_MAKESPAN: '最小化整批完成時間',
  MIN_MAX_WAITING_TIME: '最小化最長等待時間',
  MIN_TOTAL_TARDINESS: '最小化總逾時時間',
}

const runningTitle: Record<IntegratedProgress['kind'], string> = {
  INITIAL: '正在產生健檢排程',
  INITIAL_COMPARISON: '正在產生健檢排程比較',
  REPLAN: '正在進行動態排程調整',
  CANDIDATE: '正在重新規劃排程',
}
const jobName: Record<IntegratedProgress['kind'], string> = {
  INITIAL: '健檢排程', INITIAL_COMPARISON: '健檢排程比較', REPLAN: '動態排程調整', CANDIDATE: '重新規劃排程',
}
export const phaseText: Record<IntegratedProgress['phase'], string> = {
  SUBMITTED: '已送出，等待排程資源',
  PREPARING: '正在整理場次資料',
  SOLVING: '正在計算排程',
  VALIDATING: '正在檢查排程是否可行',
  DONE: '已完成',
  FAILED: '未完成',
}

/** Server-computed milliseconds as 秒 or 分秒; never a client-side estimate. */
export function formatElapsed(ms: number): string {
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} 秒`
  const seconds = Math.floor(ms / 1000)
  return `${Math.floor(seconds / 60)} 分 ${seconds % 60} 秒`
}

/**
 * 最近一次排程工作的進度，完全依伺服器回報：執行中顯示共用進度條，完成或失敗後顯示一行結果。
 * 初始排程比較與動態排程調整共用同一個進度元件。
 */
export function SchedulingProgress({progress}: {progress: IntegratedProgress | null}) {
  if (!progress) return null
  if (progress.finishedAt === null) {
    const strategy = progress.currentStrategy ? STRATEGY_NAMES[progress.currentStrategy] ?? progress.currentStrategy : null
    return <JobProgress title={runningTitle[progress.kind]} stage={phaseText[progress.phase]} detail={strategy}
      done={progress.completedStrategies} total={progress.totalStrategies} elapsedMs={progress.elapsedMs}/>
  }
  const failed = progress.phase === 'FAILED'
  return <p className="integrated-progress-line" data-phase={progress.phase} role="status">
    {jobName[progress.kind]}{failed ? '未完成，現行排程維持不變' : '已完成'} · 用時 {formatElapsed(progress.elapsedMs)}
  </p>
}
