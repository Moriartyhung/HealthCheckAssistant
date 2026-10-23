package com.healthcheck.patient.v2.data

/**
 * 受檢者 App 的 V2 讀取介面。
 *
 * 目前只有 Demo（記憶體）實作 [InMemoryPatientV2Repository]。
 * 後端 Visit／Task／Execution API 尚未實作，正式 Retrofit 實作要等 API 完成且契約與 Android 認證方式核定後才新增；
 * 屆時方法可能依核定的 DTO 與路由調整（例如改為依場次查詢 visits）。
 */
interface PatientV2Repository {
    suspend fun listSessions(): List<V2Session>
    suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition>
    /** 【暫定】Demo 名冊；正式受檢者資料來源待確認。 */
    suspend fun listDemoPatients(): List<DemoPatient>
    /** 【暫定】正式規劃為 GET /api/v2/sessions/{sessionId}/visits?patientId=…（未實作）。 */
    suspend fun findVisits(patientId: String): List<V2Visit>
    /** 【暫定】規劃 GET /api/v2/visits/{visitId}/tasks（未實作）。 */
    suspend fun listTasks(visitId: String): List<V2Task>
    /** 【暫定】規劃 GET /api/v2/tasks/{taskId}/executions（未實作）。 */
    suspend fun listExecutions(taskId: String): List<V2Execution>
}
