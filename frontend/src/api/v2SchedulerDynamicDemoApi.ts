import type {SchedulerMetrics, SchedulerStrategy} from './v2SchedulerDemoApi'

type Version = {baselineRunId: string; baselineRevision: string; snapshotHash: string}
type Context = {replanAtSec: number; epochAt: string; timezoneRegion: string; horizonSec: number}
type Versions = Version & {candidateRunId: string | null; candidateRevision: string | null}
export type DynamicStep = Context & Version & {
  id: string; label: string; observationRevision: string; policyRevision: string
  visitAliases: string[]; evidenceValidUntilSec: number; hasT11Evidence: boolean
}
export type DynamicScenario = {id: string; label: string; steps: DynamicStep[]}
export type DynamicStop = {
  visitId: string; taskId: string; examDefId: string; occurrenceNo: number; offeringId: string
  checkpointId: string; locationId: string; startSec: number; endSec: number; orderNo: number
  lockKind: 'ACTUAL' | 'MANUAL' | 'NONE'
}
export type DynamicNext = {
  source: 'BASELINE_PLAN' | 'REPLAN_CANDIDATE'; planKind: string | null; status: string; visitId: string
  stop: DynamicStop | null; earliestDepartureSec: number | null; plannedDepartureSec: number | null
  reason: string; versions: Versions | null; publicationStatus: 'NOT_PUBLISHED'
}
type DynamicBaseline = Context & {scenarioId: string; stepId: string; visitAlias: string; next: DynamicNext}
export type DynamicMetrics = Omit<SchedulerMetrics, 'tardyVisits' | 'totalTardinessSec'> & {
  visitCount: number; completionAtSec: number; totalTardinessSec: number | null; tardyVisits: number | null; objectiveScore: number
}
export type DynamicPlan = {
  runId: string; revision: string; feasible: boolean
  issues: {code: string; taskId: string | null; relatedTaskId: string | null; checkpointId: string | null; startSec: number | null; endSec: number | null}[]
  byVisit: DynamicGroup[]; byStation: DynamicGroup[]; metrics: DynamicMetrics | null
}
type DynamicGroup = {id: string; label: string; assignments: DynamicStop[]}
type DynamicComparison = {
  versions: Versions; replanAtSec: number; epochAt: string; strategy: string
  baseline: DynamicPlan; candidate: DynamicPlan; changedCount: number; metricsComparable: boolean
  changes: {visitId: string; taskId: string; examDefId: string; occurrenceNo: number; status: string
    before: DynamicStop | null; after: DynamicStop | null; fields: string[]; reason: string}[]
}
export type DynamicResult = {
  outcome: string; errorCode: string | null; solverStatus: string | null; javaValidation: string
  terminationReason: string | null; publicationStatus: 'NOT_PUBLISHED'
  capacityConflict: {checkpointId: string; startSec: number; endSec: number} | null
  baselineNext: DynamicNext | null; candidateNext: DynamicNext | null; comparison: DynamicComparison | null
  t11: {outcome: string; versions: Versions; publicationStatus: 'NOT_PUBLISHED'
    findings: {visitId: string; taskId: string; occurrenceNo: number; applicability: string
      evidence: string; foodIntakeAtSec: number | null; strength: string; dynamicScoring: string}[]} | null
}
type DynamicJob = Context & {
  id: string; status: 'RUNNING' | 'COMPLETED'; scenarioId: string; stepId: string
  strategy: SchedulerStrategy; visitAlias: string; version: Version; observationRevision: string; policyRevision: string
  evidenceValidUntilSec: number; publicationStatus: 'NOT_PUBLISHED'; result: DynamicResult | null
}
type Request = (path: string, signal: AbortSignal, headers?: HeadersInit) => Promise<unknown>
const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value)
const id = (value: unknown) => typeof value === 'string' && /^[a-z][a-z0-9-]{0,47}$/.test(value)
const alias = (value: unknown) => typeof value === 'string' && /^SYN-[\w-]{1,120}$/.test(value)
const versionId = (value: unknown) => typeof value === 'string' && /^[\w.:-]{1,128}$/.test(value)
const string = (value: unknown): value is string => typeof value === 'string' && value.length > 0
const natural = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 0

function step(value: unknown): value is DynamicStep {
  return record(value) && id(value.id) && string(value.label) && versionId(value.baselineRunId)
    && versionId(value.baselineRevision) && typeof value.snapshotHash === 'string' && /^[a-f0-9]{64}$/.test(value.snapshotHash)
    && string(value.observationRevision) && string(value.policyRevision)
    && Array.isArray(value.visitAliases) && value.visitAliases.every(alias) && new Set(value.visitAliases).size === value.visitAliases.length
    && natural(value.replanAtSec) && natural(value.horizonSec) && value.replanAtSec <= value.horizonSec
    && natural(value.evidenceValidUntilSec) && typeof value.epochAt === 'string' && Number.isFinite(Date.parse(value.epochAt))
    && string(value.timezoneRegion) && typeof value.hasT11Evidence === 'boolean'
}

