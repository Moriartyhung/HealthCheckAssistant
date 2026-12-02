package com.healthcheck.staff.v2.data

import com.healthcheck.staff.v2.data.remote.NoTrustedV2Auth
import com.healthcheck.staff.v2.data.remote.RemoteStaffV2Repository

/**
 * Debug 版的資料情境，用來在 Emulator 上檢查未授權、資料衝突、離線等畫面（Debug 限定，Release 沒有）。
 * FORBIDDEN／CONFLICT 只影響站點操作（讀取正常），模擬「看得到但不能做」與「別人已更新」。
 * OFFICIAL 使用正式 Retrofit Repository；沒有可信認證時顯示「正式 API 未啟用」，不會連線也不會改用 Demo 資料。
 */
enum class DemoScenario(val label: String) {
    NORMAL("Demo 資料"),
    FORBIDDEN("操作未授權 403"),
    CONFLICT("資料衝突 409"),
    OFFLINE("網路離線"),
    SERVER("伺服器錯誤 500"),
    OFFICIAL("正式 API"),
}

fun repositoryFor(scenario: DemoScenario): StaffV2Repository = when (scenario) {
    DemoScenario.NORMAL -> InMemoryStaffV2Repository()
    DemoScenario.OFFICIAL -> RemoteStaffV2Repository(NoTrustedV2Auth) { error("沒有可信認證時不應建立 Retrofit") }
    else -> ScenarioStaffV2Repository(InMemoryStaffV2Repository(), scenario)
}

class ScenarioStaffV2Repository(
    private val delegate: StaffV2Repository,
    private val scenario: DemoScenario,
) : StaffV2Repository {
    private fun readFailure(): V2Error? = when (scenario) {
        DemoScenario.OFFLINE -> V2Error.Offline()
        DemoScenario.SERVER -> V2Error.Server(500)
        else -> null
    }
    private fun commandFailure(): V2Error? = readFailure() ?: when (scenario) {
        DemoScenario.FORBIDDEN -> V2Error.Forbidden()
        DemoScenario.CONFLICT -> V2Error.Conflict("STALE_ROW_VERSION")
        else -> null
    }
    private suspend fun <T> read(block: suspend () -> T): T { readFailure()?.let { throw it }; return block() }
    private suspend fun <T> command(block: suspend () -> T): T { commandFailure()?.let { throw it }; return block() }

    override suspend fun listSessions() = read { delegate.listSessions() }
    override suspend fun listCheckpoints(sessionId: String) = read { delegate.listCheckpoints(sessionId) }
    override suspend fun listOfferings(sessionId: String) = read { delegate.listOfferings(sessionId) }
    override suspend fun listExamDefinitions(sessionId: String) = read { delegate.listExamDefinitions(sessionId) }
    override suspend fun listPatients() = read { delegate.listPatients() }
    override suspend fun listVisits(sessionId: String) = read { delegate.listVisits(sessionId) }
    override suspend fun listTasks(visitId: String) = read { delegate.listTasks(visitId) }
    override suspend fun listExecutions(taskId: String) = read { delegate.listExecutions(taskId) }
    override suspend fun checkIn(visitId: String) = command { delegate.checkIn(visitId) }
    override suspend fun queueTask(taskId: String, offeringId: String) = command { delegate.queueTask(taskId, offeringId) }
    override suspend fun planState(sessionId: String) = read { delegate.planState(sessionId) }
    override suspend fun taskExecutions(taskId: String) = read { delegate.taskExecutions(taskId) }
    override suspend fun startTask(sessionId: String, taskId: String, guard: V2TaskGuard?) = command { delegate.startTask(sessionId, taskId, guard) }
    override suspend fun completeTask(sessionId: String, taskId: String, guard: V2TaskGuard?) = command { delegate.completeTask(sessionId, taskId, guard) }
    override suspend fun abortExecution(executionId: String, reason: String) = command { delegate.abortExecution(executionId, reason) }
}
