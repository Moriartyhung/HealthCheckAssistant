package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.Outcome;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.healthcheckassistant.v2.scheduling.oracle.OraclePlanStoreItGuard.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Continuation of {@link OraclePlanStoreOracleIT} after its first Oracle run (R1, 2026-11-28 22:49), which passed #1-#7
 * and failed #8-#11 because of two IT defects (the failure hook missed the two-argument {@code queryForObject}, and the
 * cases shared a cached revision). This class runs only those four cases, again on 904400503, with the defects fixed:
 * each case reads {@code STATE_REV} from Oracle when it starts and uses its own task.
 *
 * <p>Status: run once (R2, 2026-11-28 23:30 Asia/Taipei, commit {@code 76cbdcf}): #8-#11 all passed. Do not rerun: the
 * R1 history it requires (STATE_REV 5) no longer exists (904400503 is at STATE_REV 12). Closure:
 * {@code docs/v2/integration/v2_1_stage07a_oracle_recipient_migration_acceptance.md}.</p>
 *
 * <p><b>Two switches</b>, both required: {@code -Dhc.planstore.oracle-it=scheduler-oracle-test} and
 * {@code -Dhc.planstore.oracle-it.continue=R1-904400503-711-712}. Writer {@code HC_SCHED_TEST_RW} only. Before any write
 * the exact R1 history is checked (only 711 and 712 completed, lawfully; IT-V1 the only plan; STATE_REV 5); before
 * every write the database clock must be at least {@value OraclePlanStoreItGuard#WRITE_MARGIN_MIN} minutes inside the
 * window, which is never extended. Fail-fast: a case runs only if the previous one passed. No cleanup.
 */
@Tag("oracle-it")
@EnabledIfSystemProperty(named = ENABLE_PROPERTY, matches = PROFILE)
@EnabledIfSystemProperty(named = CONTINUE_PROPERTY, matches = CONTINUE_TOKEN)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OraclePlanStoreContinuationOracleIT {
    private static final String HASH = "e".repeat(64);
    private static final String T = OWNER + ".";
    private static final String INJECTED = "injected failure at SQ_EE.NEXTVAL";

    private Settings settings;
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager transactions;
    private OraclePlanStore store;
    private OffsetDateTime epoch;
    private OffsetDateTime endsAt;
    private final Map<String, List<Object>> untouched = new HashMap<>();
    /** Fail-fast: the last case that passed (R1 passed #1-#7). A case only runs, and writes, if the one before it passed. */
    private int passed = 7;

    private void begin(int order) {
        Assumptions.assumeTrue(passed == order - 1, () -> "#" + (order - 1) + " did not pass: #" + order + " stopped before writing");
    }

    // ---------------------------------------------------------------- pre-flight (no writes)

    @BeforeAll
    void preflight() {
        settings = Settings.from(System::getProperty, System.getenv());
        var problems = continuationSettingsProblems(settings, System.getProperty(CONTINUE_PROPERTY));
        assertTrue(problems.isEmpty(), () -> "continuation refused before connecting: " + problems);
        dataSource = new DriverManagerDataSource(settings.url(), settings.username(), settings.password());
        jdbc = new JdbcTemplate(dataSource);
        transactions = new DataSourceTransactionManager(dataSource);
        var facts = readFacts();
        var history = continuationProblems(facts);
        assertTrue(history.isEmpty(), () -> "continuation refused before writing: " + history);
        epoch = facts.startsAt();
        endsAt = facts.endsAt();
        store = OraclePlanStore.forTestOwner(dataSource, transactions, PROFILE, OWNER);
        for (var session : List.of("904400501", "904400502")) untouched.put(session, sessionRow(session));
    }

    private ContinuationFacts readFacts() {
        var context = jdbc.queryForMap("""
                SELECT TO_NUMBER(SYS_CONTEXT('USERENV', 'CON_DBID')) AS DBID, SYS_CONTEXT('USERENV', 'CON_NAME') AS CON_NAME,
                       SYS_CONTEXT('USERENV', 'SESSION_USER') AS SESSION_USER, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') AS CURRENT_SCHEMA
                FROM DUAL
                """);
        var now = dbNow();
        var session = jdbc.query("SELECT SESSION_CODE, \"MODE\", STATUS, STARTS_AT, ENDS_AT, STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = ?",
                (rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, OffsetDateTime.class),
                        rs.getObject(5, OffsetDateTime.class), rs.getLong(6)}, SESSION_ID);
        var row = session.isEmpty() ? new Object[] {null, null, null, null, null, -1L} : session.get(0);
        var tasks = new HashMap<Long, String>();
        var visits = new HashMap<Long, String>();
        var offerings = new HashMap<Long, Boolean>();
        jdbc.query("""
                SELECT t.TASK_ID, t.STATUS, v.STATUS,
                       (SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_PLAN_SLOT s
                         JOIN HEALTH_CHECK_TEST.HC_PLAN_VERSION pv ON pv.PLAN_VERSION = s.PLAN_VERSION AND pv.STATUS = 'ACTIVE'
                         JOIN HEALTH_CHECK_TEST.HC_OFFERING o ON o.OFFERING_ID = s.OFFERING_ID
                        WHERE s.TASK_ID = t.TASK_ID AND o.RULESET_ID = t.RULESET_ID AND o.EXAM_DEF_ID = t.EXAM_DEF_ID)
                FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM t JOIN HEALTH_CHECK_TEST.HC_VISIT v ON v.VISIT_ID = t.VISIT_ID
                WHERE t.SESSION_ID = ?
                """, rs -> {
            tasks.put(rs.getLong(1), rs.getString(2));
            visits.put(rs.getLong(1), rs.getString(3));
            offerings.put(rs.getLong(1), rs.getInt(4) == 1); // the active slot's offering serves this exam
        }, SESSION_ID);
        var executions = jdbc.query("""
                SELECT x.TASK_ID, x.STATUS, x.SOURCE_KIND, x.ATTEMPT_NO,
                       CASE WHEN x.STARTED_AT < x.ENDED_AT AND x.ENDED_AT <= SYSTIMESTAMP THEN 1 ELSE 0 END,
                       CASE WHEN t.COMPLETED_AT = x.ENDED_AT THEN 1 ELSE 0 END
                FROM HEALTH_CHECK_TEST.HC_EXECUTION x JOIN HEALTH_CHECK_TEST.HC_VISIT_EXAM t ON t.TASK_ID = x.TASK_ID
                WHERE x.SESSION_ID = ?
                """, (rs, n) -> new ExecRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5) == 1,
                rs.getInt(6) == 1), SESSION_ID);
        var events = jdbc.query("""
                SELECT e.TASK_ID, e.EVENT_TYPE, e.SOURCE_KIND, CASE WHEN e.EXECUTION_ID IS NOT NULL THEN 1 ELSE 0 END,
                       CASE WHEN (e.EVENT_TYPE = 'STARTED' AND e.OCCURRED_AT = x.STARTED_AT)
                              OR (e.EVENT_TYPE = 'TASK_COMPLETED' AND e.OCCURRED_AT = x.ENDED_AT) THEN 1 ELSE 0 END,
                       CASE WHEN e.RECORDED_AT >= e.OCCURRED_AT THEN 1 ELSE 0 END
                FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT e JOIN HEALTH_CHECK_TEST.HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID
                LEFT JOIN HEALTH_CHECK_TEST.HC_EXECUTION x ON x.EXECUTION_ID = e.EXECUTION_ID
                WHERE t.SESSION_ID = ?
                """, (rs, n) -> new EventRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4) == 1, rs.getInt(5) == 1,
                rs.getInt(6) == 1), SESSION_ID);
        var plans = jdbc.query("""
                SELECT v.PLAN_VERSION, v.STATUS, v.PARENT_VERSION,
                       (SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_PLAN_SLOT s WHERE s.PLAN_VERSION = v.PLAN_VERSION)
                FROM HEALTH_CHECK_TEST.HC_PLAN_VERSION v WHERE v.SESSION_ID = ? ORDER BY v.PLAN_VERSION
                """, (rs, n) -> new PlanRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4)), SESSION_ID);
        return new ContinuationFacts(((Number) context.get("DBID")).longValue(), (String) context.get("CON_NAME"),
                (String) context.get("SESSION_USER"), (String) context.get("CURRENT_SCHEMA"), (String) row[0], (String) row[1],
                (String) row[2], (OffsetDateTime) row[3], (OffsetDateTime) row[4], now, (Long) row[5], tasks, visits, offerings,
                executions, events, plans);
    }

    // ---------------------------------------------------------------- helpers

    private OffsetDateTime dbNow() { return jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class); }

    /** Every case calls this before writing: the database clock must still be inside the window, with a margin. */
    private void requireWindow() {
        var now = dbNow();
        assertTrue(writeAllowed(now, endsAt), () -> "window closed or closing (" + now + " / " + endsAt + "): nothing written");
    }

    private int past(int back) { return pastOffset(epoch, dbNow(), back); }

    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }

    /** The revision as Oracle has it now (never a value cached from another case). */
    private long rev() { return jdbc.queryForObject("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", Long.class, SESSION_ID); }

    private String taskStatus(long task) { return jdbc.queryForObject("SELECT STATUS FROM " + T + "HC_VISIT_EXAM WHERE TASK_ID = ?", String.class, task); }

    private List<Object> sessionRow(String session) {
        return jdbc.queryForList("SELECT STATE_REV, ROW_VERSION, TO_CHAR(UPDATED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM') AS U FROM "
                        + T + "HC_SESSION WHERE SESSION_ID = ?", session)
                .stream().flatMap(r -> r.values().stream()).map(String::valueOf).map(Object.class::cast).toList();
    }

    /** The active plan and its slots as stored in Oracle. */
    private PlanStore.Plan active() {
        var plan = store.load(SESSION_ID).active();
        assertNotNull(plan, "an active plan is required");
        return plan;
    }

    private PlanStore.Slot slot(String task) {
        return active().slots().stream().filter(s -> s.taskId().equals(task)).findFirst().orElseThrow();
    }

    private PlanStore.Start start(long task, int at, String key) {
        var id = Long.toString(task);
        return new PlanStore.Start(id, slot(id), at, active().version(), key, HASH, "oracle-it-c");
    }

    private PlanStore.Completion completion(long task, int at, String key) {
        var id = Long.toString(task);
        return new PlanStore.Completion(id, slot(id), at, active().version(), key, HASH, "oracle-it-c");
    }

    /** Everything a completion of {@code task} could change, read from Oracle. */
    private List<Object> footprint(long task) {
        var out = new ArrayList<Object>();
        out.addAll(jdbc.queryForList("""
                SELECT STATUS, TO_CHAR(ENDED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM') AS ENDED, ROW_VERSION FROM HEALTH_CHECK_TEST.HC_EXECUTION
                WHERE TASK_ID = ? ORDER BY EXECUTION_ID
                """, task));
        out.add(count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT WHERE TASK_ID = ?", task));
        out.addAll(jdbc.queryForList("""
                SELECT STATUS, TO_CHAR(COMPLETED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM') AS DONE, ROW_VERSION FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM
                WHERE TASK_ID = ?
                """, task));
        out.add(rev());
        out.add(jdbc.queryForObject("SELECT LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = 'HEALTH_CHECK_TEST' AND SEQUENCE_NAME = 'SQ_EE'", Long.class));
        return out.stream().map(String::valueOf).map(Object.class::cast).toList();
    }

    @BeforeEach
    void otherSessionsUntouched() {
        if (untouched.isEmpty()) return;
        for (var session : untouched.keySet()) assertEquals(untouched.get(session), sessionRow(session), session + " must not change");
    }

    // ---------------------------------------------------------------- #8 rollback

    /** Fails exactly at the event id of the completion, after the execution row was closed in the same transaction. */
    private static final class FailAtEventId extends JdbcTemplate {
        final List<String> trace = Collections.synchronizedList(new ArrayList<>());
        FailAtEventId(DriverManagerDataSource ds) { super(ds); }

        private void check(String sql) {
            if (sql.contains("SQ_EE.NEXTVAL")) { trace.add("inject"); throw new IllegalStateException(INJECTED); }
        }

        @Override public <R> R queryForObject(String sql, Class<R> type) { check(sql); return super.queryForObject(sql, type); }

        @Override public <R> R queryForObject(String sql, Class<R> type, Object... args) { check(sql); return super.queryForObject(sql, type, args); }

        @Override public int update(PreparedStatementCreator creator) { int n = super.update(creator); trace.add("update:" + n); return n; }
    }

    @Test @Order(8)
    void aFailureInsideTheTransactionRollsEverythingBack() {
        begin(8);
        assertEquals("PENDING", taskStatus(ROLLBACK_TASK));
        requireWindow();
        assertEquals(Outcome.APPLIED, store.start(SESSION_ID, start(ROLLBACK_TASK, past(4), "itc-s-713"), rev()).outcome());
        var before = footprint(ROLLBACK_TASK);
        assertEquals("IN_PROGRESS", taskStatus(ROLLBACK_TASK));

        var failing = new FailAtEventId(dataSource);
        var broken = new OraclePlanStore(failing, transactions, OracleSchedulingReadRepository.readOnlyTransaction(dataSource),
                OracleSchedulingSchema.HEALTH_CHECK_TEST);
        long revision = rev();
        requireWindow();
        var thrown = assertThrows(IllegalStateException.class,
                () -> broken.complete(SESSION_ID, completion(ROLLBACK_TASK, past(2), "itc-c-713-fail"), revision));
        assertEquals(INJECTED, thrown.getMessage(), "the injected failure, not a business refusal");
        // The execution row was closed (one UPDATE affecting one row) before the failure, inside the same transaction.
        assertEquals(List.of("update:1", "inject"), List.copyOf(failing.trace), "failure happened at the planned point");
        assertEquals(before, footprint(ROLLBACK_TASK), "Oracle shows nothing of the failed completion");
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT WHERE REQUEST_KEY = 'itc-c-713-fail'"));

        requireWindow();
        assertEquals(Outcome.APPLIED, store.complete(SESSION_ID, completion(ROLLBACK_TASK, past(2), "itc-c-713"), rev()).outcome());
        assertEquals("COMPLETED", taskStatus(ROLLBACK_TASK));
        passed = 8;
    }

    // ---------------------------------------------------------------- #9 concurrency

    private record Timed(Outcome outcome, long startNanos, long endNanos) {}

    private List<Timed> race(int threads, java.util.function.IntFunction<Callable<Outcome>> call) throws Exception {
        var ready = new CountDownLatch(threads);
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            var futures = new ArrayList<Future<Timed>>();
            for (int i = 0; i < threads; i++) {
                var body = call.apply(i);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    gate.await();
                    long begin = System.nanoTime();
                    var outcome = body.call();
                    return new Timed(outcome, begin, System.nanoTime());
                }));
            }
            assertTrue(ready.await(30, TimeUnit.SECONDS));
            gate.countDown();
            var out = new ArrayList<Timed>();
            for (var future : futures) out.add(future.get(120, TimeUnit.SECONDS));
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void allOverlapped(List<Timed> runs) {
        long lastStart = runs.stream().mapToLong(Timed::startNanos).max().orElseThrow();
        long firstEnd = runs.stream().mapToLong(Timed::endNanos).min().orElseThrow();
        assertTrue(lastStart < firstEnd, "every writer was in flight at the same time");
    }

    @Test @Order(9)
    void concurrentWritersApplyExactlyOnce() throws Exception {
        begin(9);
        assertEquals("PENDING", taskStatus(RACE_TASK));
        long revision = rev();
        int at = past(4);
        var begin = start(RACE_TASK, at, "unused"); // resolves slot and version once, outside the race
        requireWindow();
        var starts = race(4, i -> () -> store.start(SESSION_ID, new PlanStore.Start(begin.taskId(), begin.slot(), at, begin.planVersion(),
                "itc-s-714-" + i, HASH, "oracle-it-c"), revision).outcome());
        var startOutcomes = starts.stream().map(Timed::outcome).toList();
        assertEquals(1, startOutcomes.stream().filter(Outcome.APPLIED::equals).count(), startOutcomes::toString);
        assertEquals(3, startOutcomes.stream().filter(Outcome.ALREADY_STARTED::equals).count(), startOutcomes::toString);
        allOverlapped(starts);

        long next = rev();
        assertEquals(revision + 1, next, "exactly one start was written");
        int end = past(2);
        var finish = completion(RACE_TASK, end, "unused");
        requireWindow();
        var ends = race(4, i -> () -> store.complete(SESSION_ID, new PlanStore.Completion(finish.taskId(), finish.slot(), end,
                finish.planVersion(), "itc-c-714-" + i, HASH, "oracle-it-c"), next).outcome());
        var endOutcomes = ends.stream().map(Timed::outcome).toList();
        assertEquals(1, endOutcomes.stream().filter(Outcome.APPLIED::equals).count(), endOutcomes::toString);
        assertEquals(3, endOutcomes.stream().filter(Outcome.ALREADY_COMPLETED::equals).count(), endOutcomes::toString);
        allOverlapped(ends);
        assertEquals(next + 1, rev());
        assertEquals(1, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE TASK_ID = ?", RACE_TASK));
        assertEquals(2, count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT WHERE TASK_ID = ?", RACE_TASK));
        passed = 9;
    }

    // ---------------------------------------------------------------- #10 unique indexes

    /** Runs {@code sql} in a transaction that is always rolled back; returns what Oracle raised. */
    private RuntimeException rejected(String sql, Object... args) {
        var template = new TransactionTemplate(transactions);
        return assertThrows(RuntimeException.class, () -> template.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.update(sql, args);
        }));
    }

    private static void uniqueViolation(RuntimeException raised, String index) {
        assertInstanceOf(DuplicateKeyException.class, raised, index);
        var cause = raised.getCause();
        assertInstanceOf(SQLException.class, cause, index);
        assertEquals(1, ((SQLException) cause).getErrorCode(), index + ": ORA-00001");
        assertTrue(cause.getMessage().contains("HEALTH_CHECK_TEST." + index), () -> index + " named by Oracle: " + cause.getMessage());
    }

    @Test @Order(10)
    void theFunctionBasedUniqueIndexesHoldOnOracle() {
        begin(10);
        assertEquals("PENDING", taskStatus(INDEX_TASK));
        assertEquals("COMPLETED", taskStatus(COMPLETED_TASK));
        requireWindow();
        assertEquals(Outcome.APPLIED, store.start(SESSION_ID, start(INDEX_TASK, past(3), "itc-s-715"), rev()).outcome());
        long revision = rev();
        int executions = count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION_ID);
        int plans = count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION_ID);
        var copy = """
                INSERT INTO HEALTH_CHECK_TEST.HC_EXECUTION (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID,
                  OFFERING_ID, ATTEMPT_NO, STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, CREATED_BY)
                SELECT ?, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, OFFERING_ID, ATTEMPT_NO + 1,
                  STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, 'oracle-it-duplicate'
                FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = ? AND STATUS = ?
                """;
        // Copies that differ only in id and attempt: no primary key or (task, attempt) clash, so only the function-based
        // unique index can refuse them. Fixed ids that no row uses, so no sequence is consumed; never committed.
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE EXECUTION_ID IN (904409901, 904409902)"));
        long sqEx = jdbc.queryForObject("SELECT LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = 'HEALTH_CHECK_TEST' AND SEQUENCE_NAME = 'SQ_EX'", Long.class);
        requireWindow();
        uniqueViolation(rejected(copy, 904409901L, INDEX_TASK, "IN_PROGRESS"), "X_EX_ACTIVE");
        uniqueViolation(rejected(copy, 904409902L, COMPLETED_TASK, "COMPLETED"), "X_EX_SUCCESS");
        uniqueViolation(rejected("""
                INSERT INTO HEALTH_CHECK_TEST.HC_PLAN_VERSION (PLAN_VERSION, SESSION_ID, PARENT_VERSION, RUN_ID, SOLVER_STATUS,
                  JAVA_VALIDATION, STATUS, STATE_REV, BASIS_COMPLETED, CONTENT_HASH, CREATED_BY)
                SELECT 'ITC-DUPLICATE-ACTIVE', SESSION_ID, PLAN_VERSION, RUN_ID, SOLVER_STATUS, JAVA_VALIDATION, 'ACTIVE', STATE_REV,
                  BASIS_COMPLETED, CONTENT_HASH, 'oracle-it-duplicate'
                FROM HEALTH_CHECK_TEST.HC_PLAN_VERSION WHERE SESSION_ID = ? AND STATUS = 'ACTIVE'
                """, SESSION_ID), "X_PV_ACTIVE");
        assertEquals(executions, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION_ID), "rolled back");
        assertEquals(plans, count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION_ID), "rolled back");
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE CREATED_BY = 'oracle-it-duplicate'"));
        assertEquals(sqEx, jdbc.queryForObject("SELECT LAST_NUMBER FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = 'HEALTH_CHECK_TEST' AND SEQUENCE_NAME = 'SQ_EX'", Long.class));
        assertEquals(revision, rev());
        assertEquals("IN_PROGRESS", taskStatus(INDEX_TASK), "left open for #11");
        passed = 10;
    }

    // ---------------------------------------------------------------- #11 replan and restart

    private OraclePlanStore restartedStore() {
        var fresh = new DriverManagerDataSource(settings.url(), settings.username(), settings.password());
        return OraclePlanStore.forTestOwner(fresh, new DataSourceTransactionManager(fresh), PROFILE, OWNER);
    }

    @Test @Order(11)
    void aReplanKeepsExecutedSlotsAndARestartRestoresEverything() {
        begin(11);
        var state = store.load(SESSION_ID);
        var v1 = state.active();
        assertNotNull(v1);
        var executed = new java.util.TreeSet<String>();
        state.completed().forEach(d -> executed.add(d.taskId()));
        state.inProgress().forEach(s -> executed.add(s.taskId()));
        assertEquals(List.of("904400711", "904400712", "904400713", "904400714"),
                state.completed().stream().map(PlanStore.Done::taskId).sorted().toList(), "R1 and #8/#9 completions are restored");
        assertEquals(List.of(Long.toString(INDEX_TASK)), state.inProgress().stream().map(PlanStore.Start::taskId).toList(), "#10 left 715 open");
        long revision = rev();

        // Moving an executed slot is refused and writes nothing.
        var moved = new ArrayList<PlanStore.Slot>();
        for (var s : v1.slots())
            moved.add(s.taskId().equals(Long.toString(COMPLETED_TASK)) ? new PlanStore.Slot(s.taskId(), s.offeringId(), s.startSec() + 60, s.endSec() + 60) : s);
        requireWindow();
        assertThrows(IllegalArgumentException.class, () -> store.activate(SESSION_ID,
                new PlanStore.Plan("ITC-MOVES-DONE", v1.version(), "ITC-RUN-X", "FEASIBLE", "PASSED", moved), revision));
        assertEquals(revision, rev());

        int base = past(MIN_PAST_SEC) + 900;
        var slots = new ArrayList<PlanStore.Slot>();
        int i = 0;
        for (var s : v1.slots()) {
            slots.add(executed.contains(s.taskId()) ? s : new PlanStore.Slot(s.taskId(), s.offeringId(), base + i * 700, base + i * 700 + 600));
            i++;
        }
        var v2 = new PlanStore.Plan("ITC-V2", v1.version(), "ITC-RUN-2", "FEASIBLE", "PASSED", slots);
        requireWindow();
        long afterReplan = store.activate(SESSION_ID, v2, revision);
        assertEquals(revision + 1, afterReplan);

        var restarted = restartedStore().load(SESSION_ID);
        assertEquals(afterReplan, restarted.revision());
        var expected = new ArrayList<>(v2.slots());
        expected.sort(java.util.Comparator.comparingInt(PlanStore.Slot::startSec).thenComparing(PlanStore.Slot::taskId));
        assertEquals(new PlanStore.Plan(v2.version(), v2.parentVersion(), v2.runId(), v2.solverStatus(), v2.javaValidation(), expected),
                restarted.active(), "the replan is read back from Oracle");
        for (var d : restarted.completed()) assertEquals(v1.slots().stream().filter(s -> s.taskId().equals(d.taskId())).findFirst().orElseThrow(),
                d.completion().slot(), "completed slot " + d.taskId() + " kept");
        assertEquals(state.completed().stream().map(PlanStore.Done::taskId).sorted().toList(),
                restarted.completed().stream().map(PlanStore.Done::taskId).sorted().toList());
        assertEquals(state.inProgress().stream().map(PlanStore.Start::taskId).sorted().toList(),
                restarted.inProgress().stream().map(PlanStore.Start::taskId).sorted().toList(), "open starts survive the restart");
        assertFalse(restarted.replanPending());

        // Finish the open start under the new version, then restart again.
        {
            assertEquals(1, restarted.inProgress().size());
            var open = restarted.inProgress().get(0);
            requireWindow();
            var end = new PlanStore.Completion(open.taskId(), open.slot(), past(2), v2.version(), "itc-c-" + open.taskId(), HASH, "oracle-it-c");
            assertEquals(Outcome.APPLIED, store.complete(SESSION_ID, end, rev()).outcome());
            var again = restartedStore().load(SESSION_ID);
            assertTrue(again.inProgress().isEmpty());
            assertEquals(restarted.completed().size() + 1, again.completed().size());
            assertTrue(again.replanPending(), "a completion after the plan owes a replan");
        }
        assertEquals(List.of("ACTIVE:ITC-V2", "SUPERSEDED:IT-V1"), jdbc.queryForList(
                "SELECT STATUS || ':' || PLAN_VERSION FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ? ORDER BY 1", String.class, SESSION_ID));
        passed = 11;
    }
}
