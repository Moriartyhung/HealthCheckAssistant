package com.healthcheck.patient.v2.data

/**
 * 受檢者 App 的 V2 讀取介面。
 *
 * 實作：
 * - Demo：src/debug 的 InMemoryPatientV2Repository（只在 Debug 版）。
 * - 正式：remote/RemotePatientV2Repository（Retrofit）。Android 尚無經核定的可信認證，
 *   目前一律回 [V2Error.AuthUnavailable]。後端已實作但 App 尚未啟用的端點（Visit／Task 讀取、P4）回 [V2Error.NotEnabled]；
 *   V2.1 待完成的端點（受檢者名冊 #11）回 [V2Error.NotImplemented]。都不會送出請求，也不會改用 Demo 資料。
 */
interface PatientV2Repository {
    suspend fun listSessions(): List<V2Session>
    suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition>
    /** #11 受檢者名冊：V2.1 待完成（正式資料來源待確認）。 */
    suspend fun listPatients(): List<DemoPatient>
    /** 依受檢者查詢登記；後端提供 GET /api/v2/sessions/{sessionId}/visits（需要可信 scope），App 尚未啟用。 */
    suspend fun findVisits(patientId: String): List<V2Visit>
    /** GET /api/v2/visits/{visitId}/tasks（後端已實作；App 尚未啟用）。 */
    suspend fun listTasks(visitId: String): List<V2Task>
    /** Demo 畫面用的執行紀錄（草案格式）；正式 P4 格式見 [taskExecutions]，兩者的轉換在 App 改接 V2 API（M2）時處理。 */
    suspend fun listExecutions(taskId: String): List<V2Execution>
    /** P4 GET /api/v2/tasks/{taskId}/executions（TaskExecutionsResponse）。 */
    suspend fun taskExecutions(taskId: String): V2TaskExecutions
}
