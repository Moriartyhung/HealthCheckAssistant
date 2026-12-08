/**
 * VisitRepository 的 Demo 實作：資料只存在這個物件（瀏覽器記憶體）裡，重新整理即重設。
 * 不發出任何網路請求、不經過模擬伺服器、不寫入瀏覽器儲存，也不會呼叫任何正式 V2 API。
 *
 * 本檔的流程規則多數是【Demo 暫定】，尚未獲後端核定（見 PROVISIONAL 註記與 DTO 清單 #5、#8）。
 */
import {validateVisitPaging} from '../../api/v2/visitReadAdapter'
import {fromHttpStatus} from '../../api/v2/v2Errors'
import {VisitRuleError} from '../../api/v2/visitRepository'
import type {VisitRepository} from '../../api/v2/visitRepository'
import type {TaskCommand, TaskCommandResult} from '../../api/v2/planStoreContract'
import {canExecute, canRegisterVisit} from '../../api/v2/sessionGates'
import {pendingRequiredTasks} from '../../api/v2/visitProgress'
import type {CreateVisitInput, Execution, Task, V2Session, Visit, VisitDetail} from '../../types/v2Visit'
import {
  demoCheckpoints, demoExamDefinitions, demoExecutions, demoOfferings, demoPatients, demoSessions, demoTasks, demoVisits,
} from './demoData'

const copy = <T,>(value: T): T => JSON.parse(JSON.stringify(value)) as T
const bump = (revision: string) => String(BigInt(revision) + 1n)
/** 以 Asia/Taipei（+08:00）輸出 ISO-offset 字串。 */
export function toTaipeiIso(date: Date): string {
  return new Date(date.getTime() + 8 * 3600_000).toISOString().slice(0, 19) + '+08:00'
}

export interface DemoRepositoryOptions { now?: () => Date }

/**
 * Demo 另外保留以 executionId 操作的站點流程（排入 → 開始 → 完成），只供 Demo 與其測試使用；
 * 共用介面的開始／完成一律以 taskId 為鍵（對齊 P2／P3），由下面的 startTask／completeTask 轉接。
 */
export interface DemoVisitRepository extends VisitRepository {
  startExecution(executionId: string): Promise<Execution>
  completeExecution(executionId: string): Promise<Execution>
}

