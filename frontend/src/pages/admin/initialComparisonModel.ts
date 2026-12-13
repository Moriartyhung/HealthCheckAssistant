/**
 * 初排比較的顯示模型（純函數）。所有數值都來自後端回傳的候選與指標；
 * 此檔不產生新的排程結果，只負責計算標記、相對基準的差異與比例尺。
 */
import type {ComparisonCandidate, ComparisonMetrics} from '../../api/v2OneClickApi'

export const BASELINE_STRATEGY = 'GENERAL_DISPATCH'

export const STRATEGY_LABELS: Record<string, string> = {
  GENERAL_DISPATCH: '規則式派工（基準）',
  MIN_TOTAL_WAITING_TIME: '最小化總等待時間',
  MIN_MAKESPAN: '最小化整批完成時間',
  MIN_MAX_WAITING_TIME: '最小化最長等待時間',
  MIN_TOTAL_TARDINESS: '最小化總逾時時間',
}

/** 每種策略主要改善的問題（依後端實際支援的策略）。 */
export const STRATEGY_PURPOSE: Record<string, string> = {
  GENERAL_DISPATCH: '依到達順序安排最早可用時段，作為比較基準。',
  MIN_TOTAL_WAITING_TIME: '減少所有受檢者加總的等待時間。',
  MIN_MAKESPAN: '讓整批健檢最早結束。',
  MIN_MAX_WAITING_TIME: '避免個別受檢者等太久，縮短最長等待。',
  MIN_TOTAL_TARDINESS: '減少超過預定完成時間的情形。',
}

/** 沒有可用方案時的一般用語；原始代碼保留在進階分析中。 */
const UNAVAILABLE: Record<string, string> = {
  UNKNOWN: '在求解時間上限內未找到可行方案',
  TIMEOUT: '在求解時間上限內未找到可行方案',
  INFEASIBLE: '此策略在目前條件下沒有可行方案',
  CHECK_FAILED: '方案未通過可行性檢查，不可套用',
  SOLVER_ERROR: '求解過程發生錯誤，未產生方案',
}
/** 通過驗算但自身目標劣於基準：照實顯示數字，但不提供套用（保底機制）。 */
export const WORSE_THAN_BASELINE = 'WORSE_THAN_BASELINE'
const UNAVAILABLE_BY_CODE: Record<string, string> = {
  SOLVER_TIMEOUT: '在求解時間上限內未找到可行方案',
  SOLVER_EXECUTION_FAILED: '求解過程發生錯誤，未產生方案',
}

/** 求解結果的一般用語。 */
export function solverResultText(row: Pick<ComparisonRow, 'isBaseline' | 'selectable' | 'solverStatus' | 'errorCode'>): string {
  if (!row.selectable && row.errorCode === WORSE_THAN_BASELINE) {
    return '此方案的目標值比規則式基準差，不提供套用；可改選規則式基準'
  }
  if (!row.selectable) return UNAVAILABLE[row.solverStatus] ?? UNAVAILABLE_BY_CODE[row.errorCode ?? ''] ?? '此策略沒有產生可用方案'
  if (row.isBaseline) return '規則式排程完成，可行性檢查通過'
  if (row.solverStatus === 'OPTIMAL') return '已找到並證明最佳解，可行性檢查通過'
  if (row.solverStatus === 'FEASIBLE') return '已找到可行解（未證明最佳），可行性檢查通過'
  return `可行性檢查通過（${row.solverStatus}）`
}

export type Marker = '整體完成最快' | '平均等待最短' | '最長等待最短' | '逾時最少'

export interface ComparisonRow {
  strategy: string
  label: string
  isBaseline: boolean
  /** 只有 candidateVersion 存在的列可以套用（後端已通過 Java 驗算）。 */
  selectable: boolean
  candidateVersion: string | null
  solverStatus: string
  errorCode: string | null
  metrics: ComparisonMetrics | null
  /** 後端回報的完成時間節省秒數；正值代表比基準省時，負值代表增加。 */
  makespanSavedSec: number | null
  /** 後端以規則式基準作為此策略的求解起點。 */
  warmStart: boolean
  /** V2.3：產生此方案的排程引擎；基準列為 null。 */
  engine: string | null
  javaValidation: string
  /** 此策略最小化的指標，以及基準與此方案在該指標上的值（秒）與改善率（%）。 */
  objectiveMetric: string | null
  baselineObjectiveValue: number | null
  objectiveScore: number | null
  objectiveImprovementPercent: number | null
  /** 技術追溯資訊（求解器原始回報）。 */
  objectiveValue: string | null
  bestBound: string | null
  relativeGap: string | null
  solverRuntimeSec: string | null
  elapsedMs: number
}

/** 目標指標的中文名稱。 */
export const OBJECTIVE_LABELS: Record<string, string> = {
  totalWaitingSec: '總等待時間',
  makespanSec: '整批完成時間',
  maxWaitingSec: '最長等待時間',
  totalTardinessSec: '總逾時時間',
}

