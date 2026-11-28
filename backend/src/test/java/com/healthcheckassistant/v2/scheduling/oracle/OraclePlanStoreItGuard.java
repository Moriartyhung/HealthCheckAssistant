package com.healthcheckassistant.v2.scheduling.oracle;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Pre-flight rules for {@code OraclePlanStoreOracleIT}, kept free of any database so they can be unit tested offline.
 * The IT refuses to write anything unless every rule here holds; it never relaxes them.
 */
final class OraclePlanStoreItGuard {
    static final String ENABLE_PROPERTY = "hc.planstore.oracle-it";
    static final String PROFILE = "scheduler-oracle-test";
    static final String OWNER = "HEALTH_CHECK_TEST";
    static final String WRITER = "HC_SCHED_TEST_RW";
    static final long DBID = 1755570891L;
    static final String CON_NAME = "ORCL";
    static final String SESSION_ID = "904400503";
    static final String SESSION_CODE = "SYN-07A-PLANSTORE-IT";
    static final long FIRST_TASK = 904400711L;
    static final long LAST_TASK = 904400719L;
    /** Actual times are taken at least this far behind the database clock, so they have already happened. */
    static final int MIN_PAST_SEC = 2;
    private static final Set<String> FORBIDDEN_USERS = Set.of("SYS", "SYSTEM", "HEALTH_CHECK", OWNER, "HC_SCHED_TEST_RO",
            "HC_RESTORE_DRILL");

    private OraclePlanStoreItGuard() {}

    /** Connection settings, read from SCHEDULER_ORACLE_* (the Stage 06 names). The password is never echoed. */
    record Settings(String profile, String url, String username, String password, String schema) {
        static Settings from(Function<String, String> property, Map<String, String> env) {
            return new Settings(property.apply(ENABLE_PROPERTY), env.get("SCHEDULER_ORACLE_URL"),
                    env.get("SCHEDULER_ORACLE_USERNAME"), env.get("SCHEDULER_ORACLE_PASSWORD"), env.get("SCHEDULER_ORACLE_SCHEMA"));
        }

        @Override
        public String toString() {
            return "Settings[profile=" + profile + ", url=" + url + ", username=" + username + ", schema=" + schema + "]";
        }
    }

    /** Problems with the settings; empty means the IT may connect. */
    static List<String> settingsProblems(Settings s) {
        var problems = new ArrayList<String>();
        if (!PROFILE.equals(s.profile())) problems.add("profile must be " + PROFILE);
        if (!OWNER.equals(s.schema())) problems.add("SCHEDULER_ORACLE_SCHEMA must be " + OWNER);
        if (s.url() == null || !s.url().startsWith("jdbc:oracle:thin:@")) problems.add("SCHEDULER_ORACLE_URL must be an Oracle thin URL");
        else if (s.url().toLowerCase(java.util.Locale.ROOT).contains("sysdba")) problems.add("SYSDBA connections are refused");
        if (s.username() == null || FORBIDDEN_USERS.contains(s.username().toUpperCase(java.util.Locale.ROOT)))
            problems.add("the IT connects only as a dedicated writer, never as an owner, reader or administrator");
        else if (!WRITER.equals(s.username())) problems.add("SCHEDULER_ORACLE_USERNAME must be " + WRITER);
        if (s.password() == null || s.password().isEmpty()) problems.add("SCHEDULER_ORACLE_PASSWORD is missing");
        return problems;
    }

    /** What the writer can see about the target before the first write. */
    record Facts(long dbid, String conName, String sessionUser, String currentSchema, String sessionCode, String mode,
                 String status, OffsetDateTime startsAt, OffsetDateTime endsAt, OffsetDateTime now, List<Long> tasks,
                 List<String> taskStatuses, int executions, int events, int planVersions) {}

    /** Problems with the target; empty means the IT may write into session {@link #SESSION_ID}. */
    static List<String> factProblems(Facts f) {
        var problems = new ArrayList<String>();
        if (f.dbid() != DBID) problems.add("DBID " + f.dbid() + " is not " + DBID);
        if (!CON_NAME.equalsIgnoreCase(f.conName())) problems.add("CON_NAME " + f.conName() + " is not " + CON_NAME);
        if (!WRITER.equals(f.sessionUser())) problems.add("SESSION_USER " + f.sessionUser() + " is not " + WRITER);
        if (f.currentSchema() == null || f.currentSchema().startsWith("HEALTH_CHECK"))
            problems.add("CURRENT_SCHEMA must not be a HEALTH_CHECK owner");
        if (!SESSION_CODE.equals(f.sessionCode())) problems.add("session " + SESSION_ID + " is missing or is not " + SESSION_CODE);
        if (!"LIVE".equals(f.mode()) || !"OPEN".equals(f.status())) problems.add("session " + SESSION_ID + " is not LIVE/OPEN");
        if (f.startsAt() == null || f.endsAt() == null || f.now() == null) {
            problems.add("session window or database clock missing");
        } else {
            if (f.startsAt().plusSeconds(MIN_PAST_SEC + 60).isAfter(f.now()))
                problems.add("session has not started by the database clock; actual times would be in the future");
            if (!f.endsAt().isAfter(f.now())) problems.add("session window has ended by the database clock");
            if (f.startsAt().getNano() != 0) problems.add("session start must be whole seconds");
        }
        var expected = new ArrayList<Long>();
        for (long id = FIRST_TASK; id <= LAST_TASK; id++) expected.add(id);
        if (!expected.equals(f.tasks())) problems.add("session tasks must be exactly " + FIRST_TASK + "-" + LAST_TASK);
        if (f.taskStatuses().stream().anyMatch(s -> !"PENDING".equals(s))) problems.add("every fixture task must be PENDING");
        if (f.executions() != 0 || f.events() != 0 || f.planVersions() != 0)
            problems.add("fixture already used: executions/events/plans must be 0 (no fabricated or leftover history)");
        return problems;
    }

    /**
     * An actual time for the store: whole seconds from the session epoch, {@code back} seconds behind the database
     * clock. It is derived from the clock at the moment of the write, never assumed, and never in the future.
     */
    static int pastOffset(OffsetDateTime epoch, OffsetDateTime dbNow, int back) {
        if (back < MIN_PAST_SEC) throw new IllegalArgumentException("must stay at least " + MIN_PAST_SEC + "s in the past");
        long elapsed = Duration.between(epoch, dbNow).getSeconds() - back;
        if (elapsed < 0) throw new IllegalStateException("the database clock is before the session epoch");
        return Math.toIntExact(elapsed);
    }
}
