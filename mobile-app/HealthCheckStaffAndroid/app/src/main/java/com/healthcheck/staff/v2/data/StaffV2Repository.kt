package com.healthcheck.staff.v2.data

/**
 * 工作人員 App 的 V2 資料介面（讀取＋站點操作）。
 *
 * 實作：
 * - Demo：src/debug 的 InMemoryStaffV2Repository（只在 Debug 版）。
 * - 正式：remote/RemoteStaffV2Repository（Retrofit）。Android 尚無經核定的可信認證與可信站點身分，
 *   目前一律回 [V2Error.AuthUnavailable]；Visit／Task／Execution 的讀寫尚無後端 API，回 [V2Error.NotImplemented]，
 *   都不會送出請求，也不會改用 Demo 資料。方法簽章可能依核定的 DTO 調整。
 */
interface StaffV2Repository {
    suspend fun listSessions(): List<V2Session>
    suspend fun listCheckpoints(sessionId: String): List<V2Checkpoint>
    suspend fun listOfferings(sessionId: String): List<V2Offering>
    suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition>
    /** 【未核定】顯示用受檢者名冊；正式資料來源待確認。 */
    suspend fun listPatients(): List<DemoPatient>
    /** 【暫定】規劃 GET /api/v2/sessions/{sessionId}/visits（未實作）。 */
    suspend fun listVisits(sessionId: String): List<V2Visit>
    /** 【暫定】規劃 GET /api/v2/visits/{visitId}/tasks（未實作）。 */
    suspend fun listTasks(visitId: String): List<V2Task>
    /** 【暫定】規劃 GET /api/v2/tasks/{taskId}/executions（未實作）。 */
    suspend fun listExecutions(taskId: String): List<V2Execution>

    /** 【暫定】規劃 POST /api/v2/visits/{visitId}/check-in（未實作）。 */
    suspend fun checkIn(visitId: String): V2Visit
    /** 【暫定】規劃 POST /api/v2/tasks/{taskId}/executions（D04，未實作）。 */
    suspend fun queueTask(taskId: String, offeringId: String): V2Execution
    /** 【暫定】規劃 POST /api/v2/executions/{executionId}/start（D05，未實作）。 */
    suspend fun startExecution(executionId: String): V2Execution
    /** 【暫定】規劃 POST /api/v2/executions/{executionId}/complete（D07，未實作；正式版需要 token）。 */
    suspend fun completeExecution(executionId: String): V2Execution
    /** 【暫定】規劃 POST /api/v2/executions/{executionId}/abort（D08，未實作）。 */
    suspend fun abortExecution(executionId: String, reason: String): V2Execution
}
