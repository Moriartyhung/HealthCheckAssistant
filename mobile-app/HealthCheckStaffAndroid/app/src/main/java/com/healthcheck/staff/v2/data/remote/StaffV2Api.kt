package com.healthcheck.staff.v2.data.remote

import com.healthcheck.staff.v2.data.V2Checkpoint
import com.healthcheck.staff.v2.data.V2Collection
import com.healthcheck.staff.v2.data.V2Execution
import com.healthcheck.staff.v2.data.V2ExamDefinition
import com.healthcheck.staff.v2.data.V2Offering
import com.healthcheck.staff.v2.data.V2PlanActivation
import com.healthcheck.staff.v2.data.V2PlanState
import com.healthcheck.staff.v2.data.V2ReplanCandidate
import com.healthcheck.staff.v2.data.V2TaskCommandResult
import com.healthcheck.staff.v2.data.V2TaskExecutions
import com.healthcheck.staff.v2.data.V2Session
import com.healthcheck.staff.v2.data.V2SessionPage
import com.healthcheck.staff.v2.data.V2Task
import com.healthcheck.staff.v2.data.V2Visit
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 工作人員 App 用到的 V2 端點，分三種狀態：
 * - 已實作並使用：場次、規則定義。
 * - 後端已實作、App 尚未啟用：Visit／Task 讀取。
 * - P1–P4（Plan-Store；A2 起本機展示 profile 提供）與 P5／P6（只在本機展示模式，A3）：V2.1 M1 起由整合展示的站點作業使用。
 * - V2.1 待完成（後端尚未實作，未取消）：報到（M4）、排入（D04）、中止（D08）。介面保留宣告，Repository 一律先拒絕，不會呼叫。
 */
interface StaffV2Api {
    @GET("api/v2/sessions")
    suspend fun listSessions(@Header("Authorization") authorization: String, @Query("page") page: Int = 0, @Query("size") size: Int = 20): Response<V2SessionPage>

    @GET("api/v2/sessions/{sessionId}")
    suspend fun getSession(@Header("Authorization") authorization: String, @Path("sessionId") sessionId: String): Response<V2Session>

    /** 已實作 A03／A05／A06（checkpoint 的 location 為巢狀物件，Repository 會轉成 locationName）。 */
    @GET("api/v2/rulesets/{versionCode}/exam-definitions")
    suspend fun examDefinitions(@Header("Authorization") authorization: String, @Path("versionCode") versionCode: String): Response<V2Collection<V2ExamDefinition>>

    @GET("api/v2/rulesets/{versionCode}/checkpoints")
    suspend fun checkpoints(@Header("Authorization") authorization: String, @Path("versionCode") versionCode: String): Response<V2Collection<CheckpointDto>>

    @GET("api/v2/rulesets/{versionCode}/offerings")
    suspend fun offerings(@Header("Authorization") authorization: String, @Path("versionCode") versionCode: String): Response<V2Collection<V2Offering>>

    /** Visit/Task backend read contracts aligned; production Android access remains blocked. */
    @GET("api/v2/sessions/{sessionId}/visits")
    suspend fun listVisits(@Header("Authorization") authorization: String, @Path("sessionId") sessionId: String, @Query("page") page: Int = 0, @Query("size") size: Int = 20): Response<V2VisitPage>

    @GET("api/v2/visits/{visitId}/tasks")
    suspend fun listTasks(@Header("Authorization") authorization: String, @Path("visitId") visitId: String, @Query("page") page: Int = 0, @Query("size") size: Int = 20): Response<V2TaskPage>

    /** P1：目前計畫、已完成與進行中的檢查。 */
    @GET("api/v2/sessions/{sessionId}/plan-state")
    suspend fun planState(@Header("Authorization") authorization: String, @Path("sessionId") sessionId: String): Response<V2PlanState>

    /** P4：以 taskId 查詢執行紀錄（TaskExecutionsResponse）。 */
    @GET("api/v2/tasks/{taskId}/executions")
    suspend fun listExecutions(@Header("Authorization") authorization: String, @Path("taskId") taskId: String): Response<V2TaskExecutions>

