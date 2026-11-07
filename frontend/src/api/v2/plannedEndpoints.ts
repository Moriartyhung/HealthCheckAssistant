/**
 * V2 前端需要的後端端點清單與實作狀態（2026-10-23，main 8771afb）。
 * implemented=true 才可以呼叫；false 的端點只做前端表單與狀態，呼叫前就回 NOT_AVAILABLE。
 * 來源：docs/v2/phase-02d/02_api_design.md、docs/v2/phase-02e/04_session_visit_api_plan.md、docs/v2/phase-02f/03_frontend_shared_api_contract.md。
 */
export interface PlannedEndpoint { id: string; method: 'GET' | 'POST'; path: string; implemented: boolean; note: string }

export const V2_ENDPOINTS = {
  rulesets: {id: 'A01–A08', method: 'GET', path: '/api/v2/rulesets/**', implemented: true, note: '規則與定義查詢'},
  sessions: {id: 'S01', method: 'GET', path: '/api/v2/sessions', implemented: true, note: '場次列表'},
  sessionDetail: {id: 'S02', method: 'GET', path: '/api/v2/sessions/{sessionId}', implemented: true, note: '場次詳情'},
  readiness: {id: 'S03', method: 'GET', path: '/api/v2/sessions/{sessionId}/readiness', implemented: true, note: '開場條件'},
  preparationReport: {id: '02F-1', method: 'GET', path: '/api/v2/sessions/{sessionId}/preparation-report', implemented: true, note: '準備缺件診斷'},
  patients: {id: '#11', method: 'GET', path: '（未規劃）', implemented: false, note: '受檢者名冊來源'},
  listVisits: {id: 'C02／V01', method: 'GET', path: '/api/v2/sessions/{sessionId}/visits', implemented: false, note: '受檢者列表'},
  getVisit: {id: 'C03／V02', method: 'GET', path: '/api/v2/visits/{visitId}', implemented: false, note: '受檢者詳情'},
  listTasks: {id: 'C04／V03', method: 'GET', path: '/api/v2/visits/{visitId}/tasks', implemented: false, note: '檢查項目'},
  listExecutions: {id: 'D01', method: 'GET', path: '/api/v2/tasks/{taskId}/executions', implemented: false, note: '執行紀錄'},
  createVisit: {id: 'C01／W03', method: 'POST', path: '/api/v2/sessions/{sessionId}/visits', implemented: false, note: '登記受檢者與檢查需求'},
  checkIn: {id: 'M4', method: 'POST', path: '/api/v2/visits/{visitId}/check-in', implemented: false, note: '報到'},
  queueTask: {id: 'D04', method: 'POST', path: '/api/v2/tasks/{taskId}/executions', implemented: false, note: '排入站點'},
  startExecution: {id: 'D05', method: 'POST', path: '/api/v2/executions/{executionId}/start', implemented: false, note: '開始檢查'},
  completeExecution: {id: 'D07', method: 'POST', path: '/api/v2/executions/{executionId}/complete', implemented: false, note: '完成檢查（正式需 token）'},
  abortExecution: {id: 'D08', method: 'POST', path: '/api/v2/executions/{executionId}/abort', implemented: false, note: '中止檢查'},
  finishVisit: {id: '#8', method: 'POST', path: '（未規劃）', implemented: false, note: '結束受檢'},
} as const satisfies Record<string, PlannedEndpoint>
