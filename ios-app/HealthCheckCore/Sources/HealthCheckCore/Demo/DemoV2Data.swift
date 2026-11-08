#if DEBUG
/*
 * V2 Demo 虛構資料（DEMO ONLY，只編進 Debug Build）。
 * 與 Android HealthCheckPatientAndroid 的 src/debug DemoV2Data.kt 內容相同。
 * 識別碼一律以 DEMO- 開頭、姓名為明顯虛構；不是 Oracle 資料、不是老師 checkpoint 規則，也不是 V1 seed。
 * 「DEMO-OPEN」是模擬開場場次，只供 Demo 展示，不代表 Oracle 中已有可營運或已核可的場次。
 */
public enum DemoV2Data {
    public static let rulesetId = "DEMO-RS1"
    static let draftSessionId = "DEMO-S1"
    static let openSessionId = "DEMO-S2"

    public static let sessions: [V2Session] = [
        V2Session(
            sessionId: draftSessionId, sessionCode: "DEMO-DRAFT", rulesetId: rulesetId, versionCode: "DEMO-RULESET-DRAFT",
            mode: "LIVE", status: SessionStatus.draft, startsAt: nil, endsAt: nil, timezoneRegion: "Asia/Taipei",
            activeCalRev: nil, stateRev: "0", rowVersion: "0", localDate: nil,
            readiness: V2Readiness(
                sessionId: draftSessionId, rulesetStatus: "DRAFT", stateRev: "0", rowVersion: "0", activeCalRev: nil,
                evaluatedAt: "2026-11-01T09:00:00+08:00", canSaveDraft: true, canRegisterVisit: false, canOpen: false,
                canExecute: false, schedulingReady: false,
                blockers: [
                    V2Blocker(code: "RULESET_NOT_APPROVED", feature: "REGISTER_VISIT", field: "rulesetStatus", severity: "BLOCKER"),
                    V2Blocker(code: "SESSION_DATE_MISSING", feature: "OPEN", field: "startsAt", severity: "BLOCKER"),
                    V2Blocker(code: "SESSION_END_MISSING", feature: "OPEN", field: "endsAt", severity: "BLOCKER"),
                    V2Blocker(code: "CALENDAR_UNPUBLISHED", feature: "EXECUTE", field: "activeCalRev", severity: "BLOCKER"),
                ],
                assessmentStatus: "DEMO_SIMULATED"
            )
        ),
        V2Session(
            sessionId: openSessionId, sessionCode: "DEMO-OPEN", rulesetId: rulesetId, versionCode: "DEMO-RULESET-SIMULATED",
            mode: "LIVE", status: SessionStatus.open, startsAt: "2026-11-02T08:00:00+08:00", endsAt: "2026-11-02T12:00:00+08:00",
            timezoneRegion: "Asia/Taipei", activeCalRev: "1", stateRev: "4", rowVersion: "1", localDate: "2026-11-02",
            readiness: V2Readiness(
                sessionId: openSessionId, rulesetStatus: "APPROVED", stateRev: "4", rowVersion: "1", activeCalRev: "1",
                evaluatedAt: "2026-11-02T07:50:00+08:00", canSaveDraft: false, canRegisterVisit: true, canOpen: false,
                canExecute: true, schedulingReady: false,
                blockers: [V2Blocker(code: "SOLVER_NOT_IMPLEMENTED", feature: "SCHEDULE", field: "scheduling", severity: "BLOCKER")],
                assessmentStatus: "DEMO_SIMULATED"
            )
        ),
    ]

    private static func def(_ n: Int, _ name: String, _ kind: String, _ role: String, fasting: String = "NONE", minFast: Int64? = nil) -> V2ExamDefinition {
        let code = n < 10 ? "DEMO-EX0\(n)" : "DEMO-EX\(n)"
        return V2ExamDefinition(
            rulesetId: rulesetId, examDefId: "DEMO-E\(n)", examCode: code, examName: name,
            kind: kind, flowRole: role, fastingMode: fasting, minFastSec: minFast
        )
    }

    public static let examDefinitions: [V2ExamDefinition] = [
        def(1, "報到服務（示範）", "SERVICE", "FIRST"),
        def(2, "身高體重（示範）", "EXAM", "NORMAL"),
        def(3, "抽血（示範）", "EXAM", "NORMAL", fasting: "REQUIRED", minFast: 28800),
        def(4, "胸部X光（示範）", "EXAM", "NORMAL"),
        def(5, "超音波（示範）", "EXAM", "NORMAL", fasting: "UNKNOWN"),
        def(6, "磁振造影（示範）", "EXAM", "NORMAL", fasting: "UNKNOWN"),
        def(7, "離場服務（示範）", "SERVICE", "LAST"),
    ]

