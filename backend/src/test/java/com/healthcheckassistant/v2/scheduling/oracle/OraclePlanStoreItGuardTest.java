package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.healthcheckassistant.v2.scheduling.oracle.OraclePlanStoreItGuard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline checks of the Oracle IT pre-flight. No database; nothing here can reach Oracle. */
class OraclePlanStoreItGuardTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-29T10:00:00.123+08:00");

    private static Settings settings(String profile, String url, String user, String password, String schema) {
        return new Settings(profile, url, user, password, schema);
    }

    private static Settings good() {
        return settings(PROFILE, "jdbc:oracle:thin:@//127.0.0.1:1521/orcl", WRITER, "secret", OWNER);
    }

    private static List<Long> fixtureTasks() {
        var tasks = new ArrayList<Long>();
        for (long id = FIRST_TASK; id <= LAST_TASK; id++) tasks.add(id);
        return tasks;
    }

    private static Facts facts(OffsetDateTime startsAt, OffsetDateTime endsAt, String status, int executions) {
        return new Facts(DBID, "orcl", WRITER, WRITER, SESSION_CODE, "LIVE", status, startsAt, endsAt, NOW,
                fixtureTasks(), Collections.nCopies(9, "PENDING"), executions, 0, 0);
    }

    @Test
    void theItIsOffUnlessTheTestProfileIsNamedExplicitly() {
        assertTrue(settingsProblems(good()).isEmpty());
        Map<String, String> env = new HashMap<>();
        var none = Settings.from(key -> null, env);
        assertFalse(settingsProblems(none).isEmpty());
        assertTrue(settingsProblems(settings("scheduler-oracle-production", good().url(), WRITER, "x", OWNER))
                .contains("profile must be " + PROFILE));
        assertFalse(settingsProblems(settings(PROFILE, good().url(), WRITER, "x", "HEALTH_CHECK")).isEmpty());
        assertFalse(settingsProblems(settings(PROFILE, good().url(), WRITER, "", OWNER)).isEmpty());
    }

    @Test
    void onlyTheDedicatedWriterMayConnectAndNeverAsSysdba() {
        for (var user : List.of("SYS", "system", "HEALTH_CHECK", "HEALTH_CHECK_TEST", "HC_SCHED_TEST_RO", "HC_RESTORE_DRILL", "OTHER"))
            assertFalse(settingsProblems(settings(PROFILE, good().url(), user, "x", OWNER)).isEmpty(), user);
        assertFalse(settingsProblems(settings(PROFILE, "jdbc:oracle:thin:@//h:1521/orcl?internal_logon=sysdba", WRITER, "x", OWNER)).isEmpty());
        assertFalse(settingsProblems(settings(PROFILE, "jdbc:h2:mem:x", WRITER, "x", OWNER)).isEmpty());
        assertFalse(good().toString().contains("secret"), "the password is never printed");
    }

    @Test
    void theTargetMustBeTheUnusedOpenSyntheticSession() {
        var start = OffsetDateTime.parse("2026-11-29T08:00:00+08:00");
        var end = OffsetDateTime.parse("2026-11-29T20:00:00+08:00");
        assertTrue(factProblems(facts(start, end, "OPEN", 0)).isEmpty());
        assertFalse(factProblems(facts(start, end, "DRAFT", 0)).isEmpty());
        assertFalse(factProblems(facts(start, end, "CLOSED", 0)).isEmpty());
        assertFalse(factProblems(facts(start, end, "OPEN", 1)).isEmpty(), "leftover history is never reused");
        var wrongDb = new Facts(1755560835L, "orcl", WRITER, WRITER, SESSION_CODE, "LIVE", "OPEN", start, end, NOW,
                fixtureTasks(), Collections.nCopies(9, "PENDING"), 0, 0, 0);
        assertFalse(factProblems(wrongDb).isEmpty(), "the source database is refused");
        var ownerSession = new Facts(DBID, "orcl", "HEALTH_CHECK_TEST", "HEALTH_CHECK_TEST", SESSION_CODE, "LIVE", "OPEN",
                start, end, NOW, fixtureTasks(), Collections.nCopies(9, "PENDING"), 0, 0, 0);
        assertEquals(2, factProblems(ownerSession).size());
        var completed = new ArrayList<>(Collections.nCopies(9, "PENDING"));
        completed.set(0, "COMPLETED");
        var used = new Facts(DBID, "orcl", WRITER, WRITER, SESSION_CODE, "LIVE", "OPEN", start, end, NOW, fixtureTasks(),
                completed, 0, 0, 0);
        assertFalse(factProblems(used).isEmpty());
        var otherTasks = new Facts(DBID, "orcl", WRITER, WRITER, SESSION_CODE, "LIVE", "OPEN", start, end, NOW,
                List.of(904400701L), List.of("PENDING"), 0, 0, 0);
        assertFalse(factProblems(otherTasks).isEmpty(), "904400501's tasks are never used");
    }

    @Test
    void aSessionWindowIsJudgedByTheDatabaseClockNotAssumed() {
        // Created for a later hour, or already over, at the moment the IT runs: refused either way.
        assertFalse(factProblems(facts(NOW.plusMinutes(10).withNano(0), NOW.plusHours(5), "OPEN", 0)).isEmpty());
        assertFalse(factProblems(facts(NOW.minusSeconds(30).withNano(0), NOW.plusHours(5), "OPEN", 0)).isEmpty());
        assertFalse(factProblems(facts(NOW.minusHours(5).withNano(0), NOW.minusMinutes(1), "OPEN", 0)).isEmpty());
        assertFalse(factProblems(facts(OffsetDateTime.parse("2035-01-15T08:00:00+08:00"),
                OffsetDateTime.parse("2035-01-15T10:00:00+08:00"), "OPEN", 0)).isEmpty(), "the 2035 window cannot be used");
    }

    @Test
    void actualTimesComeFromTheDatabaseClockAndAreAlwaysInThePast() {
        var epoch = OffsetDateTime.parse("2026-11-29T08:00:00+08:00");
        assertEquals(7198, pastOffset(epoch, NOW, 2));       // 10:00:00.123 -> 7200 s elapsed, 2 s back
        assertTrue(epoch.plusSeconds(pastOffset(epoch, NOW, 2)).isBefore(NOW));
        assertThrows(IllegalArgumentException.class, () -> pastOffset(epoch, NOW, 0), "never at or after the clock");
        assertThrows(IllegalStateException.class, () -> pastOffset(NOW.plusHours(1), NOW, 2));
    }
}
