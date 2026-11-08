package com.healthcheck.staff.v2.data.remote

import com.healthcheck.staff.v2.data.V2Checkpoint
import com.healthcheck.staff.v2.data.V2Collection
import com.healthcheck.staff.v2.data.V2Execution
import com.healthcheck.staff.v2.data.V2ExamDefinition
import com.healthcheck.staff.v2.data.V2Offering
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
 * 工作人員 App 用到的 V2 端點。
 * 「已實作」：後端 main 已有；「規劃中」：路由與 body 取自 02D／02E 設計，後端尚未實作，Repository 呼叫前會先拒絕。
 * 正式命令都需要可信站點身分、requestKey 與 expectedStateRev／RowVersion（樂觀鎖），細節待核定。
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

    @GET("api/v2/tasks/{taskId}/executions")
    suspend fun listExecutions(@Header("Authorization") authorization: String, @Path("taskId") taskId: String): Response<V2Page<V2Execution>>

    /** 規劃中（未實作）：check-in、D04、D05、D07、D08。 */
    @POST("api/v2/visits/{visitId}/check-in")
    suspend fun checkIn(@Header("Authorization") authorization: String, @Path("visitId") visitId: String, @Body body: CommandRequest): Response<V2Visit>

    @POST("api/v2/tasks/{taskId}/executions")
    suspend fun queueTask(@Header("Authorization") authorization: String, @Path("taskId") taskId: String, @Body body: QueueRequest): Response<V2Execution>

    @POST("api/v2/executions/{executionId}/start")
    suspend fun start(@Header("Authorization") authorization: String, @Path("executionId") executionId: String, @Body body: CommandRequest): Response<V2Execution>

    @POST("api/v2/executions/{executionId}/complete")
    suspend fun complete(@Header("Authorization") authorization: String, @Path("executionId") executionId: String, @Body body: CompleteRequest): Response<V2Execution>

    @POST("api/v2/executions/{executionId}/abort")
    suspend fun abort(@Header("Authorization") authorization: String, @Path("executionId") executionId: String, @Body body: AbortRequest): Response<V2Execution>
}

/** 【未核定】集合回應草案 {items,total,page,size}。 */
data class V2Page<T>(val items: List<T>, val total: Long, val page: Int, val size: Int)
data class LocationDto(val locationName: String?)
data class CheckpointDto(val checkpointId: String, val checkpointCode: String, val checkpointName: String, val location: LocationDto?)

/** 【草案】02D 命令 body；requestKey ≤ 64 字元，revision 為十進位字串。 */
data class CommandRequest(val requestKey: String, val expectedStateRev: String, val expectedRowVersion: String?)
data class QueueRequest(val offeringId: String, val requestKey: String, val expectedStateRev: String)
data class CompleteRequest(val token: String, val requestKey: String, val expectedStateRev: String, val expectedRowVersion: String)
data class AbortRequest(val requestKey: String, val expectedStateRev: String, val expectedRowVersion: String, val reason: String)