    /// 站點（與 Android Staff DemoV2Data.checkpoints 相同）。
    public static let checkpoints: [V2Checkpoint] = [
        V2Checkpoint(checkpointId: "DEMO-C1", checkpointCode: "DEMO-CP01", checkpointName: "報到櫃台（示範）", locationName: "示範大樓 1F"),
        V2Checkpoint(checkpointId: "DEMO-C2", checkpointCode: "DEMO-CP02", checkpointName: "量測站（示範）", locationName: "示範大樓 2F"),
        V2Checkpoint(checkpointId: "DEMO-C3", checkpointCode: "DEMO-CP03", checkpointName: "抽血站（示範）", locationName: "示範大樓 2F"),
        V2Checkpoint(checkpointId: "DEMO-C4", checkpointCode: "DEMO-CP04", checkpointName: "影像站（示範）", locationName: "示範大樓 3F"),
        V2Checkpoint(checkpointId: "DEMO-C5", checkpointCode: "DEMO-CP05", checkpointName: "離場櫃台（示範）", locationName: "示範大樓 1F"),
    ]

    private static func offer(_ n: Int, exam: Int, checkpoint: Int) -> V2Offering {
        V2Offering(
            offeringId: "DEMO-O\(n)", examDefId: "DEMO-E\(exam)", checkpointId: "DEMO-C\(checkpoint)",
            examCode: "DEMO-EX0\(exam)", checkpointCode: "DEMO-CP0\(checkpoint)"
        )
    }

    /// 同一類檢查可在哪個站做（影像站提供 X光、超音波、磁振造影）。
    public static let offerings: [V2Offering] = [
        offer(1, exam: 1, checkpoint: 1), offer(2, exam: 2, checkpoint: 2), offer(3, exam: 3, checkpoint: 3),
        offer(4, exam: 4, checkpoint: 4), offer(5, exam: 5, checkpoint: 4), offer(6, exam: 6, checkpoint: 4),
        offer(7, exam: 7, checkpoint: 5),
    ]

    public static let patients: [DemoPatient] = [
        DemoPatient(patientId: "DEMO-P01", displayName: "示範甲"),
        DemoPatient(patientId: "DEMO-P02", displayName: "示範乙"),
        DemoPatient(patientId: "DEMO-P03", displayName: "示範丙"),
        DemoPatient(patientId: "DEMO-P04", displayName: "示範丁"),
    ]

    private static func visit(_ id: Int, _ patient: String, _ status: String, arrival: String?, checkedInAt: String?) -> V2Visit {
        V2Visit(
            visitId: "DEMO-V\(id)", sessionId: openSessionId, rulesetId: rulesetId, patientId: patient, occurrenceNo: "1",
            flowMode: "ADVANCED", status: status, arrivalSeq: arrival, checkedInAt: checkedInAt, releaseAt: nil,
            dueAt: nil, mobilityProfile: nil, rowVersion: "1"
        )
    }

    /// DEMO-P04 沒有任何登記，用來展示「尚未登記」。DRAFT 場次沒有登記。
    public static let visits: [V2Visit] = [
        visit(1, "DEMO-P02", VisitStatus.checkedIn, arrival: "1", checkedInAt: "2026-11-02T08:02:00+08:00"),
        visit(2, "DEMO-P01", VisitStatus.planned, arrival: nil, checkedInAt: nil),
        visit(3, "DEMO-P03", VisitStatus.finished, arrival: "2", checkedInAt: "2026-11-02T08:05:00+08:00"),
    ]

    private static func task(_ n: Int, visit: Int, exam: Int, _ status: String, completedAt: String? = nil, required: Bool = true, variant: String = "UNKNOWN") -> V2Task {
        let d = examDefinitions[exam - 1]
        return V2Task(
            taskId: "DEMO-T\(n)", visitId: "DEMO-V\(visit)", sessionId: openSessionId, rulesetId: rulesetId, examDefId: d.examDefId,
            examCode: d.examCode, examName: d.examName, occurrenceNo: "1", variantCode: variant, required: required,
            status: status, earliestStartAt: nil, latestEndAt: nil, completedAt: completedAt, sourceKind: "LIVE",
            rowVersion: completedAt != nil ? "2" : "0"
        )
    }

