/**
 * V2 端點登錄表：後端實作狀態與 Web 開放狀態分開記錄；後端存在不代表 Web 已獲准呼叫。
 * 狀態分三種（見 endpointStatus）：已開放、後端已實作但尚未啟用、尚未實作。
 * 尚未實作的項目屬 V2.1 待完成功能（2026-12-01 決定），可依展示時程延後，但沒有取消。
 */
export interface PlannedEndpoint {
  id: string; method: 'GET' | 'POST'; path: string; backendImplemented: boolean; frontendAvailable: boolean; note: string
  /** 後端端點存在的前提（例如只在特定 profile 提供）；沒有前提時省略。 */
  requires?: string
}

/** V2.1 待完成、尚未實作的功能；不得標示為取消。 */
export const PENDING_V21 = 'V2.1 待完成（未取消）'
/** P1–P4 只在 Plan-Store 模式提供：Oracle 測試模式，或 A2 起的本機展示模式。 */
export const PLAN_STORE_PROFILE = 'Plan-Store 模式（scheduler-oracle-test 且 HC_PLANSTORE_ORACLE_ENABLED=true；或 A2 起 v2-local-dev 整合展示加上 V2_DEMO_PLANSTORE_ENABLED=true）'
/** P5／P6 只在本機展示模式提供（A3）；Oracle 環境的 P5／P6 仍凍結。 */
/** C02／C04 讀取 Oracle 中的 V2 Visit／Task，需要可信 scope（本機合成授權檔）；整合展示（無資料庫）沒有這兩項資料。 */
export const VISIT_SCOPE = 'v2-local-dev 讀取 Oracle 測試資料，並設定本機可信 scope；整合展示環境沒有資料庫，不提供'
export const DEMO_REPLAN_ONLY = '只在本機展示模式（v2-local-dev 整合展示加上 V2_DEMO_PLANSTORE_ENABLED=true）；Oracle 環境的 P5／P6 仍凍結'