export function createDemoVisitRepository(options: DemoRepositoryOptions = {}): DemoVisitRepository {
  const now = () => toTaipeiIso((options.now ?? (() => new Date()))())
  const db = {
    sessions: copy(demoSessions), visits: copy(demoVisits), tasks: copy(demoTasks), executions: copy(demoExecutions),
  }
  let seq = 100
  const nextId = (prefix: string) => `${prefix}${++seq}`

  function session(sessionId: string): V2Session {
    const found = db.sessions.find(item => item.sessionId === sessionId)
    if (!found) throw new VisitRuleError('SESSION_NOT_FOUND', '找不到此 Demo 場次。')
    return found
  }
  function visit(visitId: string): Visit {
    const found = db.visits.find(item => item.visitId === visitId)
    if (!found) throw new VisitRuleError('VISIT_NOT_FOUND', '找不到此受檢者登記。')
    return found
  }
  function execution(executionId: string): Execution {
    const found = db.executions.find(item => item.executionId === executionId)
    if (!found) throw new VisitRuleError('EXECUTION_NOT_FOUND', '找不到此執行紀錄。')
    return found
  }
  const tasksOf = (visitId: string) => db.tasks.filter(item => item.visitId === visitId)
  const taskOf = (taskId: string) => {
    const found = db.tasks.find(item => item.taskId === taskId)
    if (!found) throw new VisitRuleError('TASK_NOT_FOUND', '找不到此檢查項目。')
    return found
  }
  const flowRoleOf = (task: Task) => demoExamDefinitions.find(item => item.examDefId === task.examDefId)?.flowRole ?? 'NORMAL'
  const detail = (item: Visit): VisitDetail => copy({...item, tasks: tasksOf(item.visitId)})
  function touchSession(sessionId: string) {
    const target = session(sessionId)
    target.stateRev = bump(target.stateRev)
    target.readiness.stateRev = target.stateRev
  }
  function requireExecutable(sessionId: string) {
    if (!canExecute(session(sessionId))) throw new VisitRuleError('SESSION_NOT_EXECUTABLE', '此場次不可執行檢查（DRAFT、未核可或未開場）。')
  }
  function setTask(task: Task, status: Task['status'], completedAt: string | null = task.completedAt) {
    task.status = status
    task.completedAt = completedAt
    task.rowVersion = bump(task.rowVersion)
  }
  function setExecution(item: Execution, status: Execution['status'], field?: 'startedAt' | 'endedAt') {
    item.status = status
    if (field) item[field] = now()
    item.rowVersion = bump(item.rowVersion)
  }

  /** 對齊 P2／P3：找出此 task 目前的執行；Demo 沒有 Plan-Store，不檢查 guard，只回報 Demo 自己的 stateRev。 */
  function activeOf(command: TaskCommand, status: Execution['status'], code: string, message: string): Execution {
    const task = taskOf(command.taskId)
    if (task.sessionId !== command.sessionId) throw new VisitRuleError('TASK_NOT_IN_SESSION', '此檢查項目不屬於指定的場次。')
    const found = db.executions.find(item => item.taskId === command.taskId && item.status === status)
    if (!found) throw new VisitRuleError(code, message)
    return found
  }
  const result = (command: TaskCommand): TaskCommandResult =>
    ({sessionId: command.sessionId, taskId: command.taskId, outcome: 'APPLIED', revision: Number(session(command.sessionId).stateRev), actualSec: 0})

  const repository: DemoVisitRepository = {
    async listSessions(page) {
      const size = 20
      return {items: copy(db.sessions.slice(page * size, page * size + size)), total: db.sessions.length, page, size}
    },
    async getSession(sessionId) {
      const found = db.sessions.find(item => item.sessionId === sessionId)
      if (!found) throw fromHttpStatus(404)
      return copy(found)
    },
    async listExamDefinitions(sessionId) { session(sessionId); return copy(demoExamDefinitions) },
    async listCheckpoints(sessionId) { session(sessionId); return copy(demoCheckpoints) },
    async listOfferings(sessionId) { session(sessionId); return copy(demoOfferings) },
    async listPatients() { return copy(demoPatients) },
    async listVisits(sessionId, page = 0, size = 20) {
      validateVisitPaging(page, size)
      const parent = session(sessionId)
      const items = db.visits.filter(item => item.sessionId === sessionId)
      return {sessionId, rulesetId: parent.rulesetId, versionCode: parent.versionCode,
        items: copy(items.slice(page * size, (page + 1) * size)), total: items.length, page, size}
    },
    async getVisit(visitId) { return copy(visit(visitId)) },
    async listTasks(visitId, page = 0, size = 20) {
      validateVisitPaging(page, size)
      const owner = visit(visitId), parent = session(owner.sessionId), items = tasksOf(visitId)
      return {visitId, sessionId: owner.sessionId, rulesetId: owner.rulesetId, versionCode: parent.versionCode,
        items: copy(items.slice(page * size, (page + 1) * size)), total: items.length, page, size}
    },
    async listExecutions(taskId) {
      taskOf(taskId)
      return copy(db.executions.filter(item => item.taskId === taskId).sort((a, b) => Number(BigInt(a.attemptNo) - BigInt(b.attemptNo))))
    },

    async createVisit(sessionId, input: CreateVisitInput) {
      const target = session(sessionId)
      if (!canRegisterVisit(target)) throw new VisitRuleError('SESSION_NOT_REGISTRABLE', 'DRAFT 或未就緒的場次不可登記受檢者。')
      const patient = demoPatients.find(item => item.patientId === input.patientId)
      if (!patient) throw new VisitRuleError('PATIENT_NOT_FOUND', '找不到此受檢者。')
      if (!/^[1-9][0-9]{0,9}$/.test(input.occurrenceNo)) throw new VisitRuleError('INVALID_OCCURRENCE', '登記次序必須是正整數。')
      if (db.visits.some(item => item.sessionId === sessionId && item.patientId === input.patientId && item.occurrenceNo === input.occurrenceNo))
        throw new VisitRuleError('DUPLICATE_VISIT', '此受檢者在本場次已有相同次序的登記。')
      const keys = new Set<string>()
      const normal = input.examRequirements.map(requirement => {
        const definition = demoExamDefinitions.find(item => item.examCode === requirement.examCode)
        if (!definition) throw new VisitRuleError('UNKNOWN_EXAM', `找不到檢查項目 ${requirement.examCode}。`)
        const key = `${requirement.examCode}#${requirement.occurrenceNo}`
        if (keys.has(key)) throw new VisitRuleError('DUPLICATE_REQUIREMENT', '同一檢查項目與次序重複。')
        keys.add(key)
        return {requirement, definition}
      }).filter(item => item.definition.flowRole === 'NORMAL')
      if (!normal.length) throw new VisitRuleError('NO_EXAM_SELECTED', '請至少選擇一項檢查。')
      // PROVISIONAL：FIRST／LAST 服務由系統各補一個 required 項目（02D 設計提案，尚未核定）。
      const first = demoExamDefinitions.filter(item => item.flowRole === 'FIRST')
      const last = demoExamDefinitions.filter(item => item.flowRole === 'LAST')
      const visitId = nextId('DEMO-V')
      const created: Visit = {
        visitId, sessionId, rulesetId: target.rulesetId, patientId: patient.patientId,
        occurrenceNo: input.occurrenceNo, flowMode: 'ADVANCED', status: 'PLANNED', arrivalSeq: null, checkedInAt: null,
        releaseAt: input.releaseAt, dueAt: input.dueAt, mobilityProfile: input.mobilityProfile?.trim() || null, rowVersion: '0',
      }
      const toTask = (definition: (typeof demoExamDefinitions)[number], variantCode: Task['variantCode'], required: boolean): Task => ({
        taskId: nextId('DEMO-T'), visitId, sessionId, rulesetId: target.rulesetId, examDefId: definition.examDefId,
        examCode: definition.examCode, examName: definition.examName, occurrenceNo: '1', variantCode, required, status: 'PENDING',
        earliestStartAt: null, latestEndAt: null, completedAt: null, sourceKind: 'LIVE', rowVersion: '0',
      })
      db.visits.push(created)
      db.tasks.push(
        ...first.map(item => toTask(item, 'UNKNOWN', true)),
        ...normal.map(({requirement, definition}) => ({...toTask(definition, requirement.variantCode, requirement.required), occurrenceNo: requirement.occurrenceNo})),
        ...last.map(item => toTask(item, 'UNKNOWN', true)),
      )
      touchSession(sessionId)
      return detail(created)
    },

    async checkIn(visitId) {
      const target = visit(visitId)
      requireExecutable(target.sessionId)
      if (target.status !== 'PLANNED') throw new VisitRuleError('VISIT_NOT_PLANNED', '只有「已登記」的受檢者可以報到。')
      const arrived = db.visits.filter(item => item.sessionId === target.sessionId && item.arrivalSeq !== null).length
      target.status = 'CHECKED_IN'
      target.arrivalSeq = String(arrived + 1)
      target.checkedInAt = now()
      target.rowVersion = bump(target.rowVersion)
      touchSession(target.sessionId)
      return copy(target)
    },

    async queueTask(taskId, offeringId) {
      const task = taskOf(taskId)
      const owner = visit(task.visitId)
      requireExecutable(owner.sessionId)
      if (owner.status !== 'CHECKED_IN') throw new VisitRuleError('VISIT_NOT_CHECKED_IN', '受檢者尚未報到，不能排入站點。')
      if (task.status !== 'PENDING') throw new VisitRuleError('TASK_NOT_PENDING', '此項目目前不是「待檢查」。')
      const offering = demoOfferings.find(item => item.offeringId === offeringId)
      if (!offering || offering.examDefId !== task.examDefId) throw new VisitRuleError('OFFERING_MISMATCH', '此站點不提供這個檢查項目。')
      const siblings = tasksOf(owner.visitId)
      // PROVISIONAL：同一受檢者同時只能在一個站點排隊或檢查。
      if (siblings.some(item => item.status === 'QUEUED' || item.status === 'IN_PROGRESS'))
        throw new VisitRuleError('VISIT_BUSY', '此受檢者已在其他站點排隊或檢查中。')
      // PROVISIONAL：FIRST 服務完成前不可做其他項目；LAST 服務要等其他必做項目都完成。
      const role = flowRoleOf(task)
      const firstPending = siblings.some(item => flowRoleOf(item) === 'FIRST' && item.status !== 'COMPLETED')
      if (role !== 'FIRST' && firstPending) throw new VisitRuleError('FLOW_ORDER', '請先完成首站服務（暫定規則）。')
      if (role === 'LAST' && pendingRequiredTasks(siblings).some(item => item.taskId !== task.taskId))
        throw new VisitRuleError('FLOW_ORDER', '其他必做項目完成後才能進行末站服務（暫定規則）。')
      const attemptNo = String(db.executions.filter(item => item.taskId === taskId).length + 1)
      const created: Execution = {
        executionId: nextId('DEMO-X'), taskId, visitId: owner.visitId, sessionId: owner.sessionId, rulesetId: owner.rulesetId,
        examDefId: task.examDefId, offeringId, attemptNo, status: 'QUEUED', queuedAt: now(), startedAt: null, endedAt: null,
        sourceKind: 'LIVE', rowVersion: '0',
      }
      db.executions.push(created)
      setTask(task, 'QUEUED') // PROVISIONAL：Task 狀態與 Execution 同步（DTO 清單 #5）。
      touchSession(owner.sessionId)
      return copy(created)
    },

    async startExecution(executionId) {
      const item = execution(executionId)
      requireExecutable(item.sessionId)
      if (item.status !== 'QUEUED') throw new VisitRuleError('EXECUTION_NOT_QUEUED', '只有「排隊中」可以開始。')
      setExecution(item, 'IN_PROGRESS', 'startedAt')
      setTask(taskOf(item.taskId), 'IN_PROGRESS')
      touchSession(item.sessionId)
      return copy(item)
    },

    async completeExecution(executionId) {
      const item = execution(executionId)
      requireExecutable(item.sessionId)
      if (item.status !== 'IN_PROGRESS') throw new VisitRuleError('EXECUTION_NOT_IN_PROGRESS', '只有「進行中」可以完成。')
      setExecution(item, 'COMPLETED', 'endedAt')
      setTask(taskOf(item.taskId), 'COMPLETED', item.endedAt)
      touchSession(item.sessionId)
      return copy(item)
    },

    async startTask(command) {
      await repository.startExecution(activeOf(command, 'QUEUED', 'EXECUTION_NOT_QUEUED', '此項目沒有「排隊中」的執行，請先排入站點。').executionId)
      return result(command)
    },

    async completeTask(command) {
      await repository.completeExecution(activeOf(command, 'IN_PROGRESS', 'EXECUTION_NOT_IN_PROGRESS', '只有「進行中」可以完成。').executionId)
      return result(command)
    },

    async abortExecution(executionId, reason) {
      const item = execution(executionId)
      requireExecutable(item.sessionId)
      if (item.status !== 'QUEUED' && item.status !== 'IN_PROGRESS') throw new VisitRuleError('EXECUTION_NOT_ACTIVE', '只有排隊中或進行中可以中止。')
      if (!reason.trim()) throw new VisitRuleError('ABORT_REASON_REQUIRED', '請提供中止原因。')
      setExecution(item, 'ABORTED', 'endedAt')
      setTask(taskOf(item.taskId), 'PENDING') // PROVISIONAL：中止後項目回到待檢查，可重新排入（DTO 清單 #5）。
      touchSession(item.sessionId)
      return copy(item)
    },

    async finishVisit(visitId) {
      const target = visit(visitId)
      requireExecutable(target.sessionId)
      if (target.status !== 'CHECKED_IN') throw new VisitRuleError('VISIT_NOT_CHECKED_IN', '只有「已報到」的受檢者可以結束受檢。')
      // PROVISIONAL：所有必做項目完成才可結束；正式條件與 API 待確認（DTO 清單 #8）。不會自動結束。
      if (pendingRequiredTasks(tasksOf(visitId)).length) throw new VisitRuleError('REQUIRED_TASKS_PENDING', '仍有必做項目未完成，不能結束受檢。')
      target.status = 'FINISHED'
      target.rowVersion = bump(target.rowVersion)
      touchSession(target.sessionId)
      return copy(target)
    },
  }
  return repository
}
