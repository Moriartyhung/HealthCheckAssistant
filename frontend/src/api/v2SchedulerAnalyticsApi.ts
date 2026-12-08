import type {SchedulerStrategy} from './v2SchedulerDemoApi'

type Measure = number | string
export type AnalyticsMode = 'COLD' | 'WARM'
export type AnalyticsValidation = 'PASSED' | 'REJECTED' | 'NOT_RUN'
export type AnalyticsMetric = 'totalWaitingSec' | 'averageWaitingSec' | 'maxWaitingSec' | 'makespanSec'
  | 'averageVisitDurationSec' | 'totalTravelSec' | 'averageTravelSec' | 'totalTardinessSec' | 'tardyVisits'
type Values = Record<string, Measure | null>
export type AnalyticsMetrics = Record<AnalyticsMetric, Measure> & {stationUtilizationPercent: Values}

export interface AnalyticsScenario {
  id: string
  visitCount: number
  horizonSec: number
  solverBudgetSec: number
  allowedSolverBudgetsSec?: number[]
}

export interface AnalyticsSaved {
  id: string
  label: string
  scenarioId: string
  mode: AnalyticsMode
  recordedAt: string
}

export interface AnalyticsAssignment {
  visitId: string
  taskId: string
  checkpointId: string
  startSec: number
  endSec: number
  orderNo: string
}

export interface AnalyticsBaseline {
  status: string
  javaValidation: AnalyticsValidation
  hardConstraintValidation: AnalyticsValidation
  errorCode: string | null
  inputHash: string
  metrics: AnalyticsMetrics | null
  assignments: AnalyticsAssignment[]
  unassignedTaskIds: string[]
}

interface AnalyticsSelection {
  source: 'GENERAL_DISPATCH' | 'CP_SAT' | 'NONE'
  objective: Measure | null
  metrics: AnalyticsMetrics | null
  assignments: AnalyticsAssignment[]
}

export interface AnalyticsStrategy {
  strategy: SchedulerStrategy
  solverStatus: string
  objectiveValue: Measure | null
  bestBound: Measure | null
  relativeGap: Measure | null
  runtimeSec: Measure | null
  optimalityProven: boolean
  javaValidation: AnalyticsValidation
  hardConstraintValidation: AnalyticsValidation
  errorCode: string | null
  inputHash: string
  metrics: AnalyticsMetrics | null
  baselineObjective: Measure | null
  improvementPercent: Values
  utilizationChangePoints: Values
  assignments: AnalyticsAssignment[]
  selected: AnalyticsSelection
}

export interface AnalyticsReport {
  scenarioId: string
  mode: AnalyticsMode
  recordedAt: string
  source: 'LIVE' | 'SAVED'
  horizonSec: number
  inputHash: string
  solverLimits: {wallTimeSec: number; numWorkers: number; randomSeed: number; maxDeterministicTime: Measure | null}
  baseline: AnalyticsBaseline
  strategies: AnalyticsStrategy[]
  experiment?: {
    repetition?: number
    snapshotHash?: string
    fixtureInputHash?: string
    environment?: {operatingSystem: string; architecture: string; javaVersion: string; pythonAndOrTools: string}
  }
  elapsedSec?: number | null
  stationLabels?: Record<string, string>
  taskNames?: Record<string, string>
  taskLabels: Record<string, string>
  visitLabels: Record<string, string>
}

export interface AnalyticsJob {
  id: string
  scenarioId: string
  mode: AnalyticsMode
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'
  completedCount: number
  totalCount: number
  activity: string | null
  elapsedSec: number
  solverBudgetSec: number | null
  report: AnalyticsReport | null
  errorCode: string | null
}

export const analyticsStrategies: readonly SchedulerStrategy[] = [
  'MIN_TOTAL_WAITING_TIME', 'MIN_MAKESPAN', 'MIN_MAX_WAITING_TIME', 'MIN_TOTAL_TARDINESS',
]

const keys: readonly AnalyticsMetric[] = [
  'totalWaitingSec', 'averageWaitingSec', 'maxWaitingSec', 'makespanSec', 'averageVisitDurationSec',
  'totalTravelSec', 'averageTravelSec', 'totalTardinessSec', 'tardyVisits',
]

const object = (value: unknown): value is Record<string, unknown> => value !== null && typeof value === 'object' && !Array.isArray(value)
const identifier = (value: unknown): value is string => typeof value === 'string' && /^[A-Za-z0-9_-]+$/.test(value)
const text = (value: unknown): value is string => typeof value === 'string' && value.length > 0
const integer = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
const mode = (value: unknown): value is AnalyticsMode => value === 'COLD' || value === 'WARM'
const date = (value: unknown): value is string => text(value) && Number.isFinite(Date.parse(value))
const hash = (value: unknown): value is string => text(value) && /^[a-f0-9]{64}$/.test(value)
const number = (value: unknown): value is Measure => (typeof value === 'number' || (typeof value === 'string' && value.trim() !== ''))
  && Number.isFinite(Number(value))
