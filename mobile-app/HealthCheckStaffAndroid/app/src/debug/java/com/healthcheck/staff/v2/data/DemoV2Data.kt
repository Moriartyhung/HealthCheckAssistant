package com.healthcheck.staff.v2.data

/*
 * V2 Demo 虛構資料（DEMO ONLY）。
 * 識別碼一律以 DEMO- 開頭、姓名為明顯虛構；不是 Oracle 資料、不是老師 checkpoint 規則，也不是 V1 seed。
 * 「DEMO-OPEN」是模擬開場場次，只供 Demo 展示，不代表 Oracle 中已有可營運或已核可的場次。
 * 場次、檢查定義與站點代碼和 React Demo 相同；受檢者登記的初始資料與 Android 受檢者 App 相同（兩個 App 各自在記憶體中，不會同步）。
 */
object DemoV2Data {
    const val RULESET_ID = "DEMO-RS1"
    private const val S_DRAFT = "DEMO-S1"
    private const val S_OPEN = "DEMO-S2"

    val sessions: List<V2Session> = listOf(
        V2Session(
            sessionId = S_DRAFT, sessionCode = "DEMO-DRAFT", rulesetId = RULESET_ID, versionCode = "DEMO-RULESET-DRAFT",
            mode = "LIVE", status = SessionStatus.DRAFT, startsAt = null, endsAt = null, timezoneRegion = "Asia/Taipei",
            activeCalRev = null, stateRev = "0", rowVersion = "0", localDate = null,
            readiness = V2Readiness(
                sessionId = S_DRAFT, rulesetStatus = "DRAFT", stateRev = "0", rowVersion = "0", activeCalRev = null,
                evaluatedAt = "2026-11-01T09:00:00+08:00", canSaveDraft = true, canRegisterVisit = false, canOpen = false,
                canExecute = false, schedulingReady = false, assessmentStatus = "DEMO_SIMULATED",
                blockers = listOf(
                    V2Blocker("RULESET_NOT_APPROVED", "REGISTER_VISIT", "rulesetStatus", "BLOCKER"),
                    V2Blocker("SESSION_DATE_MISSING", "OPEN", "startsAt", "BLOCKER"),
                    V2Blocker("SESSION_END_MISSING", "OPEN", "endsAt", "BLOCKER"),
                    V2Blocker("CALENDAR_UNPUBLISHED", "EXECUTE", "activeCalRev", "BLOCKER"),
                ),
            ),
        ),
        V2Session(
            sessionId = S_OPEN, sessionCode = "DEMO-OPEN", rulesetId = RULESET_ID, versionCode = "DEMO-RULESET-SIMULATED",
            mode = "LIVE", status = SessionStatus.OPEN, startsAt = "2026-11-02T08:00:00+08:00", endsAt = "2026-11-02T12:00:00+08:00",
            timezoneRegion = "Asia/Taipei", activeCalRev = "1", stateRev = "4", rowVersion = "1", localDate = "2026-11-02",
            readiness = V2Readiness(
                sessionId = S_OPEN, rulesetStatus = "APPROVED", stateRev = "4", rowVersion = "1", activeCalRev = "1",
                evaluatedAt = "2026-11-02T07:50:00+08:00", canSaveDraft = false, canRegisterVisit = true, canOpen = false,
                canExecute = true, schedulingReady = false, assessmentStatus = "DEMO_SIMULATED",
                blockers = listOf(V2Blocker("SOLVER_NOT_IMPLEMENTED", "SCHEDULE", "scheduling", "BLOCKER")),
            ),
        ),
    )

    private fun def(n: Int, name: String, kind: String, role: String, fasting: String = "NONE", minFast: Long? = null) =
        V2ExamDefinition(RULESET_ID, "DEMO-E$n", "DEMO-EX%02d".format(n), name, kind, role, fasting, minFast)

    val examDefinitions: List<V2ExamDefinition> = listOf(
        def(1, "報到服務（示範）", "SERVICE", "FIRST"),
        def(2, "身高體重（示範）", "EXAM", "NORMAL"),
        def(3, "抽血（示範）", "EXAM", "NORMAL", "REQUIRED", 28800),
        def(4, "胸部X光（示範）", "EXAM", "NORMAL"),
        def(5, "超音波（示範）", "EXAM", "NORMAL", "UNKNOWN"),
        def(6, "磁振造影（示範）", "EXAM", "NORMAL", "UNKNOWN"),
        def(7, "離場服務（示範）", "SERVICE", "LAST"),
    )

    val checkpoints: List<V2Checkpoint> = listOf(
        V2Checkpoint("DEMO-C1", "DEMO-CP01", "報到櫃台（示範）", "示範大樓 1F"),
        V2Checkpoint("DEMO-C2", "DEMO-CP02", "量測站（示範）", "示範大樓 2F"),
        V2Checkpoint("DEMO-C3", "DEMO-CP03", "抽血站（示範）", "示範大樓 2F"),
        V2Checkpoint("DEMO-C4", "DEMO-CP04", "影像站（示範）", "示範大樓 3F"),
        V2Checkpoint("DEMO-C5", "DEMO-CP05", "離場櫃台（示範）", "示範大樓 1F"),
    )

    private fun offer(n: Int, exam: Int, checkpoint: Int) = V2Offering(
        "DEMO-O$n", "DEMO-E$exam", "DEMO-C$checkpoint", "DEMO-EX%02d".format(exam), "DEMO-CP%02d".format(checkpoint),
    )

    /** 同一類檢查可在哪個站做（影像站提供 X光、超音波、磁振造影）。 */
    val offerings: List<V2Offering> = listOf(offer(1, 1, 1), offer(2, 2, 2), offer(3, 3, 3), offer(4, 4, 4), offer(5, 5, 4), offer(6, 6, 4), offer(7, 7, 5))

