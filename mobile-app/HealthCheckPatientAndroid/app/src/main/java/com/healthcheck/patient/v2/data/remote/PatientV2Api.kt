package com.healthcheck.patient.v2.data.remote

import com.healthcheck.patient.v2.data.V2Collection
import com.healthcheck.patient.v2.data.V2TaskExecutions
import com.healthcheck.patient.v2.data.V2ExamDefinition
import com.healthcheck.patient.v2.data.V2Session
import com.healthcheck.patient.v2.data.V2SessionPage
import com.healthcheck.patient.v2.data.V2Task
import com.healthcheck.patient.v2.data.V2Visit
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 受檢者 App 用到的 V2 端點。
 * 「已實作」：後端 main 已有；「規劃中」：路由取自 02D／02E 設計，後端尚未實作，Repository 呼叫前會先拒絕。
 */
interface PatientV2Api {
    /** 已實作 S01。 */
    @GET("api/v2/sessions")
    suspend fun listSessions(
        @Header("Authorization") authorization: String,
        @Query("page") page: Int = 0,
        @Query("size") size: Int = 20,
    ): Response<V2SessionPage>

    /** 已實作 S02。 */
    @GET("api/v2/sessions/{sessionId}")
    suspend fun getSession(@Header("Authorization") authorization: String, @Path("sessionId") sessionId: String): Response<V2Session>

    /** 已實作 A03。 */
    @GET("api/v2/rulesets/{versionCode}/exam-definitions")
    suspend fun examDefinitions(@Header("Authorization") authorization: String, @Path("versionCode") versionCode: String): Response<V2Collection<V2ExamDefinition>>

    /** Backend read contract aligned; production Android access remains blocked. */
    @GET("api/v2/sessions/{sessionId}/visits")
    suspend fun listVisits(@Header("Authorization") authorization: String, @Path("sessionId") sessionId: String, @Query("page") page: Int = 0, @Query("size") size: Int = 20): Response<V2VisitPage>

    /** Backend read contract aligned; production Android access remains blocked. */
    @GET("api/v2/visits/{visitId}/tasks")
    suspend fun listTasks(@Header("Authorization") authorization: String, @Path("visitId") visitId: String, @Query("page") page: Int = 0, @Query("size") size: Int = 20): Response<V2TaskPage>

    /** P4：以 taskId 查詢執行紀錄（TaskExecutionsResponse）；後端只在 Plan-Store profile 提供，A2 起本機展示 profile 也提供。 */
    @GET("api/v2/tasks/{taskId}/executions")
    suspend fun listExecutions(@Header("Authorization") authorization: String, @Path("taskId") taskId: String): Response<V2TaskExecutions>
}

/** 【未核定】集合回應草案 {items,total,page,size}。 */
data class V2Page<T>(val items: List<T>, val total: Long, val page: Int, val size: Int)
