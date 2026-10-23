import type {ExecutionStatus, FlowRole, TaskStatus, VariantCode, VisitStatus} from '../../../types/v2Visit'

const sessionStatusLabels: Record<string, string> =
  {DRAFT: 'DRAFT — 準備中，尚未開場', OPEN: 'OPEN — 已開場', CLOSED: 'CLOSED — 已結束', ARCHIVED: 'ARCHIVED — 已封存'}
/** Demo 的 OPEN 是模擬開場，另外標示。未知代碼原樣顯示。 */
export const sessionStatusText = (status: string, demo = false) =>
  demo && status === 'OPEN' ? 'OPEN — 模擬開場（Demo）' : sessionStatusLabels[status] ?? status
export const visitStatusText: Record<VisitStatus, string> =
  {PLANNED: '已登記', CHECKED_IN: '已報到', FINISHED: '已完成', CANCELLED: '已取消', ARCHIVED: '封存'}
export const taskStatusText: Record<TaskStatus, string> =
  {PENDING: '待檢查', QUEUED: '排隊中', IN_PROGRESS: '檢查中', COMPLETED: '已完成', CANCELLED: '已取消', SKIPPED: '已略過'}
export const executionStatusText: Record<ExecutionStatus, string> =
  {QUEUED: '排隊中', IN_PROGRESS: '進行中', COMPLETED: '已完成', ABORTED: '已中止'}
export const flowRoleText: Record<FlowRole, string> = {FIRST: '首站服務', NORMAL: '一般', LAST: '末站服務'}
export const variantText: Record<VariantCode, string> = {UNKNOWN: '未確定', GENERAL: '一般', ABDOMEN: '腹部'}
/** ISO-offset 時間只顯示「日期 時:分」；null 顯示破折號，不補值。 */
export const showTime = (value: string | null) => value ? value.replace('T', ' ').slice(0, 16) : '—'
