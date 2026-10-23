import type {
  Checkpoint, CreateVisitInput, ExamDefinition, Execution, Offering, PatientOption, V2Session, Visit, VisitDetail,
} from '../../types/v2Visit'

/**
 * V2 受檢者登記與檢查執行的資料存取介面。
 *
 * 目前只有 Demo（瀏覽器記憶體）實作：src/demo/v2/demoVisitRepository.ts。
 * 後端 Visit／Execution API 尚未實作；正式 HTTP 實作必須等 API 完成且契約核定後才新增，
 * 屆時方法簽章可能依核定的 DTO 調整。
 */
export interface VisitRepository {
  listSessions(): Promise<V2Session[]>
  listExamDefinitions(sessionId: string): Promise<ExamDefinition[]>
  listCheckpoints(sessionId: string): Promise<Checkpoint[]>
  listOfferings(sessionId: string): Promise<Offering[]>
  /** 【暫定】受檢者選單來源待確認（DTO 清單 #11）。 */
  listPatients(): Promise<PatientOption[]>
  /** 【暫定】列表是否附 tasks 待確認；Demo 附 tasks 以計算進度。 */
  listVisits(sessionId: string): Promise<VisitDetail[]>
  getVisit(visitId: string): Promise<VisitDetail>
  /** 【暫定】正式設計是依 task 查詢（D01）；Demo 先以 visit 彙整。 */
  listExecutions(visitId: string): Promise<Execution[]>
  createVisit(sessionId: string, input: CreateVisitInput): Promise<VisitDetail>
  checkIn(visitId: string): Promise<Visit>
  queueTask(taskId: string, offeringId: string): Promise<Execution>
  startExecution(executionId: string): Promise<Execution>
  completeExecution(executionId: string): Promise<Execution>
  abortExecution(executionId: string, reason: string): Promise<Execution>
  finishVisit(visitId: string): Promise<Visit>
}

/** 業務規則拒絕（對應未來 API 的 409／422）；message 為可直接顯示的繁中說明。 */
export class VisitRuleError extends Error {
  constructor(public readonly code: string, message: string) {
    super(message)
    this.name = 'VisitRuleError'
  }
}
