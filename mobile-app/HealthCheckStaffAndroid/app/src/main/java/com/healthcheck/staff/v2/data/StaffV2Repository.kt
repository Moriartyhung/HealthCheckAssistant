package com.healthcheck.staff.v2.data

/**
 * 工作人員 App 的 V2 資料介面（讀取＋站點操作）。
 *
 * 實作：
 * - Demo：src/debug 的 InMemoryStaffV2Repository（只在 Debug 版）。
 * - 正式：remote/RemoteStaffV2Repository（Retrofit）。Android 尚無經核定的可信認證與可信站點身分，
 *   目前一律回 [V2Error.AuthUnavailable]。後端已實作但 App 尚未啟用的端點回 [V2Error.NotEnabled]；
 *   V2.1 待完成（後端尚未實作）的端點回 [V2Error.NotImplemented]。都不會送出請求，也不會改用 Demo 資料。
 */
interface StaffV2Repository {
    suspend fun listSessions(): List<V2Session>
    suspend fun listCheckpoints(sessionId: String): List<V2Checkpoint>
    suspend fun listOfferings(sessionId: String): List<V2Offering>
    suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition>
    /** 【未核定】顯示用受檢者名冊；正式資料來源待確認。 */
    suspend fun listPatients(): List<DemoPatient>
    /** GET /api/v2/sessions/{sessionId}/visits（後端已實作；App 尚未啟用，需要可信 scope）。 */
    suspend fun listVisits(sessionId: String): List<V2Visit>
    /** GET /api/v2/visits/{visitId}/tasks（後端已實作；App 尚未啟用，需要可信 scope）。 */
    suspend fun listTasks(visitId: String): List<V2Task>
    /**
     * Demo 站點流程用的執行紀錄（草案格式 [V2Execution]）。正式 P4 格式見 [taskExecutions]；
     * 兩者的轉換在 App 改接 V2 API（M1）時處理，正式實作目前回 [V2Error.NotEnabled]。
     */
    suspend fun listExecutions(taskId: String): List<V2Execution>

    /** P1 GET /api/v2/sessions/{sessionId}/plan-state。 */
    suspend fun planState(sessionId: String): V2PlanState
    /** P4 GET /api/v2/tasks/{taskId}/executions（TaskExecutionsResponse）。 */
    suspend fun taskExecutions(taskId: String): V2TaskExecutions
    /** P2 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start（無本文；以 taskId 為鍵）。 */
    suspend fun startTask(sessionId: String, taskId: String, guard: V2TaskGuard?): V2TaskCommandResult
    /** P3 POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete（無本文；以 taskId 為鍵）。 */
    suspend fun completeTask(sessionId: String, taskId: String, guard: V2TaskGuard?): V2TaskCommandResult

    /** M4 報到：V2.1 待完成（後端尚未實作）。 */
    suspend fun checkIn(visitId: String): V2Visit
    /** D04 排入站點：V2.1 待完成（後端尚未實作）。 */
    suspend fun queueTask(taskId: String, offeringId: String): V2Execution
    /** D08 中止檢查：V2.1 待完成（後端尚未實作）。 */
    suspend fun abortExecution(executionId: String, reason: String): V2Execution
}
