package com.healthcheckassistant.v2.scheduling.persistence;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.CompletionOutcome;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link JdbcPlanStore} against an H2 (MODE=Oracle) test double. This checks the SQL, transaction boundaries and
 * idempotency rules only; it is <b>not</b> an Oracle acceptance and does not touch any Oracle schema.
 */
class JdbcPlanStoreH2Test extends PlanStoreContract {
    private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:plan-" + UUID.randomUUID() + ";MODE=Oracle;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);

    JdbcPlanStoreH2Test() {
        new ResourceDatabasePopulator(new ClassPathResource("plan-store/h2-schema.sql")).execute(dataSource);
    }

    @Override PlanStore store() { return reopen(); }

    @Override PlanStore reopen() { return new JdbcPlanStore(jdbc, new DataSourceTransactionManager(dataSource)); }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    @Test
    void aCompletionWritesExecutionEventTaskAndRevisionTogether() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        store.complete(SCOPE, completion(S101, "code-1", HASH_A), 1);
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_EXECUTION WHERE TASK_ID = 101 AND STATUS = 'COMPLETED'"));
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_EXEC_EVENT WHERE TASK_ID = 101 AND EVENT_TYPE = 'TASK_COMPLETED'"
                + " AND SOURCE_KIND = 'V2' AND REQUEST_KEY = 'code-1'"));
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT STATUS FROM HEALTH_CHECK.HC_VISIT_EXAM WHERE TASK_ID = 101", String.class));
        assertEquals(1, count("SELECT ROW_VERSION FROM HEALTH_CHECK.HC_VISIT_EXAM WHERE TASK_ID = 101"));
        assertEquals(2, count("SELECT STATE_REV FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 1"));
        assertEquals(0, count("SELECT STATE_REV FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 2"), "other session untouched");
        // Replays never add rows.
        store.complete(SCOPE, completion(S101, "code-1", HASH_A), 2);
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_EXECUTION"));
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_EXEC_EVENT"));
    }

    @Test
    void aFailureInsideTheTransactionLeavesNoPartialCompletion() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        jdbc.execute("DROP SEQUENCE HEALTH_CHECK.SQ_EE"); // the event insert fails after the execution insert
        assertThrows(RuntimeException.class, () -> store.complete(SCOPE, completion(S101, "code-1", HASH_A), 1));
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_EXECUTION"));
        assertEquals("PENDING", jdbc.queryForObject("SELECT STATUS FROM HEALTH_CHECK.HC_VISIT_EXAM WHERE TASK_ID = 101", String.class));
        assertEquals(1, count("SELECT STATE_REV FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 1"));
    }

    @Test
    void concurrentCompletionsOfOneTaskApplyExactlyOnce() throws Exception {
        store().activate(SCOPE, V1, 0);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        try {
            var calls = new ArrayList<Callable<CompletionOutcome>>();
            for (int i = 0; i < 4; i++) {
                String key = "code-" + i;
                calls.add(() -> {
                    start.await();
                    return reopen().complete(SCOPE, completion(S101, key, HASH_A), 1).outcome();
                });
            }
            var futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            var outcomes = new ArrayList<CompletionOutcome>();
            for (var future : futures) outcomes.add(future.get(30, TimeUnit.SECONDS));
            assertEquals(1, outcomes.stream().filter(CompletionOutcome.APPLIED::equals).count(), outcomes::toString);
            assertTrue(outcomes.stream().allMatch(outcome -> outcome == CompletionOutcome.APPLIED
                    || outcome == CompletionOutcome.ALREADY_COMPLETED), outcomes::toString);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_EXECUTION"));
        assertEquals(2, count("SELECT STATE_REV FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 1"));
    }

    @Test
    void anOpenExecutionIsClosedInsteadOfDuplicated() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        jdbc.update("""
                INSERT INTO HEALTH_CHECK.HC_EXECUTION (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID,
                  ATTEMPT_NO, STATUS, QUEUED_AT, SOURCE_KIND, CREATED_BY) VALUES (900, 101, 11, 1, 1, 5, 1, 'QUEUED',
                  TIMESTAMP '2026-11-21 08:00:30+08:00', 'LIVE', 'seed')
                """);
        jdbc.update("UPDATE HEALTH_CHECK.HC_VISIT_EXAM SET STATUS = 'QUEUED' WHERE TASK_ID = 101");
        assertEquals(CompletionOutcome.APPLIED, store.complete(SCOPE, completion(S101, "code-1", HASH_A), 1).outcome());
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_EXECUTION"));
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT STATUS FROM HEALTH_CHECK.HC_EXECUTION WHERE EXECUTION_ID = 900", String.class));
        assertEquals(1, store.load(SCOPE).completions().size());
    }

    @Test
    void aPlanCannotNameAnotherSessionsTask() {
        var store = store();
        var foreign = new PlanStore.Plan("SYN-X", null, "RUN-X", "OPTIMAL", "PASSED",
                List.of(S101, new PlanStore.Slot("201", "11", 600, 700)));
        assertThrows(IllegalArgumentException.class, () -> store.activate(SCOPE, foreign, 0));
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_PLAN_VERSION"));
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK.HC_PLAN_SLOT"));
        assertEquals(0, count("SELECT STATE_REV FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 1"));
        assertEquals(CompletionOutcome.NOT_IN_PLAN, completeForeign(store));
    }

    private CompletionOutcome completeForeign(PlanStore store) {
        store.activate(SCOPE, V1, 0);
        var slot = new PlanStore.Slot("201", "11", 60, 180);
        return store.complete(SCOPE, new PlanStore.Completion("201", slot, 180, "SYN-V1", "k", HASH_A, "staff-01"), 1).outcome();
    }

    @Test
    void syntheticIdentifiersAndLegacyCompletionsAreRefused() {
        var store = store();
        var synthetic = new PlanStore.Plan("SYN-X", null, "RUN-X", "OPTIMAL", "PASSED", List.of(new PlanStore.Slot("T001", "O1", 0, 10)));
        assertThrows(IllegalArgumentException.class, () -> store.activate(SCOPE, synthetic, 0));
        assertThrows(IllegalArgumentException.class, () -> store.load("integrated-demo:SINGLE"));
        // A task completed by another path has no occupancy to restore: loading fails closed.
        jdbc.update("UPDATE HEALTH_CHECK.HC_VISIT_EXAM SET STATUS = 'COMPLETED', COMPLETED_AT = SYSTIMESTAMP WHERE TASK_ID = 103");
        assertThrows(IllegalStateException.class, () -> store.load(SCOPE));
    }
}