/** 「目標：基準 → 此方案（改善率）」；沒有資料時回傳 null。 */
export function objectiveText(row: Pick<ComparisonRow, 'objectiveMetric' | 'baselineObjectiveValue' | 'objectiveScore' | 'objectiveImprovementPercent'>): string | null {
  if (!row.objectiveMetric || row.baselineObjectiveValue === null || row.objectiveScore === null) return null
  const name = OBJECTIVE_LABELS[row.objectiveMetric] ?? row.objectiveMetric
  const change = row.objectiveImprovementPercent === null
    ? (row.objectiveScore === row.baselineObjectiveValue ? '與基準相同' : '基準為 0，不計算比例')
    : `${row.objectiveImprovementPercent >= 0 ? '改善' : '變差'} ${Math.abs(row.objectiveImprovementPercent).toFixed(1)}%`
  return `${name}：基準 ${formatMinutes(row.baselineObjectiveValue)} → 此方案 ${formatMinutes(row.objectiveScore)}（${change}）`
}

/** Java 驗算結果的一般用語。 */
export function validationText(value: string): string {
  if (value === 'PASSED') return 'Java 驗算：通過'
  if (value === 'FAILED') return 'Java 驗算：未通過'
  return 'Java 驗算：未執行（沒有可驗算的方案）'
}

export function buildRows(candidates: ComparisonCandidate[]): ComparisonRow[] {
  return candidates.map(({candidateVersion, result}) => ({
    strategy: result.strategy,
    label: STRATEGY_LABELS[result.strategy] ?? result.strategy,
    isBaseline: result.strategy === BASELINE_STRATEGY,
    selectable: candidateVersion !== null,
    candidateVersion,
    solverStatus: result.status,
    errorCode: result.errorCode,
    metrics: result.metrics,
    makespanSavedSec: result.makespanSavedSec,
    warmStart: result.warmStart === true,
    engine: result.engine ?? null,
    javaValidation: result.javaValidation,
    objectiveMetric: result.objectiveMetric ?? null,
    baselineObjectiveValue: result.baselineObjectiveValue ?? null,
    objectiveScore: result.objectiveScore ?? null,
    objectiveImprovementPercent: result.objectiveImprovementPercent ?? null,
    objectiveValue: result.objectiveValue,
    bestBound: result.bestBound,
    relativeGap: result.relativeGap,
    solverRuntimeSec: result.solverRuntimeSec,
    elapsedMs: result.elapsedMs,
  }))
}

export function baselineRow(rows: ComparisonRow[]): ComparisonRow | undefined {
  return rows.find(row => row.isBaseline && row.metrics !== null)
}

/**
 * 依實際指標計算標記。只比較可選且有指標的列；同分者全部標記。
 * 沒有任何可比較列時回傳空物件，不得硬指定最佳方案。
 */
export function markersByStrategy(rows: ComparisonRow[]): Record<string, Marker[]> {
  const comparable = rows.filter(row => row.selectable && row.metrics !== null)
  const result: Record<string, Marker[]> = {}
  if (comparable.length === 0) return result
  const pick = (name: Marker, value: (metrics: ComparisonMetrics) => number) => {
    const best = Math.min(...comparable.map(row => value(row.metrics!)))
    for (const row of comparable) {
      if (value(row.metrics!) === best) (result[row.strategy] ??= []).push(name)
    }
  }
  pick('整體完成最快', metrics => metrics.makespanSec)
  pick('平均等待最短', metrics => metrics.averageWaitingSec)
  pick('最長等待最短', metrics => metrics.maxWaitingSec)
  pick('逾時最少', metrics => metrics.tardyVisits)
  return result
}

/** 相對基準的差異（秒，正值代表改善、負值代表增加）；沒有基準或指標時回傳 null。 */
export interface RelativeGain {
  makespanSec: number
  averageWaitingSec: number
  maxWaitingSec: number
  makespanPercent: number | null
  averageWaitingPercent: number | null
  maxWaitingPercent: number | null
}

export function relativeGain(baseline: ComparisonMetrics | null | undefined, row: ComparisonMetrics | null): RelativeGain | null {
  if (!baseline || !row) return null
  return {
    makespanSec: baseline.makespanSec - row.makespanSec,
    averageWaitingSec: baseline.averageWaitingSec - row.averageWaitingSec,
    maxWaitingSec: baseline.maxWaitingSec - row.maxWaitingSec,
    makespanPercent: improvementPercent(baseline.makespanSec, row.makespanSec),
    averageWaitingPercent: improvementPercent(baseline.averageWaitingSec, row.averageWaitingSec),
    maxWaitingPercent: improvementPercent(baseline.maxWaitingSec, row.maxWaitingSec),
  }
}

/** 分母為零或無效時回傳 null，絕不捏造百分比。 */
export function improvementPercent(baseValue: number, value: number): number | null {
  if (!Number.isFinite(baseValue) || !Number.isFinite(value) || baseValue <= 0) return null
  return ((baseValue - value) / baseValue) * 100
}

/** 以分鐘顯示秒數，保留一位小數。 */
export function formatMinutes(seconds: number): string {
  return `${(seconds / 60).toFixed(1)} 分鐘`
}

/** 有符號的差異文字：節省或增加，不把增加顯示為節省。 */
export function describeDelta(seconds: number): string {
  if (seconds > 0) return `節省 ${formatMinutes(seconds)}`
  if (seconds < 0) return `增加 ${formatMinutes(-seconds)}`
  return '與基準相同'
}

/** 水平長條寬度（百分比），同一張圖共用同一個最大值作為比例尺。 */
export function barPercentages(values: (number | null)[]): (number | null)[] {
  const finite = values.filter((value): value is number => value !== null && Number.isFinite(value) && value >= 0)
  const max = finite.length ? Math.max(...finite) : 0
  return values.map(value => {
    if (value === null || !Number.isFinite(value) || value < 0 || max === 0) return null
    return (value / max) * 100
  })
}
