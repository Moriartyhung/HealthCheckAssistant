/**
 * V2 Demo 虛構資料（DEMO ONLY）。
 * 所有識別碼以 DEMO- 開頭，姓名為明顯虛構；不是 Oracle 資料、不是老師 checkpoint 規則、也不是 V1 seed。
 * 「DEMO-OPEN」是模擬開場場次，只供展示流程，不代表 Oracle 中已有可營運場次。
 */
import type {Checkpoint, ExamDefinition, Execution, Offering, PatientOption, Task, V2Session, Visit} from '../../types/v2Visit'

export const DEMO_RULESET_ID = 'DEMO-RS1'

export const demoSessions: V2Session[] = [
  {
    sessionId: 'DEMO-S1', sessionCode: 'DEMO-DRAFT', rulesetId: DEMO_RULESET_ID, versionCode: 'DEMO-RULESET-DRAFT',
    mode: 'LIVE', status: 'DRAFT', startsAt: null, endsAt: null, timezoneRegion: 'Asia/Taipei', localDate: null,
    activeCalRev: null, stateRev: '0', rowVersion: '0',
    readiness: {
      sessionId: 'DEMO-S1', rulesetStatus: 'DRAFT', stateRev: '0', rowVersion: '0', activeCalRev: null,
      evaluatedAt: '2026-11-01T09:00:00+08:00', canSaveDraft: true, canRegisterVisit: false, canOpen: false,
      canExecute: false, schedulingReady: false, assessmentStatus: 'DEMO_SIMULATED',
      blockers: [
        {code: 'RULESET_NOT_APPROVED', feature: 'REGISTER_VISIT', field: 'rulesetStatus', severity: 'BLOCKER'},
        {code: 'SESSION_DATE_MISSING', feature: 'OPEN', field: 'startsAt', severity: 'BLOCKER'},
        {code: 'SESSION_END_MISSING', feature: 'OPEN', field: 'endsAt', severity: 'BLOCKER'},
        {code: 'CALENDAR_UNPUBLISHED', feature: 'EXECUTE', field: 'activeCalRev', severity: 'BLOCKER'},
        {code: 'SOLVER_NOT_IMPLEMENTED', feature: 'SCHEDULE', field: 'scheduling', severity: 'INFO'},
      ],
    },
  },
  {
    sessionId: 'DEMO-S2', sessionCode: 'DEMO-OPEN', rulesetId: DEMO_RULESET_ID, versionCode: 'DEMO-RULESET-SIMULATED',
    mode: 'LIVE', status: 'OPEN', startsAt: '2026-11-02T08:00:00+08:00', endsAt: '2026-11-02T12:00:00+08:00',
    timezoneRegion: 'Asia/Taipei', localDate: '2026-11-02', activeCalRev: '1', stateRev: '4', rowVersion: '1',
    readiness: {
      sessionId: 'DEMO-S2', rulesetStatus: 'APPROVED', stateRev: '4', rowVersion: '1', activeCalRev: '1',
      evaluatedAt: '2026-11-02T07:50:00+08:00', canSaveDraft: false, canRegisterVisit: true, canOpen: false,
      canExecute: true, schedulingReady: false, assessmentStatus: 'DEMO_SIMULATED',
      blockers: [{code: 'SOLVER_NOT_IMPLEMENTED', feature: 'SCHEDULE', field: 'scheduling', severity: 'INFO'}],
    },
  },
]

const def = (n: number, examName: string, kind: ExamDefinition['kind'], flowRole: ExamDefinition['flowRole'],
  fastingMode: ExamDefinition['fastingMode'] = 'NONE', minFastSec: number | null = null): ExamDefinition =>
  ({rulesetId: DEMO_RULESET_ID, examDefId: `DEMO-E${n}`, examCode: `DEMO-EX${String(n).padStart(2, '0')}`, examName, kind, flowRole, fastingMode, minFastSec})

export const demoExamDefinitions: ExamDefinition[] = [
  def(1, '報到服務（示範）', 'SERVICE', 'FIRST'),
  def(2, '身高體重（示範）', 'EXAM', 'NORMAL'),
  def(3, '抽血（示範）', 'EXAM', 'NORMAL', 'REQUIRED', 28800),
  def(4, '胸部X光（示範）', 'EXAM', 'NORMAL'),
  def(5, '超音波（示範）', 'EXAM', 'NORMAL', 'UNKNOWN'),
  def(6, '磁振造影（示範）', 'EXAM', 'NORMAL', 'UNKNOWN'),
  def(7, '離場服務（示範）', 'SERVICE', 'LAST'),
]