    public static let tasks: [V2Task] = [
        // DEMO-V1 示範乙：已報到，進行中
        task(1, visit: 1, exam: 1, TaskStatus.completed, completedAt: "2026-11-02T08:04:00+08:00"),
        task(2, visit: 1, exam: 2, TaskStatus.completed, completedAt: "2026-11-02T08:12:00+08:00"),
        task(3, visit: 1, exam: 3, TaskStatus.pending),
        task(4, visit: 1, exam: 4, TaskStatus.inProgress),
        task(5, visit: 1, exam: 7, TaskStatus.pending),
        // DEMO-V2 示範甲：已登記、尚未報到；磁振造影為選做
        task(6, visit: 2, exam: 1, TaskStatus.pending),
        task(7, visit: 2, exam: 2, TaskStatus.pending),
        task(8, visit: 2, exam: 6, TaskStatus.pending, required: false, variant: "ABDOMEN"),
        task(9, visit: 2, exam: 7, TaskStatus.pending),
        // DEMO-V3 示範丙：全部完成
        task(10, visit: 3, exam: 1, TaskStatus.completed, completedAt: "2026-11-02T08:06:00+08:00"),
        task(11, visit: 3, exam: 2, TaskStatus.completed, completedAt: "2026-11-02T08:15:00+08:00"),
        task(12, visit: 3, exam: 4, TaskStatus.completed, completedAt: "2026-11-02T08:30:00+08:00"),
        task(13, visit: 3, exam: 7, TaskStatus.completed, completedAt: "2026-11-02T08:41:00+08:00"),
    ]

    private static func exec(_ n: Int, task: Int, visit: Int, exam: Int, offering: Int, _ status: String, queuedAt: String, startedAt: String?, endedAt: String?) -> V2Execution {
        V2Execution(
            executionId: "DEMO-X\(n)", taskId: "DEMO-T\(task)", visitId: "DEMO-V\(visit)", sessionId: openSessionId, rulesetId: rulesetId,
            examDefId: "DEMO-E\(exam)", offeringId: "DEMO-O\(offering)", attemptNo: "1", status: status,
            queuedAt: queuedAt, startedAt: startedAt, endedAt: endedAt, sourceKind: "LIVE", rowVersion: "1"
        )
    }

    public static let executions: [V2Execution] = [
        exec(1, task: 1, visit: 1, exam: 1, offering: 1, ExecutionStatus.completed, queuedAt: "2026-11-02T08:02:00+08:00", startedAt: "2026-11-02T08:02:00+08:00", endedAt: "2026-11-02T08:04:00+08:00"),
        exec(2, task: 2, visit: 1, exam: 2, offering: 2, ExecutionStatus.completed, queuedAt: "2026-11-02T08:08:00+08:00", startedAt: "2026-11-02T08:08:00+08:00", endedAt: "2026-11-02T08:12:00+08:00"),
        exec(3, task: 4, visit: 1, exam: 4, offering: 4, ExecutionStatus.inProgress, queuedAt: "2026-11-02T08:20:00+08:00", startedAt: "2026-11-02T08:22:00+08:00", endedAt: nil),
        exec(4, task: 10, visit: 3, exam: 1, offering: 1, ExecutionStatus.completed, queuedAt: "2026-11-02T08:05:00+08:00", startedAt: "2026-11-02T08:05:00+08:00", endedAt: "2026-11-02T08:06:00+08:00"),
        exec(5, task: 11, visit: 3, exam: 2, offering: 2, ExecutionStatus.completed, queuedAt: "2026-11-02T08:10:00+08:00", startedAt: "2026-11-02T08:10:00+08:00", endedAt: "2026-11-02T08:15:00+08:00"),
        exec(6, task: 12, visit: 3, exam: 4, offering: 4, ExecutionStatus.completed, queuedAt: "2026-11-02T08:20:00+08:00", startedAt: "2026-11-02T08:24:00+08:00", endedAt: "2026-11-02T08:30:00+08:00"),
        exec(7, task: 13, visit: 3, exam: 7, offering: 7, ExecutionStatus.completed, queuedAt: "2026-11-02T08:38:00+08:00", startedAt: "2026-11-02T08:38:00+08:00", endedAt: "2026-11-02T08:41:00+08:00"),
    ]
}
#endif
