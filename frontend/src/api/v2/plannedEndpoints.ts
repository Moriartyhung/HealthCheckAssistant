/** 後端實作狀態與正式 Web 開放狀態分開；後端存在不代表 Web 已獲准呼叫。 */
export interface PlannedEndpoint { id: string; method: 'GET' | 'POST'; path: string; backendImplemented: boolean; frontendAvailable: boolean; note: string }

export const V2_ENDPOINTS = {
  rulesets: {id: 'A01–A08', method: 'GET', path: '/api/v2/rulesets/**', backendImplemented: true, frontendAvailable: true, note: '規則與定義查詢'},
  sessions: {id: 'S01', method: 'GET', path: '/api/v2/sessions', backendImplemented: true, frontendAvailable: true, note: '場次列表'},
  sessionDetail: {id: 'S02', method: 'GET', path: '/api/v2/sessions/{sessionId}', backendImplemented: true, frontendAvailable: true, note: '場次詳情'},
  readiness: {id: 'S03', method: 'GET', path: '/api/v2/sessions/{sessionId}/readiness', backendImplemented: true, frontendAvailable: true, note: '開場條件'},
  preparationReport: {id: '02F-1', method: 'GET', path: '/api/v2/sessions/{sessionId}/preparation-report', backendImplemented: true, frontendAvailable: true, note: '準備缺件診斷'},
  patients: {id: '#11', method: 'GET', path: '（未規劃）', backendImplemented: false, frontendAvailable: false, note: '受檢者名冊來源'},
  listVisits: {id: 'C02／V01', method: 'GET', path: '/api/v2/sessions/{sessionId}/visits', backendImplemented: true, frontendAvailable: false, note: '受檢者列表'},
  getVisit: {id: 'C03／V02', method: 'GET', path: '/api/v2/visits/{visitId}', backendImplemented: false, frontendAvailable: false, note: '受檢者詳情'},
  listTasks: {id: 'C04／V03', method: 'GET', path: '/api/v2/visits/{visitId}/tasks', backendImplemented: true, frontendAvailable: false, note: '檢查項目'},
  listExecutions: {id: 'D01', method: 'GET', path: '/api/v2/tasks/{taskId}/executions', backendImplemented: false, frontendAvailable: false, note: '執行紀錄'},
  createVisit: {id: 'C01／W03', method: 'POST', path: '/api/v2/sessions/{sessionId}/visits', backendImplemented: false, frontendAvailable: false, note: '登記受檢者與檢查需求'},
  checkIn: {id: 'M4', method: 'POST', path: '/api/v2/visits/{visitId}/check-in', backendImplemented: false, frontendAvailable: false, note: '報到'},
  queueTask: {id: 'D04', method: 'POST', path: '/api/v2/tasks/{taskId}/executions', backendImplemented: false, frontendAvailable: false, note: '排入站點'},
  startExecution: {id: 'D05', method: 'POST', path: '/api/v2/executions/{executionId}/start', backendImplemented: false, frontendAvailable: false, note: '開始檢查'},
  completeExecution: {id: 'D07', method: 'POST', path: '/api/v2/executions/{executionId}/complete', backendImplemented: false, frontendAvailable: false, note: '完成檢查（正式需 token）'},
  abortExecution: {id: 'D08', method: 'POST', path: '/api/v2/executions/{executionId}/abort', backendImplemented: false, frontendAvailable: false, note: '中止檢查'},
  finishVisit: {id: '#8', method: 'POST', path: '（未規劃）', backendImplemented: false, frontendAvailable: false, note: '結束受檢'},
} as const satisfies Record<string, PlannedEndpoint>
