package com.healthcheck.staff.v2.data

/**
 * 工作人員 App 的 V2 資料介面（讀取＋站點操作）。
 *
 * 目前只有 Demo（記憶體）實作 [InMemoryStaffV2Repository]。
 * 後端 Visit／Task／Execution 的讀取與寫入 API 都尚未實作；正式 Retrofit 實作要等 API 完成、
 * 契約與可信站點身份／Android 認證方式核定後才新增，方法簽章可能依核定內容調整。
 */
interface StaffV2Repository {
    suspend fun listSessions(): List<V2Session>
    suspend fun listCheckpoints(sessionId: String): List<V2Checkpoint>
    suspend fun listOfferings(sessionId: String): List<V2Offering>
    suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition>
    /** 【暫定】Demo 名冊；正式受檢者顯示資料來源待確認。 */
    suspend fun listDemoPatients(): List<DemoPatient>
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
