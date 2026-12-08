// @vitest-environment jsdom
/**
 * Web／Android DTO 一致性測試：比對 docs/v2/contracts/v2-enums.json（兩端共用）與
 * docs/v2/phase-02f/examples/*.json（後端組員提供的合成範例）。Android 兩個 App 的單元測試比對同一份檔案。
 */
import {afterEach, expect, it, vi} from 'vitest'
import contract from '../../../../docs/v2/contracts/v2-enums.json'
import visitDraft from '../../../../docs/v2/phase-02f/examples/visit-draft.json'
import taskDraft from '../../../../docs/v2/phase-02f/examples/task-draft.json'
import executionDraft from '../../../../docs/v2/phase-02f/examples/execution-draft.json'
import preparationExample from '../../../../docs/v2/phase-02f/examples/preparation-report.json'
import openapi from '../../../../mobile-app/openapi.json'
import {V2_ENDPOINTS} from './plannedEndpoints'
import {PLAN_STORE_FIELDS} from './planStoreApi'
import {createV2SessionReader} from '../v2SessionApi'
import {
  EXAM_KINDS, EXECUTION_FIELDS, EXECUTION_STATUSES, FASTING_MODES, FLOW_MODES, FLOW_ROLES, RULESET_STATUSES, SESSION_STATUSES,
  SOURCE_KINDS, TASK_FIELDS, TASK_STATUSES, VARIANT_CODES, VISIT_FIELDS, VISIT_STATUSES,
} from '../../types/v2Visit'
import type {Execution, Task, Visit} from '../../types/v2Visit'

afterEach(() => {vi.unstubAllGlobals(); vi.unstubAllEnvs()})

it('uses exactly the shared enum values', () => {
  expect({
    sessionStatus: SESSION_STATUSES, rulesetStatus: RULESET_STATUSES, visitStatus: VISIT_STATUSES, flowMode: FLOW_MODES,
    taskStatus: TASK_STATUSES, variantCode: VARIANT_CODES, sourceKind: SOURCE_KINDS, executionStatus: EXECUTION_STATUSES,
    flowRole: FLOW_ROLES, examKind: EXAM_KINDS, fastingMode: FASTING_MODES,
  }).toEqual(Object.fromEntries(Object.entries(contract.enums).filter(([key]) => key !== 'preparationCheckStatus')))
})

it('uses exactly the shared draft field names for Visit／Task／Execution', () => {
  expect([...VISIT_FIELDS]).toEqual(contract.fields.visit)
  expect([...TASK_FIELDS]).toEqual(contract.fields.task)
  expect([...EXECUTION_FIELDS]).toEqual(contract.fields.execution)
})

it('accepts the backend synthetic examples with string IDs, string occurrence／attempt numbers and no patient name', () => {
  const visit: Visit = visitDraft as Visit
  const task: Task = taskDraft as Task
  const execution: Execution = executionDraft as Execution
  expect(Object.keys(visit).sort()).toEqual([...VISIT_FIELDS].sort())
  expect(Object.keys(task).sort()).toEqual([...TASK_FIELDS].sort())
  expect(Object.keys(execution).sort()).toEqual([...EXECUTION_FIELDS].sort())
  for (const value of [visit.visitId, visit.sessionId, visit.rowVersion, visit.occurrenceNo, task.taskId, task.occurrenceNo, execution.executionId, execution.attemptNo])
    expect(value).toMatch(/^(0|[1-9][0-9]{0,18})$/)
  expect(visit).not.toHaveProperty('patientName')
  expect(typeof task.required).toBe('boolean')
  expect(VISIT_STATUSES).toContain(visit.status)
  expect(TASK_STATUSES).toContain(task.status)
  expect(EXECUTION_STATUSES).toContain(execution.status)
})