function versionsMatch(value: unknown, selected: DynamicStep) {
  return record(value) && value.baselineRunId === selected.baselineRunId
    && value.baselineRevision === selected.baselineRevision && value.snapshotHash === selected.snapshotHash
}

function contextMatches(value: Record<string, unknown>, selected: DynamicStep) {
  return value.replanAtSec === selected.replanAtSec && value.epochAt === selected.epochAt
    && value.horizonSec === selected.horizonSec && value.timezoneRegion === selected.timezoneRegion
}

function stop(value: unknown, horizon: number): value is DynamicStop {
  return record(value) && ['visitId', 'taskId', 'examDefId', 'offeringId', 'checkpointId', 'locationId'].every(field => string(value[field]))
    && natural(value.occurrenceNo) && natural(value.orderNo) && natural(value.startSec) && natural(value.endSec)
    && value.startSec < value.endSec && value.endSec <= horizon
    && ['NONE', 'ACTUAL', 'MANUAL'].includes(String(value.lockKind))
}

function next(value: unknown, selected: DynamicStep, source: DynamicNext['source'], standalone = false): value is DynamicNext {
  if (!record(value) || value.source !== source || value.publicationStatus !== 'NOT_PUBLISHED'
    || !string(value.status) || !string(value.visitId) || !string(value.reason)) return false
  if (standalone && value.versions === null) {
    return value.planKind === null && value.stop === null && value.earliestDepartureSec === null && value.plannedDepartureSec === null
      && !['GO_NOW', 'WAIT_TO_DEPART'].includes(value.status)
  }
  return versionsMatch(value.versions, selected)
    && (value.stop === null || (stop(value.stop, selected.horizonSec) && value.stop.visitId === value.visitId))
    && [value.earliestDepartureSec, value.plannedDepartureSec].every(time => time === null || natural(time))
    && (!['GO_NOW', 'WAIT_TO_DEPART'].includes(String(value.status))
      || (stop(value.stop, selected.horizonSec) && natural(value.earliestDepartureSec) && natural(value.plannedDepartureSec)
        && value.earliestDepartureSec <= value.plannedDepartureSec && value.plannedDepartureSec <= value.stop.startSec))
}

function metrics(value: unknown) {
  return record(value) && typeof value.averageWaitingSec === 'string' && /^\d+(?:\.\d+)?$/.test(value.averageWaitingSec)
    && ['visitCount', 'totalWaitingSec', 'maxWaitingSec', 'completionAtSec', 'makespanSec', 'objectiveScore'].every(field => natural(value[field]))
    && [value.totalTardinessSec, value.tardyVisits].every(field => field === null || natural(field))
}

function plan(value: unknown, horizon: number): value is DynamicPlan {
  return record(value) && string(value.runId) && string(value.revision) && typeof value.feasible === 'boolean'
    && Array.isArray(value.issues) && value.issues.every(issue => record(issue) && string(issue.code))
    && ['byVisit', 'byStation'].every(field => {
      const groups = value[field]
      return Array.isArray(groups) && groups.every(group => record(group) && string(group.id) && string(group.label)
        && Array.isArray(group.assignments) && group.assignments.every(item => stop(item, horizon)))
    })
    && (value.metrics === null || metrics(value.metrics))
}

function candidateReady(value: Record<string, unknown>, selected: DynamicStep, strategy: SchedulerStrategy) {
  const comparison = value.comparison
  if (value.javaValidation !== 'PASSED' || !['OPTIMAL', 'FEASIBLE'].includes(String(value.solverStatus)) || value.errorCode !== null
    || !record(comparison) || !versionsMatch(comparison.versions, selected) || !record(comparison.versions)
    || comparison.replanAtSec !== selected.replanAtSec || comparison.epochAt !== selected.epochAt || comparison.strategy !== strategy
    || !plan(comparison.baseline, selected.horizonSec) || !plan(comparison.candidate, selected.horizonSec)
    || comparison.baseline.runId !== selected.baselineRunId || comparison.baseline.revision !== selected.baselineRevision
    || !comparison.candidate.feasible || comparison.candidate.metrics === null
    || comparison.candidate.runId !== comparison.versions.candidateRunId || comparison.candidate.revision !== comparison.versions.candidateRevision
    || !natural(comparison.changedCount) || typeof comparison.metricsComparable !== 'boolean'
    || (comparison.metricsComparable && (!comparison.baseline.feasible || comparison.baseline.metrics === null))
    || !Array.isArray(comparison.changes) || !comparison.changes.every(change => record(change) && string(change.visitId)
      && string(change.taskId) && string(change.examDefId) && natural(change.occurrenceNo) && string(change.status)
      && string(change.reason) && Array.isArray(change.fields) && change.fields.every(string)
      && [change.before, change.after].every(item => item === null || stop(item, selected.horizonSec)))
    || !next(value.baselineNext, selected, 'BASELINE_PLAN') || !next(value.candidateNext, selected, 'REPLAN_CANDIDATE')
    || value.baselineNext.visitId !== value.candidateNext.visitId
    || value.candidateNext.versions?.candidateRunId !== comparison.candidate.runId
    || value.candidateNext.versions?.candidateRevision !== comparison.candidate.revision) return false
  const t11 = value.t11
  return t11 === null || (record(t11) && t11.publicationStatus === 'NOT_PUBLISHED'
    && versionsMatch(t11.versions, selected) && Array.isArray(t11.findings)
    && t11.findings.every(finding => record(finding) && string(finding.taskId) && natural(finding.occurrenceNo)
      && string(finding.applicability) && string(finding.evidence) && string(finding.dynamicScoring)))
}