const nullableNumber = (value: unknown): value is Measure | null => value === null || number(value)
const validation = (value: unknown): value is AnalyticsValidation => value === 'PASSED' || value === 'REJECTED' || value === 'NOT_RUN'
const nullableText = (value: unknown): value is string | null => value === null || text(value)
const values = (value: unknown): value is Values => object(value) && Object.values(value).every(nullableNumber)
const labels = (value: unknown): value is Record<string, string> => object(value) && Object.values(value).every(text)

function metrics(value: unknown): value is AnalyticsMetrics {
  return object(value) && keys.every(key => number(value[key]) && Number(value[key]) >= 0)
    && values(value.stationUtilizationPercent)
}

function assignment(value: unknown, horizon: number): value is AnalyticsAssignment {
  return object(value) && identifier(value.visitId) && identifier(value.taskId) && identifier(value.checkpointId)
    && typeof value.orderNo === 'string' && /^\d+$/.test(value.orderNo) && integer(value.startSec)
    && integer(value.endSec) && value.startSec < value.endSec && value.endSec <= horizon
}

function assignments(value: unknown, horizon: number): value is AnalyticsAssignment[] {
  return Array.isArray(value) && value.every(row => assignment(row, horizon))
}

function withMetrics(value: Record<string, unknown>, horizon: number) {
  return (value.metrics === null || metrics(value.metrics)) && assignments(value.assignments, horizon)
}

function selection(value: unknown, horizon: number) {
  return object(value) && (value.source === 'GENERAL_DISPATCH' || value.source === 'CP_SAT' || value.source === 'NONE')
    && nullableNumber(value.objective) && withMetrics(value, horizon)
}

function experiment(value: unknown) {
  if (value === undefined) return true
  if (!object(value)) return false
  const env = value.environment
  return (value.repetition === undefined || integer(value.repetition))
    && (value.snapshotHash === undefined || hash(value.snapshotHash))
    && (value.fixtureInputHash === undefined || hash(value.fixtureInputHash))
    && (env === undefined || (object(env) && text(env.operatingSystem) && text(env.architecture)
      && text(env.javaVersion) && text(env.pythonAndOrTools)))
}

function report(value: unknown): value is AnalyticsReport {
  if (!object(value) || !identifier(value.scenarioId) || !mode(value.mode) || !date(value.recordedAt)
    || (value.source !== 'LIVE' && value.source !== 'SAVED') || !integer(value.horizonSec) || !value.horizonSec
    || !hash(value.inputHash) || !labels(value.taskLabels) || !labels(value.visitLabels) || !experiment(value.experiment)
    || (value.stationLabels !== undefined && !labels(value.stationLabels))
    || (value.taskNames !== undefined && !labels(value.taskNames))
    || (value.elapsedSec != null && (typeof value.elapsedSec !== 'number' || !Number.isFinite(value.elapsedSec) || value.elapsedSec < 0))) return false
  const {baseline, horizonSec, inputHash, solverLimits, strategies} = value
  return object(solverLimits) && integer(solverLimits.wallTimeSec) && integer(solverLimits.numWorkers)
    && integer(solverLimits.randomSeed) && nullableNumber(solverLimits.maxDeterministicTime)
    && object(baseline) && text(baseline.status) && validation(baseline.javaValidation)
    && validation(baseline.hardConstraintValidation) && nullableText(baseline.errorCode)
    && baseline.inputHash === inputHash && withMetrics(baseline, horizonSec)
    && Array.isArray(baseline.unassignedTaskIds) && baseline.unassignedTaskIds.every(identifier)
    && Array.isArray(strategies) && new Set(strategies.map(row => object(row) && row.strategy)).size === strategies.length
    && strategies.every(row => object(row) && analyticsStrategies.some(key => key === row.strategy)
      && text(row.solverStatus) && validation(row.javaValidation) && validation(row.hardConstraintValidation)
      && nullableText(row.errorCode) && nullableNumber(row.objectiveValue) && nullableNumber(row.bestBound)
      && nullableNumber(row.relativeGap) && nullableNumber(row.runtimeSec) && nullableNumber(row.baselineObjective)
      && typeof row.optimalityProven === 'boolean' && row.inputHash === inputHash && withMetrics(row, horizonSec)
      && values(row.improvementPercent) && values(row.utilizationChangePoints)
      && selection(row.selected, horizonSec))
}