it('validates the real preparation-report example with the production reader', async () => {
  vi.stubEnv('DEV', true)
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(preparationExample), {headers: {'Content-Type': 'application/json'}})))
  const reader = createV2SessionReader('fixture-reader', 'fixture-only-password')
  const report = await reader.preparationReport(preparationExample.sessionId, new AbortController().signal)
  expect(Object.keys(report).sort()).toEqual([...contract.fields.preparationReport].sort())
  for (const check of report.checks) expect(Object.keys(check).sort()).toEqual([...contract.fields.preparationCheck].sort())
  expect(report.checks.every(check => contract.enums.preparationCheckStatus.includes(check.status))).toBe(true)
  expect(vi.mocked(fetch).mock.calls[0][0]).toBe(`/api/v2/sessions/${preparationExample.sessionId}/preparation-report`)
})

it('keeps mobile-app/openapi.json aligned with the P1–P4 registry and lists no unimplemented V2 path', () => {
  const paths = openapi.paths as unknown as Record<string, Record<string, unknown>>
  const v2 = Object.keys(paths).filter(path => path.startsWith('/api/v2/')).sort()
  const planStore = [V2_ENDPOINTS.planState, V2_ENDPOINTS.listExecutions, V2_ENDPOINTS.planStoreCsrf, V2_ENDPOINTS.startTask,
    V2_ENDPOINTS.completeTask, V2_ENDPOINTS.replan, V2_ENDPOINTS.activatePlan]
  expect(v2).toEqual(planStore.map(item => item.path).sort())
  for (const item of planStore) expect(Object.keys(paths[item.path])).toEqual([item.method.toLowerCase()])
  // 未實作的端點可能和已實作的端點共用路徑（D04 POST 與 P4 GET 都是 /api/v2/tasks/{taskId}/executions），所以以「方法＋路徑」比對。
  const operations = v2.flatMap(path => Object.keys(paths[path]).map(method => `${method.toUpperCase()} ${path}`))
  const unimplemented = Object.values(V2_ENDPOINTS).filter(item => !item.backendImplemented).map(item => `${item.method} ${item.path}`)
  expect(operations.filter(operation => unimplemented.includes(operation))).toEqual([])
  const schemas = openapi.components.schemas as unknown as Record<string, {properties: Record<string, unknown>}>
  expect(Object.keys(schemas.V2PlanStateResponse.properties)).toEqual([...PLAN_STORE_FIELDS.planState])
  expect(Object.keys(schemas.V2PlanView.properties)).toEqual([...PLAN_STORE_FIELDS.plan])
  expect(Object.keys(schemas.V2PlanSlot.properties)).toEqual([...PLAN_STORE_FIELDS.slot])
  expect(Object.keys(schemas.V2ExecutionView.properties)).toEqual([...PLAN_STORE_FIELDS.execution])
  expect(Object.keys(schemas.V2TaskExecutionsResponse.properties)).toEqual([...PLAN_STORE_FIELDS.taskExecutions])
  expect(Object.keys(schemas.V2PlanStoreCommandResponse.properties)).toEqual([...PLAN_STORE_FIELDS.command])
  for (const path of ['/api/v2/sessions/{sessionId}/replans', '/api/v2/sessions/{sessionId}/plans/{version}/activate']) {
    const post = paths[path].post as {requestBody?: unknown; parameters: {name: string; required: boolean}[]}
    expect(post.requestBody).toBeUndefined()
    expect(post.parameters.filter(item => item.name.startsWith('X-HC-')).map(item => [item.name, item.required]))
      .toEqual([['X-HC-State-Rev', true], ['X-HC-V2-CSRF', true]])
  }
  for (const action of ['start', 'complete']) {
    const post = paths[`/api/v2/sessions/{sessionId}/tasks/{taskId}/${action}`].post as {requestBody?: unknown; parameters: {name: string; required: boolean}[]}
    expect(post.requestBody).toBeUndefined()
    expect(post.parameters.map(item => [item.name, item.required])).toEqual([
      ['sessionId', true], ['taskId', true], ['Idempotency-Key', true], ['X-HC-State-Rev', true], ['X-HC-Plan-Version', false], ['X-HC-V2-CSRF', true]])
  }
})