    /** P2／P3 的 CSRF token；回應另帶 Set-Cookie（HC_V2_PLANSTORE_CSRF），命令時以 Cookie 標頭送回。 */
    @GET("api/v2/plan-store/csrf")
    suspend fun planStoreCsrf(@Header("Authorization") authorization: String): Response<V2CsrfToken>

    /** P2：開始檢查。以 taskId 為鍵、沒有本文（時間取自伺服器）。 */
    @POST("api/v2/sessions/{sessionId}/tasks/{taskId}/start")
    suspend fun startTask(
        @Header("Authorization") authorization: String,
        @Path("sessionId") sessionId: String,
        @Path("taskId") taskId: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Header("X-HC-State-Rev") stateRev: String,
        @Header("X-HC-Plan-Version") planVersion: String?,
        @Header("X-HC-V2-CSRF") csrfToken: String,
        @Header("Cookie") csrfCookie: String,
    ): Response<V2TaskCommandResult>

    /** P3：完成檢查。標頭與 P2 相同，沒有本文。 */
    @POST("api/v2/sessions/{sessionId}/tasks/{taskId}/complete")
    suspend fun completeTask(
        @Header("Authorization") authorization: String,
        @Path("sessionId") sessionId: String,
        @Path("taskId") taskId: String,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Header("X-HC-State-Rev") stateRev: String,
        @Header("X-HC-Plan-Version") planVersion: String?,
        @Header("X-HC-V2-CSRF") csrfToken: String,
        @Header("Cookie") csrfCookie: String,
    ): Response<V2TaskCommandResult>

    /** P5：產生重排候選（伺服器求解與 Java 驗算，不套用）。沒有本文。 */
    @POST("api/v2/sessions/{sessionId}/replans")
    suspend fun replan(
        @Header("Authorization") authorization: String,
        @Path("sessionId") sessionId: String,
        @Header("X-HC-State-Rev") stateRev: String,
        @Header("X-HC-V2-CSRF") csrfToken: String,
        @Header("Cookie") csrfCookie: String,
    ): Response<V2ReplanCandidate>

    /** P6：套用 P5 產生、仍然有效的候選。沒有本文。 */
    @POST("api/v2/sessions/{sessionId}/plans/{version}/activate")
    suspend fun activatePlan(
        @Header("Authorization") authorization: String,
        @Path("sessionId") sessionId: String,
        @Path("version") version: String,
        @Header("X-HC-State-Rev") stateRev: String,
        @Header("X-HC-V2-CSRF") csrfToken: String,
        @Header("Cookie") csrfCookie: String,
    ): Response<V2PlanActivation>

    /** V2.1 待完成（後端尚未實作，未取消）：報到 M4、排入 D04、中止 D08。只保留宣告，不得呼叫。 */
    @POST("api/v2/visits/{visitId}/check-in")
    suspend fun checkIn(@Header("Authorization") authorization: String, @Path("visitId") visitId: String, @Body body: CommandRequest): Response<V2Visit>

    @POST("api/v2/tasks/{taskId}/executions")
    suspend fun queueTask(@Header("Authorization") authorization: String, @Path("taskId") taskId: String, @Body body: QueueRequest): Response<V2Execution>

    @POST("api/v2/executions/{executionId}/abort")
    suspend fun abort(@Header("Authorization") authorization: String, @Path("executionId") executionId: String, @Body body: AbortRequest): Response<V2Execution>
}

/** 【未核定】集合回應草案 {items,total,page,size}。 */
data class V2Page<T>(val items: List<T>, val total: Long, val page: Int, val size: Int)
data class LocationDto(val locationName: String?)
data class CheckpointDto(val checkpointId: String, val checkpointCode: String, val checkpointName: String, val location: LocationDto?)

/** 【草案】V2.1 待完成命令（M4、D04、D08）的 body；後端實作時以實際契約為準。 */
data class CommandRequest(val requestKey: String, val expectedStateRev: String, val expectedRowVersion: String?)
data class QueueRequest(val offeringId: String, val requestKey: String, val expectedStateRev: String)
data class AbortRequest(val requestKey: String, val expectedStateRev: String, val expectedRowVersion: String, val reason: String)