function scenario(value: unknown): value is AnalyticsScenario {
  return object(value) && identifier(value.id) && integer(value.visitCount) && value.visitCount > 0
    && integer(value.horizonSec) && value.horizonSec > 0 && integer(value.solverBudgetSec) && value.solverBudgetSec > 0
    && (value.allowedSolverBudgetsSec === undefined || (Array.isArray(value.allowedSolverBudgetsSec)
      && value.allowedSolverBudgetsSec.includes(value.solverBudgetSec)
      && value.allowedSolverBudgetsSec.every(budget => integer(budget) && budget > 0 && budget <= 90)
      && new Set(value.allowedSolverBudgetsSec).size === value.allowedSolverBudgetsSec.length))
}

function saved(value: unknown): value is AnalyticsSaved {
  return object(value) && identifier(value.id) && text(value.label) && identifier(value.scenarioId)
    && mode(value.mode) && date(value.recordedAt)
}

function job(value: unknown, scenarioId: string, runMode: AnalyticsMode, expectedId?: string): value is AnalyticsJob {
  return object(value) && identifier(value.id) && (expectedId === undefined || value.id === expectedId)
    && value.scenarioId === scenarioId && value.mode === runMode
    && ['QUEUED', 'RUNNING', 'COMPLETED', 'FAILED'].some(status => status === value.status)
    && integer(value.completedCount) && integer(value.totalCount) && value.totalCount > 0
    && value.completedCount <= value.totalCount && nullableText(value.activity)
    && typeof value.elapsedSec === 'number' && Number.isFinite(value.elapsedSec) && value.elapsedSec >= 0
    && (value.solverBudgetSec === null || integer(value.solverBudgetSec)) && nullableText(value.errorCode)
    && (value.report === null ? value.status !== 'COMPLETED'
      : (value.status === 'COMPLETED' || value.status === 'FAILED') && report(value.report)
        && value.report.source === 'LIVE' && value.report.scenarioId === scenarioId && value.report.mode === runMode)
}

type Request = (path: string, signal: AbortSignal) => Promise<unknown>
type Submit = (path: string, signal: AbortSignal, headers?: HeadersInit, body?: string) => Promise<unknown>

export function createSchedulerAnalyticsApi(request: Request, submit: Submit, pause: (signal: AbortSignal) => Promise<void>,
                                            invalid: () => Error) {
  return {
    async catalog(signal: AbortSignal) {
      const [scenarios, presets] = await Promise.all([
        request('/analytics/scenarios', signal), request('/analytics/saved', signal),
      ])
      if (!Array.isArray(scenarios) || !scenarios.every(scenario) || !Array.isArray(presets)
        || !presets.every(saved) || new Set(scenarios.map(row => row.id)).size !== scenarios.length
        || new Set(presets.map(row => row.id)).size !== presets.length) throw invalid()
      return {scenarios, saved: presets}
    },
    async load(savedRecord: AnalyticsSaved, signal: AbortSignal) {
      const value = await request(`/analytics/saved/${encodeURIComponent(savedRecord.id)}`, signal)
      if (!report(value) || value.source !== 'SAVED' || value.scenarioId !== savedRecord.scenarioId
        || value.mode !== savedRecord.mode) throw invalid()
      return value
    },
    async save(jobId: string, signal: AbortSignal) {
      const value = await submit(`/analytics/jobs/${encodeURIComponent(jobId)}/save`, signal)
      if (!saved(value)) throw invalid()
      return value
    },
    async run(scenarioId: string, runMode: AnalyticsMode, signal: AbortSignal, onProgress: (snapshot: AnalyticsJob) => void,
              solverBudgetSec?: number) {
      let value = await submit('/analytics/jobs', signal, {'Content-Type':'application/json'},
        JSON.stringify({scenarioId, mode: runMode, solverBudgetSec}))
      if (!job(value, scenarioId, runMode)) throw invalid()
      let snapshot = value
      const id = snapshot.id
      onProgress(snapshot)
      while (snapshot.status === 'QUEUED' || snapshot.status === 'RUNNING') {
        await pause(signal)
        value = await request(`/analytics/jobs/${encodeURIComponent(id)}`, signal)
        if (!job(value, scenarioId, runMode, id)) throw invalid()
        snapshot = value
        onProgress(snapshot)
      }
      if (snapshot.report && solverBudgetSec !== undefined && snapshot.report.solverLimits.wallTimeSec !== solverBudgetSec) throw invalid()
      return snapshot
    },
  }
}

export type SchedulerAnalyticsApi = ReturnType<typeof createSchedulerAnalyticsApi>
