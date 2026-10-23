package com.healthcheck.staff.v2.data.remote

import com.healthcheck.staff.v2.data.DemoPatient
import com.healthcheck.staff.v2.data.StaffV2Repository
import com.healthcheck.staff.v2.data.V2Checkpoint
import com.healthcheck.staff.v2.data.V2Error
import com.healthcheck.staff.v2.data.V2Execution
import com.healthcheck.staff.v2.data.V2ExamDefinition
import com.healthcheck.staff.v2.data.V2Offering
import com.healthcheck.staff.v2.data.V2Session
import com.healthcheck.staff.v2.data.V2Task
import com.healthcheck.staff.v2.data.V2Visit

/**
 * 正式 Retrofit Repository（工作人員 App）。
 * - 沒有可信認證（[V2AuthProvider] 回 null）時，所有方法都拋 [V2Error.AuthUnavailable]，不建立連線。
 * - 已實作端點（場次、檢查定義、站點、offering）依實際契約呼叫。
 * - 尚未實作的讀取與命令拋 [V2Error.NotImplemented]，不送請求、不假裝成功、不改用 Demo 資料。
 */
class RemoteStaffV2Repository(
    private val auth: V2AuthProvider,
    api: () -> StaffV2Api,
) : StaffV2Repository {
    private val api by lazy(api)
    private val versions = mutableMapOf<String, String>()

    private fun header(): String = auth.authorizationHeader() ?: throw V2Error.AuthUnavailable()
    private fun planned(endpoint: String): Nothing { header(); throw V2Error.NotImplemented(endpoint) }
    private suspend fun versionOf(h: String, sessionId: String): String =
        versions[sessionId] ?: v2Call { api.getSession(h, sessionId) }.versionCode.also { versions[sessionId] = it }

    override suspend fun listSessions(): List<V2Session> {
        val h = header()
        return v2Call { api.listSessions(h) }.items.onEach { versions[it.sessionId] = it.versionCode }
    }

    override suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition> {
        val h = header()
        return v2Call { api.examDefinitions(h, versionOf(h, sessionId)) }.items
    }

    override suspend fun listCheckpoints(sessionId: String): List<V2Checkpoint> {
        val h = header()
        return v2Call { api.checkpoints(h, versionOf(h, sessionId)) }.items
            .map { V2Checkpoint(it.checkpointId, it.checkpointCode, it.checkpointName, it.location?.locationName) }
    }

    override suspend fun listOfferings(sessionId: String): List<V2Offering> {
        val h = header()
        return v2Call { api.offerings(h, versionOf(h, sessionId)) }.items
    }

    override suspend fun listPatients(): List<DemoPatient> = planned("受檢者名冊（未規劃）")
    override suspend fun listVisits(sessionId: String): List<V2Visit> = planned("C02 GET /api/v2/sessions/{sessionId}/visits")
    override suspend fun listTasks(visitId: String): List<V2Task> = planned("C04 GET /api/v2/visits/{visitId}/tasks")
    override suspend fun listExecutions(taskId: String): List<V2Execution> = planned("D01 GET /api/v2/tasks/{taskId}/executions")
    override suspend fun checkIn(visitId: String): V2Visit = planned("POST /api/v2/visits/{visitId}/check-in")
    override suspend fun queueTask(taskId: String, offeringId: String): V2Execution = planned("D04 POST /api/v2/tasks/{taskId}/executions")
    override suspend fun startExecution(executionId: String): V2Execution = planned("D05 POST /api/v2/executions/{executionId}/start")
    override suspend fun completeExecution(executionId: String): V2Execution = planned("D07 POST /api/v2/executions/{executionId}/complete")
    override suspend fun abortExecution(executionId: String, reason: String): V2Execution = planned("D08 POST /api/v2/executions/{executionId}/abort")
}
