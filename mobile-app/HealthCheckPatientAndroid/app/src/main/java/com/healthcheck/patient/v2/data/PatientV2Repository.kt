package com.healthcheck.patient.v2.data

/**
 * 受檢者 App 的 V2 讀取介面。
 *
 * 實作：
 * - Demo：src/debug 的 InMemoryPatientV2Repository（只在 Debug 版）。
 * - 正式：remote/RemotePatientV2Repository（Retrofit）。Android 尚無經核定的可信認證，
 *   目前一律回 [V2Error.AuthUnavailable]；Visit／Task／Execution 尚無後端 API，回 [V2Error.NotImplemented]，
 *   都不會送出請求，也不會改用 Demo 資料。
 * 方法可能依核定的 DTO 與路由調整（例如改為依場次查詢 visits）。
 */
interface PatientV2Repository {
    suspend fun listSessions(): List<V2Session>
    suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition>
    /** 【未核定】顯示用受檢者名冊；正式資料來源待確認。 */
    suspend fun listPatients(): List<DemoPatient>
    /** 【暫定】正式規劃為 GET /api/v2/sessions/{sessionId}/visits?patientId=…（未實作）。 */
    suspend fun findVisits(patientId: String): List<V2Visit>
    /** 【暫定】規劃 GET /api/v2/visits/{visitId}/tasks（未實作）。 */
    suspend fun listTasks(visitId: String): List<V2Task>
    /** 【暫定】規劃 GET /api/v2/tasks/{taskId}/executions（未實作）。 */
    suspend fun listExecutions(taskId: String): List<V2Execution>
}
