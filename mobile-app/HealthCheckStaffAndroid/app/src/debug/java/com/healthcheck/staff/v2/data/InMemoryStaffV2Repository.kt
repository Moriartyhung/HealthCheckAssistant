package com.healthcheck.staff.v2.data

import java.math.BigInteger
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * [StaffV2Repository] 的 Demo 實作：資料只存在這個物件的記憶體中，App 結束即重設。
 * 不發出網路請求、不呼叫任何正式 V2 API、不寫入裝置上的任何持久儲存或檔案。
 *
 * 標示 PROVISIONAL 的流程規則是 Demo 暫定，尚未獲後端核定，不是正式業務規格。
 */
class InMemoryStaffV2Repository(
    private val now: () -> String = {
        OffsetDateTime.now(ZoneOffset.ofHours(8)).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX"))
    },
) : StaffV2Repository {
    private val sessions = DemoV2Data.sessions.toMutableList()
    private val visits = DemoV2Data.visits.toMutableList()
    private val tasks = DemoV2Data.tasks.toMutableList()
    private val executions = DemoV2Data.executions.toMutableList()
    private var seq = 100

    private fun nextId(prefix: String) = "$prefix${++seq}"
    private fun bump(rev: String) = (BigInteger(rev) + BigInteger.ONE).toString()

    private fun session(id: String) = sessions.firstOrNull { it.sessionId == id }
        ?: throw V2RuleException("SESSION_NOT_FOUND", "找不到此 Demo 場次。")
    private fun visit(id: String) = visits.firstOrNull { it.visitId == id }
        ?: throw V2RuleException("VISIT_NOT_FOUND", "找不到此受檢者登記。")
    private fun task(id: String) = tasks.firstOrNull { it.taskId == id }
        ?: throw V2RuleException("TASK_NOT_FOUND", "找不到此檢查項目。")
    private fun execution(id: String) = executions.firstOrNull { it.executionId == id }
        ?: throw V2RuleException("EXECUTION_NOT_FOUND", "找不到此執行紀錄。")
    private fun flowRole(t: V2Task) = DemoV2Data.examDefinitions.firstOrNull { it.examDefId == t.examDefId }?.flowRole ?: "NORMAL"

    private fun requireExecutable(sessionId: String) {
        if (!session(sessionId).canExecute())
            throw V2RuleException("SESSION_NOT_EXECUTABLE", "此場次不可執行檢查（DRAFT、未核可或未開場）。")
    }

    private fun replaceVisit(v: V2Visit) { visits[visits.indexOfFirst { it.visitId == v.visitId }] = v }
    private fun replaceTask(t: V2Task) { tasks[tasks.indexOfFirst { it.taskId == t.taskId }] = t }
    private fun replaceExecution(e: V2Execution) { executions[executions.indexOfFirst { it.executionId == e.executionId }] = e }
    private fun setTask(t: V2Task, status: String, completedAt: String? = t.completedAt) =
        replaceTask(t.copy(status = status, completedAt = completedAt, rowVersion = bump(t.rowVersion)))

    override suspend fun listSessions(): List<V2Session> = sessions.toList()
    override suspend fun listCheckpoints(sessionId: String): List<V2Checkpoint> { session(sessionId); return DemoV2Data.checkpoints }
    override suspend fun listOfferings(sessionId: String): List<V2Offering> { session(sessionId); return DemoV2Data.offerings }
    override suspend fun listExamDefinitions(sessionId: String): List<V2ExamDefinition> { session(sessionId); return DemoV2Data.examDefinitions }
    override suspend fun listPatients(): List<DemoPatient> = DemoV2Data.patients
    override suspend fun listVisits(sessionId: String): List<V2Visit> { session(sessionId); return visits.filter { it.sessionId == sessionId } }
    override suspend fun listTasks(visitId: String): List<V2Task> { visit(visitId); return tasks.filter { it.visitId == visitId } }
    override suspend fun listExecutions(taskId: String): List<V2Execution> =
        executions.filter { it.taskId == taskId }.sortedBy { BigInteger(it.attemptNo) }

    override suspend fun checkIn(visitId: String): V2Visit {
        val v = visit(visitId)
        requireExecutable(v.sessionId)
        if (v.status != VisitStatus.PLANNED) throw V2RuleException("VISIT_NOT_PLANNED", "只有「已登記」的受檢者可以報到。")
        val arrived = visits.count { it.sessionId == v.sessionId && it.arrivalSeq != null }
        val updated = v.copy(status = VisitStatus.CHECKED_IN, arrivalSeq = (arrived + 1).toString(), checkedInAt = now(), rowVersion = bump(v.rowVersion))
        replaceVisit(updated)
        return updated
    }

    override suspend fun queueTask(taskId: String, offeringId: String): V2Execution {
        val t = task(taskId)
        val v = visit(t.visitId)
        requireExecutable(v.sessionId)
        if (v.status != VisitStatus.CHECKED_IN) throw V2RuleException("VISIT_NOT_CHECKED_IN", "受檢者尚未報到，不能排入站點。")
        if (t.status != TaskStatus.PENDING) throw V2RuleException("TASK_NOT_PENDING", "此項目目前不是「待檢查」。")
        val offering = DemoV2Data.offerings.firstOrNull { it.offeringId == offeringId }
        if (offering == null || offering.examDefId != t.examDefId) throw V2RuleException("OFFERING_MISMATCH", "此站點不提供這個檢查項目。")
        val siblings = tasks.filter { it.visitId == v.visitId }
        // PROVISIONAL：同一位受檢者同時只能在一個站點排隊或檢查。
        if (siblings.any { it.status == TaskStatus.QUEUED || it.status == TaskStatus.IN_PROGRESS })
            throw V2RuleException("VISIT_BUSY", "此受檢者已在其他站點排隊或檢查中。")
        // PROVISIONAL：首站服務完成前不可做其他項目；末站服務要等其他必做項目都完成。
        val role = flowRole(t)
        if (role != "FIRST" && siblings.any { flowRole(it) == "FIRST" && it.status != TaskStatus.COMPLETED })
            throw V2RuleException("FLOW_ORDER", "請先完成首站服務（暫定規則）。")
        if (role == "LAST" && pendingRequiredTasks(siblings).any { it.taskId != t.taskId })
            throw V2RuleException("FLOW_ORDER", "其他必做項目完成後才能進行末站服務（暫定規則）。")
        val attemptNo = (executions.count { it.taskId == taskId } + 1).toString()
        val created = V2Execution(
            executionId = nextId("DEMO-X"), taskId = taskId, visitId = v.visitId, sessionId = v.sessionId, rulesetId = v.rulesetId,
            examDefId = t.examDefId, offeringId = offeringId, attemptNo = attemptNo, status = ExecutionStatus.QUEUED,
            queuedAt = now(), startedAt = null, endedAt = null, sourceKind = "LIVE", rowVersion = "0",
        )
        executions.add(created)
        setTask(t, TaskStatus.QUEUED) // PROVISIONAL：Task 狀態與 Execution 同步。
        return created
    }

    /**
     * P2／P3 以 taskId 為鍵：找出此項目目前的執行再轉給 Demo 站點流程。Demo 沒有 Plan-Store，不檢查 guard，
     * revision 回報 Demo 場次自己的 stateRev。
     */
    override suspend fun startTask(sessionId: String, taskId: String, guard: V2TaskGuard?): V2TaskCommandResult {
        val e = activeOf(sessionId, taskId, ExecutionStatus.QUEUED, "EXECUTION_NOT_QUEUED", "此項目沒有「排隊中」的執行，請先排入本站。")
        val started = startExecution(e.executionId)
        check(started.taskId == taskId)
        return V2TaskCommandResult(sessionId, taskId, "APPLIED", session(sessionId).stateRev.toLong(), 0)
    }

    override suspend fun completeTask(sessionId: String, taskId: String, guard: V2TaskGuard?): V2TaskCommandResult {
        val e = activeOf(sessionId, taskId, ExecutionStatus.IN_PROGRESS, "EXECUTION_NOT_IN_PROGRESS", "只有「檢查中」可以完成。")
        completeExecution(e.executionId)
        return V2TaskCommandResult(sessionId, taskId, "APPLIED", session(sessionId).stateRev.toLong(), 0)
    }

    /** Demo 沒有 Plan-Store 計畫；P1／P4 的正式格式只由正式 Repository 提供。 */
    override suspend fun planState(sessionId: String): V2PlanState = throw V2Error.NotEnabled("P1 plan-state（Demo 不提供）")
    override suspend fun taskExecutions(taskId: String): V2TaskExecutions = throw V2Error.NotEnabled("P4 task executions（Demo 不提供）")

    private fun activeOf(sessionId: String, taskId: String, status: String, code: String, message: String): V2Execution {
        if (task(taskId).sessionId != sessionId) throw V2RuleException("TASK_NOT_IN_SESSION", "此檢查項目不屬於指定的場次。")
        return executions.firstOrNull { it.taskId == taskId && it.status == status } ?: throw V2RuleException(code, message)
    }

    /** Demo 站點流程（以 executionId 操作）；只供 Demo 與其測試使用。 */
    suspend fun startExecution(executionId: String): V2Execution {
        val e = execution(executionId)
        requireExecutable(e.sessionId)
        if (e.status != ExecutionStatus.QUEUED) throw V2RuleException("EXECUTION_NOT_QUEUED", "只有「排隊中」可以開始。")
        val updated = e.copy(status = ExecutionStatus.IN_PROGRESS, startedAt = now(), rowVersion = bump(e.rowVersion))
        replaceExecution(updated)
        setTask(task(e.taskId), TaskStatus.IN_PROGRESS)
        return updated
    }

    suspend fun completeExecution(executionId: String): V2Execution {
        val e = execution(executionId)
        requireExecutable(e.sessionId)
        if (e.status != ExecutionStatus.IN_PROGRESS) throw V2RuleException("EXECUTION_NOT_IN_PROGRESS", "只有「檢查中」可以完成。")
        val updated = e.copy(status = ExecutionStatus.COMPLETED, endedAt = now(), rowVersion = bump(e.rowVersion))
        replaceExecution(updated)
        setTask(task(e.taskId), TaskStatus.COMPLETED, updated.endedAt)
        return updated
    }

    override suspend fun abortExecution(executionId: String, reason: String): V2Execution {
        val e = execution(executionId)
        requireExecutable(e.sessionId)
        if (e.status != ExecutionStatus.QUEUED && e.status != ExecutionStatus.IN_PROGRESS)
            throw V2RuleException("EXECUTION_NOT_ACTIVE", "只有排隊中或檢查中可以中止。")
        if (reason.isBlank()) throw V2RuleException("ABORT_REASON_REQUIRED", "請填寫中止原因。")
        val updated = e.copy(status = ExecutionStatus.ABORTED, endedAt = now(), rowVersion = bump(e.rowVersion))
        replaceExecution(updated)
        setTask(task(e.taskId), TaskStatus.PENDING) // PROVISIONAL：中止後項目回到待檢查，可重新排入（attemptNo 遞增）。
        return updated
    }
}
