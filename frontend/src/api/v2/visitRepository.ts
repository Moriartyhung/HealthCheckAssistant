import type {
  Checkpoint, CreateVisitInput, ExamDefinition, Execution, Offering, PatientOption, SessionPage, V2Session, Visit, VisitDetail, VisitPage, TaskPage,
} from '../../types/v2Visit'

/**
 * V2 受檢者登記與檢查執行的資料存取介面，Web 畫面只透過這個介面取資料。
 *
 * 實作：
 * - Demo：src/demo/v2/demoVisitRepository.ts（瀏覽器記憶體，只在 npm run dev:demo 使用）
 * - 正式：src/api/v2/httpVisitRepository.ts（已實作的場次／規則 GET 會真的呼叫；
 *   Visit／Task 後端唯讀已實作但 Web 尚未開放；與 Execution 一律回 NOT_AVAILABLE，不送請求）
 * 方法對應的規劃路由見 plannedEndpoints.ts；正式 DTO 核定後可能調整簽章。
 */
export interface VisitRepository {
  /** 依頁碼（0 起算）取得場次；保留後端的 items／total／page／size，不自行截斷或補資料。 */
  listSessions(page: number): Promise<SessionPage>
  /** 直接以 ID 取得單一場次（網址指定、但不在目前頁面時使用）；找不到時拋錯，不改選其他場次。 */
  getSession(sessionId: string): Promise<V2Session>
  listExamDefinitions(sessionId: string): Promise<ExamDefinition[]>
  listCheckpoints(sessionId: string): Promise<Checkpoint[]>
  listOfferings(sessionId: string): Promise<Offering[]>
  /** 【未核定】受檢者名冊來源待確認。 */
  listPatients(): Promise<PatientOption[]>
  /** 分頁契約：page 預設 0、範圍 0..2147483647；size 預設 20、範圍 1..100。 */
  listVisits(sessionId: string, page?: number, size?: number): Promise<VisitPage>
  getVisit(visitId: string): Promise<Visit>
  listTasks(visitId: string, page?: number, size?: number): Promise<TaskPage>
  /** 依 task 查詢，對齊規劃的 D01 GET /api/v2/tasks/{taskId}/executions。 */
  listExecutions(taskId: string): Promise<Execution[]>
  createVisit(sessionId: string, input: CreateVisitInput): Promise<VisitDetail>
  checkIn(visitId: string): Promise<Visit>
  queueTask(taskId: string, offeringId: string): Promise<Execution>
  startExecution(executionId: string): Promise<Execution>
  completeExecution(executionId: string): Promise<Execution>
  abortExecution(executionId: string, reason: string): Promise<Execution>
  finishVisit(visitId: string): Promise<Visit>
}

/** 業務規則拒絕（Demo 用，對應未來 API 的 409／422）；message 為可直接顯示的繁中說明。 */
export class VisitRuleError extends Error {
  constructor(public readonly code: string, message: string) {
    super(message)
    this.name = 'VisitRuleError'
  }
}
