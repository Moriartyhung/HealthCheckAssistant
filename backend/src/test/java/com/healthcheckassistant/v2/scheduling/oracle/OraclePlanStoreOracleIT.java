package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.Outcome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static com.healthcheckassistant.v2.scheduling.oracle.OraclePlanStoreItGuard.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Oracle development-environment integration of {@link OraclePlanStore} on the synthetic session {@code 904400503}.
 *
 * <p>Status: run once (R1, 2026-11-28 22:49 Asia/Taipei, commit {@code 60d4a8f}): #1-#7 passed, #8-#11 failed because of
 * two defects in this IT, not in {@link OraclePlanStore}; the failures are kept as recorded. #8-#11 were then run by
 * {@link OraclePlanStoreContinuationOracleIT} (R2) and passed, so the 11 cases passed cumulatively, not 11/11 in one run.
 * Do not rerun: 904400503 has been written (STATE_REV 12). This is not the Stage 07A formal acceptance, which still needs
 * an independent instance or PDB. Closure: {@code docs/v2/integration/v2_1_stage07a_oracle_recipient_migration_acceptance.md}.</p>
 *
 * <p>Disabled unless {@code -Dhc.planstore.oracle-it=scheduler-oracle-test}; the name ends in {@code IT}, so the normal
 * {@code mvn test} never selects it either. It connects only as the dedicated writer {@code HC_SCHED_TEST_RW} through
 * {@code SCHEDULER_ORACLE_*}, refuses SYSDBA and owners, and writes nothing unless {@link OraclePlanStoreItGuard} finds
 * the expected database, the unused OPEN synthetic session and an already started session window. Every actual time is
 * taken from the database clock at the moment of the write; no execution history is invented. The IT is one-shot: it
 * consumes the nine PENDING fixture tasks and leaves the history it wrote for inspection (no cleanup, no restore).
 *
 * <p>Prerequisites (each needs its own authorisation, see the Stage 07A design §12): V2100_001 applied to
 * {@code HEALTH_CHECK_TEST}, the writer and its grants, the 904400503 fixture, and a baseline export taken after them.
 */