export const V2_ENDPOINTS = {
  rulesets: {id: 'A01–A08', method: 'GET', path: '/api/v2/rulesets/**', backendImplemented: true, frontendAvailable: true, note: '規則與定義查詢'},
  sessions: {id: 'S01', method: 'GET', path: '/api/v2/sessions', backendImplemented: true, frontendAvailable: true, note: '場次列表'},
  sessionDetail: {id: 'S02', method: 'GET', path: '/api/v2/sessions/{sessionId}', backendImplemented: true, frontendAvailable: true, note: '場次詳情'},
  readiness: {id: 'S03', method: 'GET', path: '/api/v2/sessions/{sessionId}/readiness', backendImplemented: true, frontendAvailable: true, note: '開場條件'},
  preparationReport: {id: '02F-1', method: 'GET', path: '/api/v2/sessions/{sessionId}/preparation-report', backendImplemented: true, frontendAvailable: true, note: '準備缺件診斷'},
  patients: {id: '#11', method: 'GET', path: '（未規劃）', backendImplemented: false, frontendAvailable: false, note: `受檢者名冊來源；${PENDING_V21}`},
  listVisits: {id: 'C02／V01', method: 'GET', path: '/api/v2/sessions/{sessionId}/visits', backendImplemented: true, frontendAvailable: true, note: '受檢者列表（需要可信 scope）', requires: VISIT_SCOPE},
  getVisit: {id: 'C03／V02', method: 'GET', path: '/api/v2/visits/{visitId}', backendImplemented: false, frontendAvailable: false, note: `受檢者詳情；${PENDING_V21}`},
  listTasks: {id: 'C04／V03', method: 'GET', path: '/api/v2/visits/{visitId}/tasks', backendImplemented: true, frontendAvailable: true, note: '檢查項目（需要可信 scope）', requires: VISIT_SCOPE},
  planState: {id: 'P1', method: 'GET', path: '/api/v2/sessions/{sessionId}/plan-state', backendImplemented: true, frontendAvailable: true, note: '目前計畫、已完成與進行中的檢查', requires: PLAN_STORE_PROFILE},
  listExecutions: {id: 'P4／D01', method: 'GET', path: '/api/v2/tasks/{taskId}/executions', backendImplemented: true, frontendAvailable: true, note: '執行紀錄（TaskExecutionsResponse）', requires: PLAN_STORE_PROFILE},
  planStoreCsrf: {id: 'P2／P3 CSRF', method: 'GET', path: '/api/v2/plan-store/csrf', backendImplemented: true, frontendAvailable: true, note: '開始／完成與 P5／P6 命令的 CSRF token（寫入帳號）', requires: PLAN_STORE_PROFILE},
  startTask: {id: 'P2／D05', method: 'POST', path: '/api/v2/sessions/{sessionId}/tasks/{taskId}/start', backendImplemented: true, frontendAvailable: true, note: '開始檢查（無本文；Idempotency-Key、X-HC-State-Rev、X-HC-Plan-Version、CSRF）', requires: PLAN_STORE_PROFILE},
  completeTask: {id: 'P3／D07', method: 'POST', path: '/api/v2/sessions/{sessionId}/tasks/{taskId}/complete', backendImplemented: true, frontendAvailable: true, note: '完成檢查（無本文；標頭同 P2）', requires: PLAN_STORE_PROFILE},
  replan: {id: 'P5', method: 'POST', path: '/api/v2/sessions/{sessionId}/replans', backendImplemented: true, frontendAvailable: true, note: '產生重排候選（伺服器求解與 Java 驗算，不套用；無本文；X-HC-State-Rev、CSRF）', requires: DEMO_REPLAN_ONLY},
  activatePlan: {id: 'P6', method: 'POST', path: '/api/v2/sessions/{sessionId}/plans/{version}/activate', backendImplemented: true, frontendAvailable: true, note: '套用伺服器產生的重排候選（無本文；X-HC-State-Rev、CSRF）', requires: DEMO_REPLAN_ONLY},
  createVisit: {id: 'C01／W03', method: 'POST', path: '/api/v2/sessions/{sessionId}/visits', backendImplemented: false, frontendAvailable: false, note: `登記受檢者與檢查需求；${PENDING_V21}`},
  checkIn: {id: 'M4', method: 'POST', path: '/api/v2/visits/{visitId}/check-in', backendImplemented: false, frontendAvailable: false, note: `報到；${PENDING_V21}`},
  queueTask: {id: 'D04', method: 'POST', path: '/api/v2/tasks/{taskId}/executions', backendImplemented: false, frontendAvailable: false, note: `排入站點；${PENDING_V21}`},
  abortExecution: {id: 'D08', method: 'POST', path: '/api/v2/executions/{executionId}/abort', backendImplemented: false, frontendAvailable: false, note: `中止檢查；${PENDING_V21}`},
  finishVisit: {id: '#8', method: 'POST', path: '（未規劃）', backendImplemented: false, frontendAvailable: false, note: `結束受檢；${PENDING_V21}`},
} as const satisfies Record<string, PlannedEndpoint>

export type V2EndpointKey = keyof typeof V2_ENDPOINTS
export type EndpointStatus = 'AVAILABLE' | 'NOT_ENABLED' | 'NOT_IMPLEMENTED'
export const ENDPOINT_STATUS_TEXT: Record<EndpointStatus, string> = {
  AVAILABLE: '已開放',
  NOT_ENABLED: '後端已實作，尚未啟用',
  NOT_IMPLEMENTED: `尚未實作（${PENDING_V21}）`,
}

export function endpointStatus(endpoint: PlannedEndpoint): EndpointStatus {
  if (!endpoint.backendImplemented) return 'NOT_IMPLEMENTED'
  return endpoint.frontendAvailable ? 'AVAILABLE' : 'NOT_ENABLED'
}

/** Demo 模式一律可操作（記憶體資料）；正式模式只在端點已開放時可操作。 */
export function operable(mode: 'demo' | 'official', key: V2EndpointKey): boolean {
  return mode === 'demo' || V2_ENDPOINTS[key].frontendAvailable
}
