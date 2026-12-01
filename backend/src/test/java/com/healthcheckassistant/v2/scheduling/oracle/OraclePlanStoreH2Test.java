package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.Outcome;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStoreContract;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link OraclePlanStore} against an H2 (MODE=Oracle) test double: SQL, owner qualification, transaction boundaries,
 * Stage 06 execution shape and restore refusals. <b>Not</b> an Oracle acceptance; no Oracle schema is touched.
 */
class OraclePlanStoreH2Test extends PlanStoreContract {
    private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:plan-" + UUID.randomUUID() + ";MODE=Oracle;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);

    OraclePlanStoreH2Test() {
        new ResourceDatabasePopulator(new ClassPathResource("plan-store/h2-schema.sql")).execute(dataSource);
    }

    private OraclePlanStore open(JdbcTemplate template) {
        var transactions = new DataSourceTransactionManager(dataSource);
        // Oracle uses Stage 06's SET TRANSACTION READ ONLY; H2 has no such statement, so only the read-only flag is set.
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        return new OraclePlanStore(template, transactions, read, OracleSchedulingSchema.HEALTH_CHECK_TEST);
    }

    @Override protected PlanStore store() { return open(jdbc); }

    @Override protected PlanStore reopen() { return open(jdbc); }

    private int count(String sql) { return jdbc.queryForObject(sql, Integer.class); }

    private String text(String sql) { return jdbc.queryForObject(sql, String.class); }

    private void untouchedProductionOwner() {
        assertEquals(0, count("SELECT STATE_REV FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 1"));
        assertEquals(0, count("SELECT ROW_VERSION FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 1"));
    }

    private PlanStore started() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        assertEquals(Outcome.APPLIED, store.start(SCOPE, start(S101, 70, "s-1", HASH_A), 1).outcome());
        return store;
    }

    // ------------------------------------------------------------- owner

    @Test
    void onlyTheTestOwnerFromTheStage06AllowListIsAccepted() {
        var transactions = new DataSourceTransactionManager(dataSource);
        assertThrows(IllegalArgumentException.class,
                () -> new OraclePlanStore(jdbc, transactions, new TransactionTemplate(transactions), OracleSchedulingSchema.HEALTH_CHECK));
        assertThrows(IllegalArgumentException.class,
                () -> OraclePlanStore.forTestOwner(dataSource, transactions, "scheduler-oracle-production", "HEALTH_CHECK"));
        assertThrows(IllegalArgumentException.class,
                () -> OraclePlanStore.forTestOwner(dataSource, transactions, "scheduler-oracle-test", "HEALTH_CHECK"));
        assertThrows(IllegalArgumentException.class,
                () -> OraclePlanStore.forTestOwner(dataSource, transactions, "scheduler-oracle-test", "health_check_test"));
        assertThrows(IllegalArgumentException.class,
                () -> OraclePlanStore.forTestOwner(dataSource, transactions, "default", "HEALTH_CHECK_TEST"));
        assertNotNull(OraclePlanStore.forTestOwner(dataSource, transactions, "scheduler-oracle-test", "HEALTH_CHECK_TEST"));
    }

    @Test
    void everyWriteStaysInTheTestOwner() {
        var store = started();
        store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2);
        untouchedProductionOwner();
        assertEquals(3, count("SELECT STATE_REV FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 1"));
    }

    // ------------------------------------------------------------- Stage 06 execution shape

    @Test
    void startAndCompletionWriteTheStage06ExecutionShape() {
        var store = started();
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM WHERE TASK_ID = 101"));
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101"));
        assertEquals(Outcome.APPLIED, store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2).outcome());

        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101 AND STATUS = 'COMPLETED'"
                + " AND SOURCE_KIND = 'LIVE' AND OFFERING_ID = 11"));
        // Actual times, not the planned 60/180.
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101"
                + " AND STARTED_AT = TIMESTAMP '2026-11-21 08:01:10+08:00' AND ENDED_AT = TIMESTAMP '2026-11-21 08:03:20+08:00'"));
        assertEquals(1, count("""
                SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT e JOIN HEALTH_CHECK_TEST.HC_EXECUTION x ON x.EXECUTION_ID = e.EXECUTION_ID
                WHERE e.EVENT_TYPE = 'STARTED' AND e.SOURCE_KIND = 'V2' AND e.OCCURRED_AT = x.STARTED_AT AND e.RECORDED_AT >= e.OCCURRED_AT
                """));
        assertEquals(1, count("""
                SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT e JOIN HEALTH_CHECK_TEST.HC_EXECUTION x ON x.EXECUTION_ID = e.EXECUTION_ID
                WHERE e.EVENT_TYPE = 'TASK_COMPLETED' AND e.SOURCE_KIND = 'V2' AND e.OCCURRED_AT = x.ENDED_AT AND e.RECORDED_AT >= e.OCCURRED_AT
                """));
        assertEquals(1, count("""
                SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM t JOIN HEALTH_CHECK_TEST.HC_EXECUTION x ON x.TASK_ID = t.TASK_ID
                WHERE t.TASK_ID = 101 AND t.STATUS = 'COMPLETED' AND t.COMPLETED_AT = x.ENDED_AT
                """));
        assertEquals(2, count("SELECT ROW_VERSION FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM WHERE TASK_ID = 101"));
    }

    @Test
    void timesThatHaveNotHappenedAreRefused() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        int future = 400 * 24 * 3600; // more than a year after the synthetic session start
        assertEquals(Outcome.INVALID_TIME, store.start(SCOPE, start(S101, future, "s-1", HASH_A), 1).outcome());
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION"));
        store.start(SCOPE, start(S101, 70, "s-1", HASH_A), 1);
        assertEquals(Outcome.INVALID_TIME, store.complete(SCOPE, completion(S101, future, "c-1", HASH_A), 2).outcome());
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101"));
    }

    @Test
    void aFailureInsideTheTransactionLeavesNoPartialCompletion() {
        var store = started();
        jdbc.execute("DROP SEQUENCE HEALTH_CHECK_TEST.SQ_EE"); // the event insert fails after the execution update
        assertThrows(RuntimeException.class, () -> store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2));
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101"));
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM WHERE TASK_ID = 101"));
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT"));
        assertEquals(2, count("SELECT STATE_REV FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 1"));
    }

    // ------------------------------------------------------------- concurrency

    private List<Outcome> race(int threads, java.util.function.IntFunction<Callable<Outcome>> call) throws Exception {
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            var futures = new ArrayList<java.util.concurrent.Future<Outcome>>();
            for (int i = 0; i < threads; i++) {
                var body = call.apply(i);
                futures.add(pool.submit(() -> { gate.await(); return body.call(); }));
            }
            gate.countDown();
            var outcomes = new ArrayList<Outcome>();
            for (var future : futures) outcomes.add(future.get(30, TimeUnit.SECONDS));
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentStartsAndCompletionsApplyExactlyOnce() throws Exception {
        store().activate(SCOPE, V1, 0);
        var starts = race(4, i -> () -> reopen().start(SCOPE, start(S101, 70 + i, "s-" + i, HASH_A), 1).outcome());
        assertEquals(1, starts.stream().filter(Outcome.APPLIED::equals).count(), starts::toString);
        assertTrue(starts.stream().allMatch(o -> o == Outcome.APPLIED || o == Outcome.ALREADY_STARTED), starts::toString);
        var ends = race(4, i -> () -> reopen().complete(SCOPE, completion(S101, 200 + i, "c-" + i, HASH_A), 2).outcome());
        assertEquals(1, ends.stream().filter(Outcome.APPLIED::equals).count(), ends::toString);
        assertTrue(ends.stream().allMatch(o -> o == Outcome.APPLIED || o == Outcome.ALREADY_COMPLETED), ends::toString);
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION"));
        assertEquals(2, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT"));
        assertEquals(3, count("SELECT STATE_REV FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 1"));
    }

    @Test
    void aLoadThatOverlapsACommitIsRetriedInsteadOfMixingRevisions() {
        var store = started();
        var fired = new AtomicInteger();
        var slotReads = new AtomicInteger();
        var racing = new JdbcTemplate(dataSource) {
            @Override
            public void query(String sql, RowCallbackHandler handler, Object... args) {
                super.query(sql, handler, args);
                if (sql.contains("HC_PLAN_SLOT s")) {
                    slotReads.incrementAndGet();
                    // Another node completes the task after this reader saw the plan but before it read executions.
                    if (fired.getAndIncrement() == 0) commitElsewhere(() -> store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2));
                }
            }
        };
        var state = open(racing).load(SCOPE);
        assertEquals(2, slotReads.get(), "first read discarded, second read consistent");
        assertEquals(3, state.revision());
        assertEquals(1, state.completed().size());
        assertTrue(state.inProgress().isEmpty());
    }

    /** Runs a write on another thread, so it commits in its own transaction while the reader's is still open. */
    private static void commitElsewhere(Runnable write) {
        var pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(write).get(30, TimeUnit.SECONDS);
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        } finally {
            pool.shutdownNow();
        }
    }

    // ------------------------------------------------------------- restore refusals

    private PlanStore.Refused refusal() {
        return assertThrows(PlanStore.Refused.class, () -> reopen().load(SCOPE));
    }

    @Test
    void aCompletedTaskWithoutExecutionHistoryIsRefused() {
        store().activate(SCOPE, V1, 0);
        // The shape found in the existing synthetic baseline: COMPLETED without Execution/Event rows.
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_VISIT_EXAM SET STATUS = 'COMPLETED', COMPLETED_AT = TIMESTAMP '2026-11-21 08:05:00+08:00' WHERE TASK_ID = 103");
        var refused = refusal();
        assertEquals("DATA_INCOMPLETE", refused.status());
        assertEquals("EXECUTION_HISTORY_MISSING", refused.issue());
    }

    @Test
    void aCompletionWithoutItsStartedEventIsRefused() {
        var store = started();
        store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2);
        jdbc.update("DELETE FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE EVENT_TYPE = 'STARTED'");
        assertEquals("EXECUTION_HISTORY_MISSING", refusal().issue());
    }

    @Test
    void anEventAtADifferentTimeFromItsExecutionIsRefused() {
        var store = started();
        store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2);
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_EXECUTION SET STARTED_AT = TIMESTAMP '2026-11-21 08:01:00+08:00'");
        assertEquals("EXECUTION_HISTORY_MISSING", refusal().issue());
    }

    @Test
    void legacyAndQueuedHistoryIsRefused() {
        var store = started();
        store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2);
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_EXECUTION SET SOURCE_KIND = 'LEGACY_IMPORT'");
        assertEquals("EXECUTION_HISTORY_MISSING", refusal().issue());
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_EXECUTION SET SOURCE_KIND = 'LIVE'");
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_VISIT_EXAM SET STATUS = 'QUEUED' WHERE TASK_ID = 102");
        assertEquals("QUEUED_POLICY_UNRESOLVED", refusal().issue());
    }

    @Test
    void aChangedStoredPlanIsRefused() {
        store().activate(SCOPE, V1, 0);
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_PLAN_SLOT SET START_SEC = 61 WHERE TASK_ID = 101");
        var refused = refusal();
        assertEquals("STALE_SNAPSHOT", refused.status());
        assertEquals("SOURCE_CONTENT_CHANGED", refused.issue());
    }

    @Test
    void aPlanCannotNameAnotherSessionsTaskOrSyntheticIds() {
        var store = store();
        var foreign = new PlanStore.Plan("SYN-X", null, "RUN-X", "OPTIMAL", "PASSED",
                List.of(S101, new PlanStore.Slot("201", "11", 600, 700)));
        assertThrows(IllegalArgumentException.class, () -> store.activate(SCOPE, foreign, 0));
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_PLAN_VERSION"));
        assertEquals(0, count("SELECT STATE_REV FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 1"));
        var synthetic = new PlanStore.Plan("SYN-Y", null, "RUN-Y", "OPTIMAL", "PASSED", List.of(new PlanStore.Slot("T001", "O1", 0, 10)));
        assertThrows(IllegalArgumentException.class, () -> store.activate(SCOPE, synthetic, 0));
        assertThrows(IllegalArgumentException.class, () -> store.load("integrated-demo:SINGLE"));
        untouchedProductionOwner();
    }

    // ------------------------------------------------------------- B-1 / B-2 eligibility (Stage 07A-3)

    private void sessionStatus(String status) {
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_SESSION SET STATUS = ? WHERE SESSION_ID = 1", status);
    }

    private void visitStatus(long visit, String status) {
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_VISIT SET STATUS = ? WHERE VISIT_ID = ?", status, visit);
    }

    private void nothingWrittenForSession1(int revision) {
        assertEquals(revision, count("SELECT STATE_REV FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 1"));
        untouchedProductionOwner();
    }

    private PlanStore.Refused refusedActivation(PlanStore store, PlanStore.Plan plan, long revision) {
        return assertThrows(PlanStore.Refused.class, () -> store.activate(SCOPE, plan, revision));
    }

    @Test
    void anOfferingThatDoesNotServeTheTasksExamIsRefusedAtActivation() {
        var store = store();
        // Task 102 needs exam 6; offering 11 serves exam 5 and offering 13 serves exam 9; offering 99 does not exist.
        for (var offering : List.of("11", "13", "99")) {
            var plan = new PlanStore.Plan("SYN-MIS-" + offering, null, "RUN-M", "OPTIMAL", "PASSED",
                    List.of(S101, new PlanStore.Slot("102", offering, 240, 360), S103));
            var refused = refusedActivation(store, plan, 0);
            assertEquals("INPUT_INVALID", refused.status());
            assertEquals("OFFERING_INPUT_INVALID", refused.issue());
        }
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_PLAN_VERSION"));
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_PLAN_SLOT"));
        nothingWrittenForSession1(0);
        assertEquals(1, store.activate(SCOPE, V1, 0), "the matching plan is accepted");
    }

    @Test
    void draftAndClosedSessionsAcceptNoWrites() {
        for (var status : List.of("DRAFT", "CLOSED")) {
            sessionStatus(status);
            var refused = refusedActivation(store(), V1, 0);
            assertEquals("INPUT_INVALID", refused.status());
            assertEquals("SESSION_NOT_OPEN", refused.issue());
        }
        nothingWrittenForSession1(0);

        sessionStatus("OPEN");
        var store = started();                       // revision 2, task 101 in progress
        for (var status : List.of("DRAFT", "CLOSED")) {
            sessionStatus(status);
            assertEquals(Outcome.SESSION_NOT_OPEN, store.start(SCOPE, start(S102, 250, "s-2", HASH_A), 2).outcome());
            assertEquals(Outcome.SESSION_NOT_OPEN, store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2).outcome());
            // An already written request is still answered as a replay, without writing.
            assertEquals(Outcome.REPLAYED, store.start(SCOPE, start(S101, 70, "s-1", HASH_A), 2).outcome());
        }
        nothingWrittenForSession1(2);
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION"));
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101"));
        sessionStatus("OPEN");
        assertEquals(Outcome.APPLIED, store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2).outcome());
    }

    @Test
    void startNeedsACheckedInVisit() {
        var store = store();
        visitStatus(12, "PLANNED");
        assertEquals(1, store.activate(SCOPE, V1, 0), "a PLANNED visit can be scheduled");
        assertEquals(Outcome.VISIT_NOT_ELIGIBLE, store.start(SCOPE, start(S103, 430, "s-3", HASH_A), 1).outcome());
        for (var status : List.of("FINISHED", "CANCELLED", "ARCHIVED")) {
            visitStatus(12, status);
            assertEquals(Outcome.VISIT_NOT_ELIGIBLE, store.start(SCOPE, start(S103, 430, "s-3", HASH_A), 1).outcome());
        }
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION"));
        nothingWrittenForSession1(1);
        visitStatus(12, "CHECKED_IN");
        assertEquals(Outcome.APPLIED, store.start(SCOPE, start(S103, 430, "s-3", HASH_A), 1).outcome());
    }

    @Test
    void completionNeedsTheVisitStillCheckedIn() {
        var store = started();
        visitStatus(11, "CANCELLED");
        assertEquals(Outcome.VISIT_NOT_ELIGIBLE, store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2).outcome());
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101"));
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT"));
        nothingWrittenForSession1(2);
    }

    @Test
    void completionNeedsItsStartedEventAtTheExecutionStart() {
        var store = started();
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_EXEC_EVENT SET OCCURRED_AT = TIMESTAMP '2026-11-21 08:01:05+08:00' WHERE EVENT_TYPE = 'STARTED'");
        assertEquals(Outcome.NOT_STARTED, store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2).outcome());
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_EXEC_EVENT SET OCCURRED_AT = TIMESTAMP '2026-11-21 08:01:10+08:00' WHERE EVENT_TYPE = 'STARTED'");
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_EXEC_EVENT SET SOURCE_KIND = 'LEGACY_WS2', EXECUTION_ID = NULL, EVENT_TYPE = 'TASK_COMPLETED' WHERE EVENT_TYPE = 'STARTED'");
        assertEquals(Outcome.NOT_STARTED, store.complete(SCOPE, completion(S101, 200, "c-2", HASH_A), 2).outcome());
        assertEquals("IN_PROGRESS", text("SELECT STATUS FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101"));
        nothingWrittenForSession1(2);
    }

    @Test
    void pendingWorkOfAnEndedVisitCannotBeScheduledButExecutedWorkKeepsItsSlot() {
        var store = started();
        store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2);
        store.start(SCOPE, start(S102, 250, "s-2", HASH_A), 3);
        store.complete(SCOPE, completion(S102, 380, "c-2", HASH_A), 4);
        visitStatus(11, "FINISHED");                  // both tasks of visit 11 are executed
        visitStatus(12, "CANCELLED");                 // task 103 is still pending
        var v2 = new PlanStore.Plan("SYN-V2", "SYN-V1", "RUN-2", "FEASIBLE", "PASSED", List.of(S101, S102, S103));
        var refused = refusedActivation(store, v2, 5);
        assertEquals("VISIT_NOT_ELIGIBLE", refused.issue());
        nothingWrittenForSession1(5);
        visitStatus(12, "PLANNED");
        assertEquals(6, store.activate(SCOPE, v2, 5), "executed slots of a FINISHED visit do not block the replan");
    }
}