@Tag("oracle-it")
@EnabledIfSystemProperty(named = ENABLE_PROPERTY, matches = PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OraclePlanStoreOracleIT {
    private static final String HASH = "c".repeat(64);
    private static final String OTHER_HASH = "d".repeat(64);
    private static final String T = OWNER + ".";

    private Settings settings;
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager transactions;
    private OraclePlanStore store;
    private OffsetDateTime epoch;
    private final Map<String, List<Number>> untouched = new LinkedHashMap<>();
    private final Map<String, String> offeringByTask = new LinkedHashMap<>();
    private final Map<String, String> wrongOfferingByTask = new LinkedHashMap<>();
    private final Map<String, String> visitStatusByTask = new LinkedHashMap<>();
    private PlanStore.Plan v1;
    private long revision;

    // ---------------------------------------------------------------- pre-flight (no writes)

    @BeforeAll
    void preflight() {
        settings = Settings.from(System::getProperty, System.getenv());
        var problems = settingsProblems(settings);
        assertTrue(problems.isEmpty(), () -> "Oracle IT refused before connecting: " + problems);
        dataSource = new DriverManagerDataSource(settings.url(), settings.username(), settings.password());
        jdbc = new JdbcTemplate(dataSource);
        transactions = new DataSourceTransactionManager(dataSource);
        var facts = readFacts();
        var targetProblems = factProblems(facts);
        assertTrue(targetProblems.isEmpty(), () -> "Oracle IT refused before writing: " + targetProblems);
        epoch = facts.startsAt();
        store = OraclePlanStore.forTestOwner(dataSource, transactions, PROFILE, OWNER);
        for (var session : List.of("904400501", "904400502", SESSION_ID))
            untouched.put(session, jdbc.queryForList("SELECT STATE_REV, ROW_VERSION FROM " + T + "HC_SESSION WHERE SESSION_ID = ?",
                    session).stream().flatMap(row -> row.values().stream()).map(Number.class::cast).toList());
        jdbc.query("""
                SELECT t.TASK_ID, v.STATUS,
                       (SELECT MIN(o.OFFERING_ID) FROM HEALTH_CHECK_TEST.HC_OFFERING o
                         WHERE o.RULESET_ID = t.RULESET_ID AND o.EXAM_DEF_ID = t.EXAM_DEF_ID),
                       (SELECT MIN(o.OFFERING_ID) FROM HEALTH_CHECK_TEST.HC_OFFERING o
                         WHERE o.RULESET_ID = t.RULESET_ID AND o.EXAM_DEF_ID <> t.EXAM_DEF_ID)
                FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM t JOIN HEALTH_CHECK_TEST.HC_VISIT v ON v.VISIT_ID = t.VISIT_ID
                WHERE t.SESSION_ID = ? ORDER BY t.TASK_ID
                """, rs -> {
            var task = rs.getBigDecimal(1).toPlainString();
            visitStatusByTask.put(task, rs.getString(2));
            offeringByTask.put(task, rs.getBigDecimal(3) == null ? null : rs.getBigDecimal(3).toPlainString());
            wrongOfferingByTask.put(task, rs.getBigDecimal(4) == null ? null : rs.getBigDecimal(4).toPlainString());
        }, SESSION_ID);
        assertFalse(offeringByTask.containsValue(null), "every fixture task needs an offering for its exam");
        assertEquals(List.of("CHECKED_IN", "CHECKED_IN", "CHECKED_IN", "CHECKED_IN", "CHECKED_IN", "CHECKED_IN",
                "PLANNED", "PLANNED", "PLANNED"), new ArrayList<>(visitStatusByTask.values()), "fixture visit shape");
    }

    private Facts readFacts() {
        var context = jdbc.queryForMap("""
                SELECT TO_NUMBER(SYS_CONTEXT('USERENV', 'CON_DBID')) AS DBID, SYS_CONTEXT('USERENV', 'CON_NAME') AS CON_NAME,
                       SYS_CONTEXT('USERENV', 'SESSION_USER') AS SESSION_USER, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') AS CURRENT_SCHEMA
                FROM DUAL
                """);
        var now = dbNow();
        var session = jdbc.query("SELECT SESSION_CODE, \"MODE\", STATUS, STARTS_AT, ENDS_AT FROM " + T + "HC_SESSION WHERE SESSION_ID = ?",
                (rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class), rs.getObject(5, OffsetDateTime.class)}, SESSION_ID);
        var row = session.isEmpty() ? new Object[5] : session.get(0);
        var tasks = new ArrayList<Long>();
        var statuses = new ArrayList<String>();
        jdbc.query("SELECT TASK_ID, STATUS FROM " + T + "HC_VISIT_EXAM WHERE SESSION_ID = ? ORDER BY TASK_ID", rs -> {
            tasks.add(rs.getLong(1));
            statuses.add(rs.getString(2));
        }, SESSION_ID);
        int executions = count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION_ID);
        int events = count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT e JOIN " + T + "HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID"
                + " WHERE t.SESSION_ID = ?", SESSION_ID);
        int plans = count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION_ID);
        return new Facts(((Number) context.get("DBID")).longValue(), (String) context.get("CON_NAME"),
                (String) context.get("SESSION_USER"), (String) context.get("CURRENT_SCHEMA"), (String) row[0], (String) row[1],
                (String) row[2], (OffsetDateTime) row[3], (OffsetDateTime) row[4], now, tasks, statuses, executions, events, plans);
    }

    // ---------------------------------------------------------------- helpers

    private OffsetDateTime dbNow() { return jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class); }

    /** Seconds from the session epoch, {@code back} seconds behind the database clock right now. */
    private int past(int back) { return pastOffset(epoch, dbNow(), back); }

    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }

    private String task(int index) { return Long.toString(FIRST_TASK + index); }

    private PlanStore.Slot slot(String task) {
        var at = v1 == null ? 0 : v1.slots().stream().filter(s -> s.taskId().equals(task)).findFirst().orElseThrow().startSec();
        return new PlanStore.Slot(task, offeringByTask.get(task), at, at + 600);
    }

    private PlanStore.Start start(String task, int at, String key, String hash) {
        return new PlanStore.Start(task, slot(task), at, v1.version(), key, hash, "oracle-it");
    }

    private PlanStore.Completion completion(String task, int at, String key, String hash) {
        return new PlanStore.Completion(task, slot(task), at, v1.version(), key, hash, "oracle-it");
    }

    private void unchanged(String session) {
        var now = jdbc.queryForList("SELECT STATE_REV, ROW_VERSION FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", session)
                .stream().flatMap(row -> row.values().stream()).map(Number.class::cast).toList();
        assertEquals(untouched.get(session).toString(), now.toString(), "session " + session + " must not change");
    }

    /** A second store on its own connection pool and transaction manager: what a restarted application would build. */
    private OraclePlanStore restartedStore() {
        var fresh = new DriverManagerDataSource(settings.url(), settings.username(), settings.password());
        return OraclePlanStore.forTestOwner(fresh, new DataSourceTransactionManager(fresh), PROFILE, OWNER);
    }

    private int stateRev() { return count("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", SESSION_ID); }

    // ---------------------------------------------------------------- cases

    @Test @Order(1)
    void existingSessionsAreRefusedAndNeverWritten() {
        assertEquals("EXECUTION_HISTORY_MISSING", assertThrows(PlanStore.Refused.class, () -> store.load("904400501")).issue());
        assertEquals("SESSION_WINDOW_MISSING", assertThrows(PlanStore.Refused.class, () -> store.load("904400502")).issue());
        var draft = new PlanStore.Plan("IT-502", null, "IT-RUN", "OPTIMAL", "PASSED", List.of());
        assertEquals("SESSION_NOT_OPEN", assertThrows(PlanStore.Refused.class,
                () -> store.activate("904400502", draft, untouched.get("904400502").get(0).longValue())).issue(), "DRAFT session");
        var probe = new PlanStore.Start(task(0), new PlanStore.Slot(task(0), offeringByTask.get(task(0)), 0, 600), 0, "IT-502",
                "it-draft-probe", HASH, "oracle-it");
        assertEquals(Outcome.SESSION_NOT_OPEN, store.start("904400502", probe, 0).outcome());
        unchanged("904400501");
        unchanged("904400502");
    }

    @Test @Order(2)
    void anOfferingForAnotherExamIsRefusedBeforeAnythingIsWritten() {
        var mismatched = new ArrayList<PlanStore.Slot>();
        for (int i = 0; i < 9; i++) {
            var task = task(i);
            mismatched.add(new PlanStore.Slot(task, i == 1 ? wrongOfferingByTask.get(task) : offeringByTask.get(task), i * 700, i * 700 + 600));
        }
        var plan = new PlanStore.Plan("IT-MISMATCH", null, "IT-RUN-0", "OPTIMAL", "PASSED", mismatched);
        var refused = assertThrows(PlanStore.Refused.class, () -> store.activate(SESSION_ID, plan, 0));
        assertEquals("INPUT_INVALID", refused.status());
        assertEquals("OFFERING_INPUT_INVALID", refused.issue());
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION_ID));
        unchanged(SESSION_ID);
    }

    @Test @Order(3)
    void theFirstPlanIsActivatedAndSurvivesARestart() {
        int base = past(MIN_PAST_SEC);
        var slots = new ArrayList<PlanStore.Slot>();
        for (int i = 0; i < 9; i++) slots.add(new PlanStore.Slot(task(i), offeringByTask.get(task(i)), base + i * 700, base + i * 700 + 600));
        v1 = new PlanStore.Plan("IT-V1", null, "IT-RUN-1", "OPTIMAL", "PASSED", slots);
        revision = store.activate(SESSION_ID, v1, untouched.get(SESSION_ID).get(0).longValue());
        var reopened = restartedStore().load(SESSION_ID);
        assertEquals(v1, reopened.active());
        assertEquals(revision, reopened.revision());
    }

    @Test @Order(4)
    void aVisitThatIsNotCheckedInCannotStart() {
        assertEquals(Outcome.VISIT_NOT_ELIGIBLE, store.start(SESSION_ID, start(task(6), past(3), "it-s-717", HASH), revision).outcome());
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE TASK_ID = ?", task(6)));
        assertEquals(revision, stateRev());
    }

    @Test @Order(5)
    void anActualTimeAfterTheDatabaseClockIsRefused() {
        int future = past(MIN_PAST_SEC) + 3600;
        assertEquals(Outcome.INVALID_TIME, store.start(SESSION_ID, start(task(0), future, "it-s-711-future", HASH), revision).outcome());
        assertEquals(revision, stateRev());
    }

    @Test @Order(6)
    void startAndCompletionAreIdempotentAndWriteTheStage06Shape() {
        var begin = start(task(0), past(3), "it-s-711", HASH);
        assertEquals(Outcome.APPLIED, store.start(SESSION_ID, begin, revision).outcome());
        revision++;
        assertEquals(new PlanStore.Result(Outcome.REPLAYED, revision), store.start(SESSION_ID, begin, revision - 1));
        assertEquals(Outcome.KEY_REUSED, store.start(SESSION_ID, start(task(0), begin.startedSec(), "it-s-711", OTHER_HASH), revision).outcome());
        assertEquals(Outcome.ALREADY_STARTED, store.start(SESSION_ID, start(task(0), past(3), "it-s-711-b", HASH), revision).outcome());
        assertEquals(Outcome.KEY_REUSED, store.complete(SESSION_ID, completion(task(0), past(2), "it-s-711", HASH), revision).outcome());
        var end = completion(task(0), past(2), "it-c-711", HASH);
        assertEquals(Outcome.APPLIED, store.complete(SESSION_ID, end, revision).outcome());
        revision++;
        assertEquals(new PlanStore.Result(Outcome.REPLAYED, revision), store.complete(SESSION_ID, end, revision - 1));
        assertEquals(Outcome.ALREADY_COMPLETED, store.complete(SESSION_ID, completion(task(0), past(2), "it-c-711-b", HASH), revision).outcome());
        assertEquals(Outcome.ALREADY_COMPLETED, store.start(SESSION_ID, start(task(0), past(2), "it-s-711-c", HASH), revision).outcome());
        assertEquals(1, count("""
                SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION x JOIN HEALTH_CHECK_TEST.HC_VISIT_EXAM t ON t.TASK_ID = x.TASK_ID
                WHERE x.TASK_ID = ? AND x.STATUS = 'COMPLETED' AND x.SOURCE_KIND = 'LIVE' AND t.STATUS = 'COMPLETED'
                  AND t.COMPLETED_AT = x.ENDED_AT AND x.STARTED_AT < x.ENDED_AT AND x.ENDED_AT <= SYSTIMESTAMP
                """, task(0)));
        assertEquals(2, count("""
                SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT e JOIN HEALTH_CHECK_TEST.HC_EXECUTION x ON x.EXECUTION_ID = e.EXECUTION_ID
                WHERE x.TASK_ID = ? AND e.SOURCE_KIND = 'V2' AND e.RECORDED_AT >= e.OCCURRED_AT
                  AND ((e.EVENT_TYPE = 'STARTED' AND e.OCCURRED_AT = x.STARTED_AT)
                    OR (e.EVENT_TYPE = 'TASK_COMPLETED' AND e.OCCURRED_AT = x.ENDED_AT))
                """, task(0)));
        assertEquals(revision, stateRev());
    }

    @Test @Order(7)
    void staleRevisionsAndVersionsChangeNothing() {
        assertEquals(Outcome.STALE_PLAN, store.start(SESSION_ID, start(task(1), past(3), "it-s-712-stale", HASH), revision - 1).outcome());
        var otherVersion = new PlanStore.Start(task(1), slot(task(1)), past(3), "IT-OLD", "it-s-712-old", HASH, "oracle-it");
        assertEquals(Outcome.STALE_PLAN, store.start(SESSION_ID, otherVersion, revision).outcome());
        var orphan = new PlanStore.Plan("IT-ORPHAN", "IT-OTHER", "IT-RUN-X", "FEASIBLE", "PASSED", v1.slots());
        assertThrows(PlanStore.Stale.class, () -> store.activate(SESSION_ID, orphan, revision));
        assertThrows(PlanStore.Stale.class, () -> store.activate(SESSION_ID, v1, revision - 1));
        assertEquals(revision, stateRev());
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE TASK_ID = ?", task(1)));
    }

    @Test @Order(8)
    void aFailureInsideTheTransactionRollsEverythingBack() {
        assertEquals(Outcome.APPLIED, store.start(SESSION_ID, start(task(1), past(3), "it-s-712", HASH), revision).outcome());
        revision++;
        var failing = new JdbcTemplate(dataSource) {
            @Override
            public <R> R queryForObject(String sql, Class<R> type, Object... args) {
                // The completion's event id is drawn after the execution row was closed in the same transaction.
                if (sql.contains("SQ_EE.NEXTVAL")) throw new IllegalStateException("injected failure");
                return super.queryForObject(sql, type, args);
            }
        };
        var broken = new OraclePlanStore(failing, transactions, OracleSchedulingReadRepository.readOnlyTransaction(dataSource),
                OracleSchedulingSchema.HEALTH_CHECK_TEST);
        assertThrows(IllegalStateException.class, () -> broken.complete(SESSION_ID, completion(task(1), past(2), "it-c-712", HASH), revision));
        assertEquals(1, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE TASK_ID = ? AND STATUS = 'IN_PROGRESS' AND ENDED_AT IS NULL", task(1)));
        assertEquals(1, count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT WHERE TASK_ID = ?", task(1)));
        assertEquals(1, count("SELECT COUNT(*) FROM " + T + "HC_VISIT_EXAM WHERE TASK_ID = ? AND STATUS = 'IN_PROGRESS'", task(1)));
        assertEquals(revision, stateRev());
        assertEquals(Outcome.APPLIED, store.complete(SESSION_ID, completion(task(1), past(2), "it-c-712", HASH), revision).outcome());
        revision++;
    }

    private List<Outcome> race(int threads, IntFunction<Callable<Outcome>> call) throws Exception {
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            var futures = new ArrayList<Future<Outcome>>();
            for (int i = 0; i < threads; i++) {
                var body = call.apply(i);
                futures.add(pool.submit(() -> { gate.await(); return body.call(); }));
            }
            gate.countDown();
            var outcomes = new ArrayList<Outcome>();
            for (var future : futures) outcomes.add(future.get(60, TimeUnit.SECONDS));
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test @Order(9)
    void concurrentWritersApplyExactlyOnce() throws Exception {
        int at = past(4);
        var starts = race(4, i -> () -> store.start(SESSION_ID, start(task(3), at, "it-s-714-" + i, HASH), revision).outcome());
        assertEquals(1, starts.stream().filter(Outcome.APPLIED::equals).count(), starts::toString);
        assertTrue(starts.stream().allMatch(o -> o == Outcome.APPLIED || o == Outcome.ALREADY_STARTED), starts::toString);
        revision++;
        int end = past(2);
        var ends = race(4, i -> () -> store.complete(SESSION_ID, completion(task(3), end, "it-c-714-" + i, HASH), revision).outcome());
        assertEquals(1, ends.stream().filter(Outcome.APPLIED::equals).count(), ends::toString);
        assertTrue(ends.stream().allMatch(o -> o == Outcome.APPLIED || o == Outcome.ALREADY_COMPLETED), ends::toString);
        revision++;
        assertEquals(1, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE TASK_ID = ?", task(3)));
        assertEquals(2, count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT WHERE TASK_ID = ?", task(3)));
        assertEquals(revision, stateRev());
    }

    /** Runs {@code sql} in a transaction that is always rolled back; returns what Oracle raised. */
    private RuntimeException rejected(String sql, Object... args) {
        var template = new TransactionTemplate(transactions);
        return assertThrows(RuntimeException.class, () -> template.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.update(sql, args);
        }));
    }

    @Test @Order(10)
    void theFunctionBasedUniqueIndexesHoldOnOracle() {
        assertEquals(Outcome.APPLIED, store.start(SESSION_ID, start(task(4), past(3), "it-s-715", HASH), revision).outcome());
        revision++;
        int executions = count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION_ID);
        int plans = count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION_ID);
        // Copies of existing rows that differ only in id / attempt: only the unique index can refuse them. Never committed.
        var copy = """
                INSERT INTO HEALTH_CHECK_TEST.HC_EXECUTION (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID,
                  OFFERING_ID, ATTEMPT_NO, STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, CREATED_BY)
                SELECT HEALTH_CHECK_TEST.SQ_EX.NEXTVAL, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, OFFERING_ID, 99,
                  STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, 'oracle-it-duplicate'
                FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = ? AND STATUS = ?
                """;
        assertInstanceOf(DuplicateKeyException.class, rejected(copy, task(4), "IN_PROGRESS"), "X_EX_ACTIVE");
        assertInstanceOf(DuplicateKeyException.class, rejected(copy, task(3), "COMPLETED"), "X_EX_SUCCESS");
        assertInstanceOf(DuplicateKeyException.class, rejected("""
                INSERT INTO HEALTH_CHECK_TEST.HC_PLAN_VERSION (PLAN_VERSION, SESSION_ID, PARENT_VERSION, RUN_ID, SOLVER_STATUS,
                  JAVA_VALIDATION, STATUS, STATE_REV, BASIS_COMPLETED, CONTENT_HASH, CREATED_BY)
                SELECT 'IT-DUPLICATE-ACTIVE', SESSION_ID, PLAN_VERSION, RUN_ID, SOLVER_STATUS, JAVA_VALIDATION, 'ACTIVE', STATE_REV,
                  BASIS_COMPLETED, CONTENT_HASH, 'oracle-it-duplicate'
                FROM HEALTH_CHECK_TEST.HC_PLAN_VERSION WHERE SESSION_ID = ? AND STATUS = 'ACTIVE'
                """, SESSION_ID), "X_PV_ACTIVE");
        assertEquals(executions, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION_ID));
        assertEquals(plans, count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION_ID));
        assertEquals(revision, stateRev());
    }

    @Test @Order(11)
    void aReplanKeepsExecutedSlotsAndARestartRestoresEverything() {
        assertEquals(Outcome.APPLIED, store.complete(SESSION_ID, completion(task(4), past(2), "it-c-715", HASH), revision).outcome());
        revision++;
        int base = past(MIN_PAST_SEC) + 900;
        var slots = new ArrayList<PlanStore.Slot>();
        for (int i = 0; i < 9; i++) {
            var task = task(i);
            boolean executed = i == 0 || i == 1 || i == 3 || i == 4;
            slots.add(executed ? slot(task) : new PlanStore.Slot(task, offeringByTask.get(task), base + i * 700, base + i * 700 + 600));
        }
        var v2 = new PlanStore.Plan("IT-V2", v1.version(), "IT-RUN-2", "FEASIBLE", "PASSED", slots);
        revision = store.activate(SESSION_ID, v2, revision);

        var restarted = restartedStore().load(SESSION_ID);
        assertEquals(revision, restarted.revision());
        assertEquals(v2, restarted.active());
        assertEquals(List.of(task(0), task(1), task(3), task(4)).stream().sorted().toList(),
                restarted.completed().stream().map(PlanStore.Done::taskId).sorted().toList());
        assertTrue(restarted.inProgress().isEmpty());
        assertFalse(restarted.replanPending());
        assertEquals(List.of(new BigDecimal(4), new BigDecimal(8)), jdbc.queryForList(
                "SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ? UNION ALL SELECT COUNT(*) FROM " + T
                        + "HC_EXEC_EVENT e JOIN " + T + "HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID WHERE t.SESSION_ID = ?",
                BigDecimal.class, SESSION_ID, SESSION_ID));
        unchanged("904400501");
        unchanged("904400502");
    }
}
