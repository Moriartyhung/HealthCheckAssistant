import type {Task} from '../../types/v2Visit'

export interface VisitProgress { requiredCompleted: number; requiredTotal: number; percent: number }

/**
 * 【前端暫定計算，待後端確認是否由伺服器提供（DTO 清單 #2）】
 * 分子：required 且 COMPLETED 的項目；分母：required 且不是 CANCELLED 的項目。
 */
export function computeProgress(tasks: readonly Task[]): VisitProgress {
  const counted = tasks.filter(task => task.required && task.status !== 'CANCELLED')
  const requiredCompleted = counted.filter(task => task.status === 'COMPLETED').length
  const requiredTotal = counted.length
  return {requiredCompleted, requiredTotal, percent: requiredTotal === 0 ? 0 : Math.round(requiredCompleted / requiredTotal * 100)}
}

/** 尚未完成的必做項目（用於提醒區）。 */
export function pendingRequiredTasks(tasks: readonly Task[]): Task[] {
  return tasks.filter(task => task.required && !['COMPLETED', 'CANCELLED', 'SKIPPED'].includes(task.status))
}