    val patients: List<DemoPatient> = listOf(
        DemoPatient("DEMO-P01", "示範甲"),
        DemoPatient("DEMO-P02", "示範乙"),
        DemoPatient("DEMO-P03", "示範丙"),
        DemoPatient("DEMO-P04", "示範丁"),
    )

    private fun visit(id: Int, patient: String, status: String, arrival: String?, checkedInAt: String?) = V2Visit(
        visitId = "DEMO-V$id", sessionId = S_OPEN, rulesetId = RULESET_ID, patientId = patient, occurrenceNo = "1",
        flowMode = "ADVANCED", status = status, arrivalSeq = arrival, checkedInAt = checkedInAt, releaseAt = null,
        dueAt = null, mobilityProfile = null, rowVersion = "1",
    )

    /** DEMO-P04 沒有任何登記，用來展示「尚未登記」。DRAFT 場次沒有登記。 */
    val visits: List<V2Visit> = listOf(
        visit(1, "DEMO-P02", VisitStatus.CHECKED_IN, "1", "2026-11-02T08:02:00+08:00"),
        visit(2, "DEMO-P01", VisitStatus.PLANNED, null, null),
        visit(3, "DEMO-P03", VisitStatus.FINISHED, "2", "2026-11-02T08:05:00+08:00"),
    )

    private fun task(n: Int, visit: Int, exam: Int, status: String, completedAt: String? = null, required: Boolean = true, variant: String = "UNKNOWN"): V2Task {
        val d = examDefinitions[exam - 1]
        return V2Task(
            taskId = "DEMO-T$n", visitId = "DEMO-V$visit", sessionId = S_OPEN, rulesetId = RULESET_ID, examDefId = d.examDefId,
            examCode = d.examCode, examName = d.examName, occurrenceNo = "1", variantCode = variant, required = required,
            status = status, earliestStartAt = null, latestEndAt = null, completedAt = completedAt, sourceKind = "LIVE",
            rowVersion = if (completedAt != null) "2" else "0",
        )
    }

    val tasks: List<V2Task> = listOf(
        // DEMO-V1 示範乙：已報到，進行中
        task(1, 1, 1, TaskStatus.COMPLETED, "2026-11-02T08:04:00+08:00"),
        task(2, 1, 2, TaskStatus.COMPLETED, "2026-11-02T08:12:00+08:00"),
        task(3, 1, 3, TaskStatus.PENDING),
        task(4, 1, 4, TaskStatus.IN_PROGRESS),
        task(5, 1, 7, TaskStatus.PENDING),
        // DEMO-V2 示範甲：已登記、尚未報到；磁振造影為選做
        task(6, 2, 1, TaskStatus.PENDING),
        task(7, 2, 2, TaskStatus.PENDING),
        task(8, 2, 6, TaskStatus.PENDING, required = false, variant = "ABDOMEN"),
        task(9, 2, 7, TaskStatus.PENDING),
        // DEMO-V3 示範丙：全部完成
        task(10, 3, 1, TaskStatus.COMPLETED, "2026-11-02T08:06:00+08:00"),
        task(11, 3, 2, TaskStatus.COMPLETED, "2026-11-02T08:15:00+08:00"),
        task(12, 3, 4, TaskStatus.COMPLETED, "2026-11-02T08:30:00+08:00"),
        task(13, 3, 7, TaskStatus.COMPLETED, "2026-11-02T08:41:00+08:00"),
    )

    private fun exec(n: Int, taskNo: Int, visit: Int, exam: Int, offering: Int, status: String, queuedAt: String, startedAt: String?, endedAt: String?) = V2Execution(
        executionId = "DEMO-X$n", taskId = "DEMO-T$taskNo", visitId = "DEMO-V$visit", sessionId = S_OPEN, rulesetId = RULESET_ID,
        examDefId = "DEMO-E$exam", offeringId = "DEMO-O$offering", attemptNo = "1", status = status,
        queuedAt = queuedAt, startedAt = startedAt, endedAt = endedAt, sourceKind = "LIVE", rowVersion = "1",
    )

    val executions: List<V2Execution> = listOf(
        exec(1, 1, 1, 1, 1, ExecutionStatus.COMPLETED, "2026-11-02T08:02:00+08:00", "2026-11-02T08:02:00+08:00", "2026-11-02T08:04:00+08:00"),
        exec(2, 2, 1, 2, 2, ExecutionStatus.COMPLETED, "2026-11-02T08:08:00+08:00", "2026-11-02T08:08:00+08:00", "2026-11-02T08:12:00+08:00"),
        exec(3, 4, 1, 4, 4, ExecutionStatus.IN_PROGRESS, "2026-11-02T08:20:00+08:00", "2026-11-02T08:22:00+08:00", null),
        exec(4, 10, 3, 1, 1, ExecutionStatus.COMPLETED, "2026-11-02T08:05:00+08:00", "2026-11-02T08:05:00+08:00", "2026-11-02T08:06:00+08:00"),
        exec(5, 11, 3, 2, 2, ExecutionStatus.COMPLETED, "2026-11-02T08:10:00+08:00", "2026-11-02T08:10:00+08:00", "2026-11-02T08:15:00+08:00"),
        exec(6, 12, 3, 4, 4, ExecutionStatus.COMPLETED, "2026-11-02T08:20:00+08:00", "2026-11-02T08:24:00+08:00", "2026-11-02T08:30:00+08:00"),
        exec(7, 13, 3, 7, 7, ExecutionStatus.COMPLETED, "2026-11-02T08:38:00+08:00", "2026-11-02T08:38:00+08:00", "2026-11-02T08:41:00+08:00"),
    )
}
