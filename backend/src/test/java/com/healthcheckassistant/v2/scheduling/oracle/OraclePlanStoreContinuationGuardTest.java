package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.healthcheckassistant.v2.scheduling.oracle.OraclePlanStoreItGuard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline checks of the continuation pre-flight (after the first Oracle run). No database. */
class OraclePlanStoreContinuationGuardTest {
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-11-28T22:31:00+08:00");
    private static final OffsetDateTime END = OffsetDateTime.parse("2026-11-29T10:31:00+08:00");
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-28T23:30:00.250+08:00");

    private static Map<Long, String> tasks() {
        var t = new HashMap<Long, String>();
        for (long id = FIRST_TASK; id <= LAST_TASK; id++) t.put(id, id <= 904400712L ? "COMPLETED" : "PENDING");
        return t;
    }

    private static Map<Long, String> visits() {
        var v = new HashMap<Long, String>();
        for (long id = FIRST_TASK; id <= LAST_TASK; id++) v.put(id, id <= 904400716L ? "CHECKED_IN" : "PLANNED");
        return v;
    }

    private static Map<Long, Boolean> offerings() {
        var o = new HashMap<Long, Boolean>();
        for (long id = FIRST_TASK; id <= LAST_TASK; id++) o.put(id, true);
        return o;
    }

    private static List<ExecRow> executions() {
        return new ArrayList<>(List.of(new ExecRow(904400711L, "COMPLETED", "LIVE", 1, true, true),
                new ExecRow(904400712L, "COMPLETED", "LIVE", 1, true, true)));
    }

    private static List<EventRow> events() {
        var e = new ArrayList<EventRow>();
        for (long task : List.of(904400711L, 904400712L))
            for (var type : List.of("STARTED", "TASK_COMPLETED")) e.add(new EventRow(task, type, "V2", true, true, true));
        return e;
    }

    private static ContinuationFacts facts(OffsetDateTime now, long rev, Map<Long, String> tasks, List<ExecRow> ex,
                                           List<EventRow> ev, List<PlanRow> plans) {
        return new ContinuationFacts(DBID, "orcl", WRITER, WRITER, SESSION_CODE, "LIVE", "OPEN", START, END, now, rev,
                tasks, visits(), offerings(), ex, ev, plans);
    }

    private static ContinuationFacts good() {
        return facts(NOW, 5, tasks(), executions(), events(), List.of(new PlanRow("IT-V1", "ACTIVE", null, 9)));
    }

    @Test
    void theContinuationNeedsBothSwitchesAndTheExactToken() {
        var settings = new Settings(PROFILE, "jdbc:oracle:thin:@//127.0.0.1:1521/orcl", WRITER, "x", OWNER);
        assertTrue(continuationSettingsProblems(settings, CONTINUE_TOKEN).isEmpty());
        assertFalse(continuationSettingsProblems(settings, null).isEmpty());
        assertFalse(continuationSettingsProblems(settings, "R1").isEmpty());
        assertFalse(continuationSettingsProblems(new Settings(null, settings.url(), WRITER, "x", OWNER), CONTINUE_TOKEN).isEmpty());
        assertFalse(continuationSettingsProblems(new Settings(PROFILE, settings.url(), "HEALTH_CHECK_TEST", "x", OWNER), CONTINUE_TOKEN).isEmpty());
    }

    @Test
    void theExactFirstRunHistoryIsAccepted() {
        assertEquals(List.of(), continuationProblems(good()));
    }

    @Test
    void anyOtherHistoryIsRefused() {
        var t = tasks(); t.put(904400713L, "IN_PROGRESS");
        assertFalse(continuationProblems(facts(NOW, 5, t, executions(), events(), good().plans())).isEmpty(), "a task moved since R1");
        assertFalse(continuationProblems(facts(NOW, 6, tasks(), executions(), events(), good().plans())).isEmpty(), "STATE_REV moved");
        var ex = executions(); ex.add(new ExecRow(904400713L, "IN_PROGRESS", "LIVE", 1, true, false));
        assertFalse(continuationProblems(facts(NOW, 5, tasks(), ex, events(), good().plans())).isEmpty(), "extra execution");
        var bad = executions(); bad.set(1, new ExecRow(904400712L, "COMPLETED", "LEGACY_IMPORT", 1, true, true));
        assertFalse(continuationProblems(facts(NOW, 5, tasks(), bad, events(), good().plans())).isEmpty(), "unlawful execution");
        var ev = events(); ev.remove(3);
        assertFalse(continuationProblems(facts(NOW, 5, tasks(), executions(), ev, good().plans())).isEmpty(), "missing TASK_COMPLETED");
        var shifted = events(); shifted.set(0, new EventRow(904400711L, "STARTED", "V2", true, false, true));
        assertFalse(continuationProblems(facts(NOW, 5, tasks(), executions(), shifted, good().plans())).isEmpty(), "event time differs");
        assertFalse(continuationProblems(facts(NOW, 5, tasks(), executions(), events(),
                List.of(new PlanRow("IT-V1", "SUPERSEDED", null, 9), new PlanRow("IT-V2", "ACTIVE", "IT-V1", 9)))).isEmpty(), "replanned already");
    }

    @Test
    void theWindowIsJudgedByTheDatabaseClockAndNeverExtended() {
        assertFalse(continuationProblems(facts(END.minusMinutes(29), 5, tasks(), executions(), events(), good().plans())).isEmpty());
        assertFalse(continuationProblems(facts(END.plusMinutes(1), 5, tasks(), executions(), events(), good().plans())).isEmpty());
        assertTrue(writeAllowed(END.minusMinutes(3), END));
        assertFalse(writeAllowed(END.minusMinutes(2), END));
        assertFalse(writeAllowed(END.plusSeconds(1), END));
        assertFalse(writeAllowed(null, END));
    }

    @Test
    void eachCaseHasItsOwnTask() {
        var assigned = List.of(ROLLBACK_TASK, RACE_TASK, INDEX_TASK, SPARE_TASK);
        assertEquals(4, assigned.stream().distinct().count());
        for (long id : assigned) {
            assertEquals("PENDING", tasks().get(id));
            assertEquals("CHECKED_IN", visits().get(id), "a startable task");
        }
        assertEquals("COMPLETED", tasks().get(COMPLETED_TASK));
    }
}