export const demoCheckpoints: Checkpoint[] = [
  {checkpointId: 'DEMO-C1', checkpointCode: 'DEMO-CP01', checkpointName: '報到櫃台（示範）', locationName: '示範大樓 1F'},
  {checkpointId: 'DEMO-C2', checkpointCode: 'DEMO-CP02', checkpointName: '量測站（示範）', locationName: '示範大樓 2F'},
  {checkpointId: 'DEMO-C3', checkpointCode: 'DEMO-CP03', checkpointName: '抽血站（示範）', locationName: '示範大樓 2F'},
  {checkpointId: 'DEMO-C4', checkpointCode: 'DEMO-CP04', checkpointName: '影像站（示範）', locationName: '示範大樓 3F'},
  {checkpointId: 'DEMO-C5', checkpointCode: 'DEMO-CP05', checkpointName: '離場櫃台（示範）', locationName: '示範大樓 1F'},
]

const offer = (n: number, exam: number, checkpoint: number): Offering => ({
  offeringId: `DEMO-O${n}`, examDefId: `DEMO-E${exam}`, checkpointId: `DEMO-C${checkpoint}`,
  examCode: `DEMO-EX${String(exam).padStart(2, '0')}`, checkpointCode: `DEMO-CP${String(checkpoint).padStart(2, '0')}`,
})
export const demoOfferings: Offering[] = [offer(1, 1, 1), offer(2, 2, 2), offer(3, 3, 3), offer(4, 4, 4), offer(5, 5, 4), offer(6, 6, 4), offer(7, 7, 5)]

export const demoPatients: PatientOption[] = [
  {patientId: 'DEMO-P01', patientName: '示範甲'},
  {patientId: 'DEMO-P02', patientName: '示範乙'},
  {patientId: 'DEMO-P03', patientName: '示範丙'},
]

/** 預先放一位已報到、做完兩項的示範受檢者，讓列表與站點頁一開始就有內容。 */
export const demoVisits: Visit[] = [{
  visitId: 'DEMO-V1', sessionId: 'DEMO-S2', rulesetId: DEMO_RULESET_ID, patientId: 'DEMO-P02', patientName: '示範乙',
  occurrenceNo: 1, flowMode: 'ADVANCED', status: 'CHECKED_IN', arrivalSeq: '1', checkedInAt: '2026-11-02T08:02:00+08:00',
  releaseAt: null, dueAt: null, mobilityProfile: null, rowVersion: '1',
}]

const task = (n: number, exam: number, status: Task['status'], completedAt: string | null): Task => {
  const definition = demoExamDefinitions[exam - 1]
  return {
    taskId: `DEMO-T${n}`, visitId: 'DEMO-V1', sessionId: 'DEMO-S2', rulesetId: DEMO_RULESET_ID, examDefId: definition.examDefId,
    examCode: definition.examCode, examName: definition.examName, occurrenceNo: 1, variantCode: 'UNKNOWN', required: true,
    status, earliestStartAt: null, latestEndAt: null, completedAt, sourceKind: 'LIVE', rowVersion: completedAt ? '2' : '0',
  }
}
export const demoTasks: Task[] = [
  task(1, 1, 'COMPLETED', '2026-11-02T08:04:00+08:00'),
  task(2, 2, 'COMPLETED', '2026-11-02T08:12:00+08:00'),
  task(3, 3, 'PENDING', null),
  task(4, 4, 'PENDING', null),
  task(5, 7, 'PENDING', null),
]

const done = (n: number, taskNo: number, exam: number, offering: number, startedAt: string, endedAt: string): Execution => ({
  executionId: `DEMO-X${n}`, taskId: `DEMO-T${taskNo}`, visitId: 'DEMO-V1', sessionId: 'DEMO-S2', rulesetId: DEMO_RULESET_ID,
  examDefId: `DEMO-E${exam}`, offeringId: `DEMO-O${offering}`, attemptNo: 1, status: 'COMPLETED',
  queuedAt: startedAt, startedAt, endedAt, sourceKind: 'LIVE', rowVersion: '2',
})
export const demoExecutions: Execution[] = [
  done(1, 1, 1, 1, '2026-11-02T08:02:00+08:00', '2026-11-02T08:04:00+08:00'),
  done(2, 2, 2, 2, '2026-11-02T08:08:00+08:00', '2026-11-02T08:12:00+08:00'),
]