export function createDynamicDemoApi(request: Request, submit: Request, pause: (signal: AbortSignal) => Promise<void>, invalid: () => Error) {
  function headers(selected: DynamicStep): Record<string, string> {
    return {
      'X-HC-Scheduler-Baseline-Run': selected.baselineRunId,
      'X-HC-Scheduler-Baseline-Revision': selected.baselineRevision,
      'X-HC-Scheduler-Snapshot': selected.snapshotHash,
    }
  }

  return {
    async catalog(signal: AbortSignal): Promise<DynamicScenario[]> {
      const value = await request('/dynamic/scenarios', signal)
      if (!Array.isArray(value) || !value.every(item => record(item) && id(item.id) && string(item.label)
        && Array.isArray(item.steps) && item.steps.every(step) && new Set(item.steps.map(entry => entry.id)).size === item.steps.length)
        || new Set(value.map(item => item.id)).size !== value.length) throw invalid()
      return value
    },
    async baseline(scenarioId: string, selected: DynamicStep, visitAlias: string, signal: AbortSignal): Promise<DynamicBaseline> {
      const path = `/scenarios/${encodeURIComponent(scenarioId)}/steps/${encodeURIComponent(selected.id)}/baseline-next/${encodeURIComponent(visitAlias)}`
      const value = await request(path, signal, headers(selected))
      if (!record(value) || value.scenarioId !== scenarioId || value.stepId !== selected.id || value.visitAlias !== visitAlias
        || !contextMatches(value, selected) || !next(value.next, selected, 'BASELINE_PLAN', true)) throw invalid()
      return value as unknown as DynamicBaseline
    },
    async run(scenarioId: string, selected: DynamicStep, visitAlias: string, strategy: SchedulerStrategy, signal: AbortSignal,
      onStatus?: (status: 'RUNNING' | 'COMPLETED') => void) {
      const path = `/scenarios/${encodeURIComponent(scenarioId)}/replans/${encodeURIComponent(selected.id)}/${encodeURIComponent(strategy)}`
      function readJob(value: unknown, expectedId?: string) {
        if (!record(value) || typeof value.id !== 'string' || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(value.id)
          || (expectedId !== undefined && value.id !== expectedId) || value.scenarioId !== scenarioId
          || value.stepId !== selected.id || value.visitAlias !== visitAlias || value.strategy !== strategy
          || (value.status !== 'RUNNING' && value.status !== 'COMPLETED') || value.publicationStatus !== 'NOT_PUBLISHED'
          || !versionsMatch(value.version, selected) || !contextMatches(value, selected)
          || value.observationRevision !== selected.observationRevision || value.policyRevision !== selected.policyRevision
          || value.evidenceValidUntilSec !== selected.evidenceValidUntilSec
          || ((expectedId === undefined || value.status === 'RUNNING') && value.result !== null)) throw invalid()
        return value as unknown as DynamicJob
      }
      function readResult(job: DynamicJob): DynamicResult {
        const value: unknown = job.result
        if (job.status !== 'COMPLETED' || !record(value) || !string(value.outcome) || value.publicationStatus !== 'NOT_PUBLISHED'
          || (value.outcome === 'CANDIDATE_READY' ? !candidateReady(value, selected, strategy)
            : value.candidateNext !== null || value.baselineNext !== null || value.comparison !== null || value.t11 !== null)) throw invalid()
        return value as unknown as DynamicResult
      }
      const accepted = readJob(await submit(path, signal, {...headers(selected), 'X-HC-Scheduler-Visit': visitAlias}))
      if (accepted.status === 'RUNNING') onStatus?.(accepted.status)
      const poll = async (signal: AbortSignal) => readJob(await request(`/dynamic/jobs/${accepted.id}`, signal), accepted.id)
      let current = await poll(signal)
      while (current.status === 'RUNNING') {
        await pause(signal)
        current = await poll(signal)
      }
      const result = readResult(current)
      onStatus?.(current.status)
      return {result, review: async (signal: AbortSignal) => readResult(await poll(signal))}
    },
  }
}
