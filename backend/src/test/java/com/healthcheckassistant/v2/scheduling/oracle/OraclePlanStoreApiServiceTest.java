package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage 07B W1 service rules, offline. The end-to-end cases use the real {@link OraclePlanStore} and
 * {@link PlanStoreDirectory.Oracle} SQL over the H2 (MODE=Oracle) test double; <b>not</b> an Oracle acceptance.
 */
class OraclePlanStoreApiServiceTest {
    private static final PlanStore.Slot S101 = new PlanStore.Slot("101", "11", 60, 180);
    private static final PlanStore.Slot S102 = new PlanStore.Slot("102", "12", 240, 360);
    private static final PlanStore.Slot S103 = new PlanStore.Slot("103", "11", 420, 540);
    private static final PlanStore.Plan V1 = new PlanStore.Plan("SYN-V1", null, "RUN-1", "OPTIMAL", "PASSED", List.of(S101, S102, S103));
    private static final OffsetDateTime EPOCH = OffsetDateTime.parse("2026-11-21T08:00:00+08:00");

    // ---------------------------------------------------------------- H2 double with the real store and directory SQL

    private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:plan-api-" + UUID.randomUUID() + ";MODE=Oracle;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
    private final JdbcTemplate jdbc = new JdbcTemplate(dataSource);
    private final OraclePlanStore oracle;
    private final PlanStoreDirectory.Oracle sql;
    /** Seconds subtracted from the database clock, so a start and its completion fall in different seconds. */
    private int lag;
    private final OraclePlanStoreApiService service;

    OraclePlanStoreApiServiceTest() {
        new ResourceDatabasePopulator(new ClassPathResource("plan-store/h2-schema.sql")).execute(dataSource);
        var transactions = new DataSourceTransactionManager(dataSource);
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        oracle = new OraclePlanStore(jdbc, transactions, read, OracleSchedulingSchema.HEALTH_CHECK_TEST);
        sql = new PlanStoreDirectory.Oracle(jdbc, OracleSchedulingSchema.HEALTH_CHECK_TEST);
        service = new OraclePlanStoreApiService(oracle, new PlanStoreDirectory() {
            @Override public Optional<SessionClock> session(String sessionId) {
                return sql.session(sessionId).map(c -> new SessionClock(c.startsAt(), c.now().minusSeconds(lag)));
            }
            @Override public Optional<String> sessionOfTask(String taskId) { return sql.sessionOfTask(taskId); }
        });
    }

    private static void refused(int status, String code, Runnable call) {
        var error = assertThrows(V2ApiException.class, call::run);
        assertEquals(status, error.status(), code);
        assertEquals(code, error.code());
    }

    private int count(String query) { return jdbc.queryForObject(query, Integer.class); }

    @Test void startAndCompletionUseTheServerClockAndWriteTheStage06Shape() {
        assertEquals(1, oracle.activate("1", V1, 0));
        var before = service.planState("1");
        assertEquals(1, before.revision());
        assertEquals("SYN-V1", before.active().version());
        assertEquals(3, before.active().slots().size());
        assertEquals(EPOCH.toInstant(), OffsetDateTime.parse(before.epochAt()).toInstant());

        lag = 5;
        var now = jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class);
        var started = service.start("1", "101", "k-start-101", "1", null, "staff-01");
        assertEquals("APPLIED", started.outcome());
        assertEquals(2, started.revision());
        long expected = java.time.Duration.between(EPOCH, now).getSeconds() - 5;
        assertTrue(Math.abs(started.actualSec() - expected) <= 2, "server clock, not the plan: " + started.actualSec());
        assertNotEquals(S101.startSec(), started.actualSec());

        lag = 0;
        var completed = service.complete("1", "101", "k-complete-101", "2", "SYN-V1", "staff-01");
        assertEquals("APPLIED", completed.outcome());
        assertEquals(3, completed.revision());
        assertTrue(completed.actualSec() > started.actualSec());

        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101 AND STATUS = 'COMPLETED'"));
        assertEquals(2, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE TASK_ID = 101 AND SOURCE_KIND = 'V2'"));
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE TASK_ID = 101 AND ACTOR_REF = 'v2-api:staff-01'"
                + " AND EVENT_TYPE = 'STARTED'"));

        var after = service.planState("1");
        assertEquals(3, after.revision());
        assertEquals(1, after.completed().size());
        assertEquals(started.actualSec(), after.completed().get(0).startedSec());
        assertEquals(completed.actualSec(), after.completed().get(0).completedSec());
        assertTrue(after.replanPending(), "a completion after the plan owes a replan");

        var executions = service.executions("101");
        assertEquals("COMPLETED", executions.status());
        assertEquals("1", executions.sessionId());
        assertEquals(1, executions.executions().size());
        assertEquals("PENDING", service.executions("102").status());
    }

    @Test void d11SameKeyAndContentReplaysTheOriginalResult() {
        oracle.activate("1", V1, 0);
        lag = 3;
        var first = service.start("1", "101", "k-1", "1", null, "staff-01");
        lag = 0;
        var again = service.start("1", "101", "k-1", "1", null, "staff-01");
        assertEquals("REPLAYED", again.outcome());
        assertEquals(first.revision(), again.revision());
        assertEquals(first.actualSec(), again.actualSec(), "the original actual time, not a new one");
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE REQUEST_KEY = 'k-1'"));
        assertEquals(2, service.planState("1").revision(), "a replay writes nothing");

        var done = service.complete("1", "101", "k-2", "2", null, "staff-01");
        var replayed = service.complete("1", "101", "k-2", "2", null, "staff-01");
        assertEquals("REPLAYED", replayed.outcome());
        assertEquals(done.actualSec(), replayed.actualSec());
        // A start replay after the completion still answers with the original start.
        assertEquals(first.actualSec(), service.start("1", "101", "k-1", "1", null, "staff-01").actualSec());
    }

    @Test void d11SameKeyWithDifferentContentIs409AndWritesNothing() {
        oracle.activate("1", V1, 0);
        service.start("1", "101", "k-1", "1", null, "staff-01");
        refused(409, "IDEMPOTENCY_KEY_REUSED", () -> service.start("1", "101", "k-1", "2", null, "staff-01"));
        refused(409, "IDEMPOTENCY_KEY_REUSED", () -> service.start("1", "101", "k-1", "1", "SYN-V1", "staff-01"));
        refused(409, "IDEMPOTENCY_KEY_REUSED", () -> service.start("1", "102", "k-1", "2", null, "staff-01"));
        refused(409, "IDEMPOTENCY_KEY_REUSED", () -> service.complete("1", "101", "k-1", "1", null, "staff-01"));
        assertEquals(2, service.planState("1").revision());
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT"));
    }

    @Test void d11InvalidTimeIs422() {
        oracle.activate("1", V1, 0);
        service.start("1", "101", "k-1", "1", null, "staff-01");
        // A completion that is not after its start (the clock read 3 s earlier) is refused by the store.
        lag = 3;
        refused(422, "INVALID_TIME", () -> service.complete("1", "101", "k-2", "2", null, "staff-01"));
        assertEquals(2, service.planState("1").revision());
        // A session that has not started yet has no lawful actual time; nothing reaches the store.
        var store = new StubStore();
        var early = new OraclePlanStoreApiService(store, new PlanStoreDirectory() {
            @Override public Optional<SessionClock> session(String id) { return Optional.of(new SessionClock(EPOCH, EPOCH.minusSeconds(1))); }
            @Override public Optional<String> sessionOfTask(String taskId) { return Optional.of("1"); }
        });
        refused(422, "INVALID_TIME", () -> early.start("1", "101", "k-3", "4", null, null));
        assertTrue(store.calls.stream().noneMatch(call -> call.startsWith("start")));
    }

    @Test void stateAndPlanVersionConflictsAre409() {
        oracle.activate("1", V1, 0);
        refused(409, "STALE_PLAN", () -> service.start("1", "101", "k-1", "0", null, "staff-01"));
        refused(409, "STALE_PLAN", () -> service.start("1", "101", "k-2", "1", "SYN-OTHER", "staff-01"));
        refused(409, "NOT_STARTED", () -> service.complete("1", "101", "k-3", "1", null, "staff-01"));
        service.start("1", "101", "k-4", "1", null, "staff-01");
        refused(409, "ALREADY_STARTED", () -> service.start("1", "101", "k-5", "2", null, "staff-01"));
        refused(409, "STALE_PLAN", () -> service.start("1", "102", "k-6", "1", null, "staff-01"));
        assertEquals(2, service.planState("1").revision());
    }

    @Test void sessionVisitAndPlanEligibilityAreEnforced() {
        refused(409, "PLAN_NOT_ACTIVE", () -> service.start("1", "101", "k-1", "0", null, "staff-01"));
        oracle.activate("1", V1, 0);
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_VISIT SET STATUS = 'PLANNED' WHERE VISIT_ID = 11");
        refused(409, "VISIT_NOT_ELIGIBLE", () -> service.start("1", "101", "k-2", "1", null, "staff-01"));
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_VISIT SET STATUS = 'CHECKED_IN' WHERE VISIT_ID = 11");
        jdbc.update("UPDATE HEALTH_CHECK_TEST.HC_SESSION SET STATUS = 'CLOSED' WHERE SESSION_ID = 1");
        refused(409, "SESSION_NOT_OPEN", () -> service.start("1", "101", "k-3", "1", null, "staff-01"));
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION"));
    }

    @Test void unknownIdentifiersAre404AndMalformedOnesAre400() {
        oracle.activate("1", V1, 0);
        refused(404, "SESSION_NOT_FOUND", () -> service.planState("999"));
        refused(404, "SESSION_NOT_FOUND", () -> service.start("999", "101", "k", "1", null, null));
        refused(404, "TASK_NOT_FOUND", () -> service.start("1", "999", "k", "1", null, null));
        refused(404, "TASK_NOT_FOUND", () -> service.start("1", "201", "k", "1", null, null)); // task of session 2
        refused(404, "TASK_NOT_FOUND", () -> service.executions("999"));
        for (var bad : new String[] {null, "", "0", "01", "-1", "1a", "integrated-demo:SCALE_100", "1".repeat(20)}) {
            refused(400, "INVALID_INPUT", () -> service.planState(bad));
            refused(400, "INVALID_INPUT", () -> service.executions(bad));
            refused(400, "INVALID_INPUT", () -> service.start(bad, "101", "k", "1", null, null));
            refused(400, "INVALID_INPUT", () -> service.complete("1", bad, "k", "1", null, null));
        }
        for (var key : new String[] {null, "", "x".repeat(65), "has space", "引號"})
            refused(400, "INVALID_INPUT", () -> service.start("1", "101", key, "1", null, null));
        for (var rev : new String[] {null, "", "-1", "01", "1.0", "9".repeat(19)})
            refused(400, "INVALID_INPUT", () -> service.start("1", "101", "k", rev, null, null));
        refused(400, "INVALID_INPUT", () -> service.start("1", "101", "k", "1", "bad version", null));
        assertEquals(0, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT"));
    }

    @Test void actorIsTheAuthenticatedNameOrTheApiItself() {
        oracle.activate("1", V1, 0);
        service.start("1", "101", "k-1", "1", null, "x' OR 1=1 --");
        assertEquals(1, count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE ACTOR_REF = 'v2-api'"));
    }

    // ---------------------------------------------------------------- every outcome, through a stub store

    private static final class StubStore implements PlanStore {
        Outcome outcome = Outcome.APPLIED;
        RuntimeException loadFailure;
        Plan active = V1;
        final List<String> calls = new ArrayList<>();

        @Override public State load(String scope) {
            calls.add("load");
            if (loadFailure != null) throw loadFailure;
            return new State(4, active, 0, List.of(), List.of());
        }
        @Override public long activate(String scope, Plan plan, long expectedRevision) { throw new AssertionError("no activate"); }
        @Override public Result start(String scope, Start start, long expectedRevision) {
            calls.add("start:" + start.requestKey() + ":" + start.planVersion() + ":" + expectedRevision);
            return new Result(outcome, 4);
        }
        @Override public Result complete(String scope, Completion completion, long expectedRevision) {
            calls.add("complete:" + completion.requestKey());
            return new Result(outcome, 4);
        }
    }

    private static final PlanStoreDirectory DIRECTORY = new PlanStoreDirectory() {
        @Override public Optional<SessionClock> session(String id) {
            return "1".equals(id) ? Optional.of(new SessionClock(EPOCH, EPOCH.plusMinutes(10))) : Optional.empty();
        }
        @Override public Optional<String> sessionOfTask(String taskId) {
            return Map.of("101", "1", "102", "1").containsKey(taskId) ? Optional.of("1") : Optional.empty();
        }
    };

    private static final Map<Outcome, Object[]> EXPECTED = Map.of(
            Outcome.KEY_REUSED, new Object[] {409, "IDEMPOTENCY_KEY_REUSED"},
            Outcome.ALREADY_STARTED, new Object[] {409, "ALREADY_STARTED"},
            Outcome.ALREADY_COMPLETED, new Object[] {409, "ALREADY_COMPLETED"},
            Outcome.NOT_STARTED, new Object[] {409, "NOT_STARTED"},
            Outcome.STALE_PLAN, new Object[] {409, "STALE_PLAN"},
            Outcome.NOT_IN_PLAN, new Object[] {409, "NOT_IN_PLAN"},
            Outcome.INVALID_TIME, new Object[] {422, "INVALID_TIME"},
            Outcome.SESSION_NOT_OPEN, new Object[] {409, "SESSION_NOT_OPEN"},
            Outcome.VISIT_NOT_ELIGIBLE, new Object[] {409, "VISIT_NOT_ELIGIBLE"},
            Outcome.PREREQUISITES_NOT_MET, new Object[] {409, "PREREQUISITES_NOT_MET"});

    @Test void everyOutcomeHasAnExplicitMapping() {
        var all = EnumSet.allOf(Outcome.class);
        all.removeAll(EXPECTED.keySet());
        assertEquals(EnumSet.of(Outcome.APPLIED, Outcome.REPLAYED), all, "every refusal is mapped, nothing else");
    }

    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = {"APPLIED", "REPLAYED"}, mode = EnumSource.Mode.EXCLUDE)
    void refusalsMapToTheirStatusAndCode(Outcome outcome) {
        var store = new StubStore();
        store.outcome = outcome;
        var api = new OraclePlanStoreApiService(store, DIRECTORY);
        int status = (int) EXPECTED.get(outcome)[0];
        String code = (String) EXPECTED.get(outcome)[1];
        refused(status, code, () -> api.start("1", "101", "k", "4", null, null));
        refused(status, code, () -> api.complete("1", "101", "k", "4", null, null));
    }

    @Test void appliedReportsTheServerTimeAndPassesTheClientRevision() {
        var store = new StubStore();
        var api = new OraclePlanStoreApiService(store, DIRECTORY);
        var result = api.start("1", "101", "k-9", "4", null, null);
        assertEquals("APPLIED", result.outcome());
        assertEquals(600, result.actualSec());
        assertEquals(List.of("load", "start:k-9:SYN-V1:4"), store.calls);
    }

    @Test void storedDataRefusalsAndDatabaseFailuresAreMapped() {
        var store = new StubStore();
        var api = new OraclePlanStoreApiService(store, DIRECTORY);
        store.loadFailure = new PlanStore.Stale();
        refused(409, "STALE_PLAN", () -> api.planState("1"));
        store.loadFailure = new PlanStore.Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
        refused(409, "EXECUTION_HISTORY_MISSING", () -> api.planState("1"));
        refused(409, "EXECUTION_HISTORY_MISSING", () -> api.start("1", "101", "k", "4", null, null));
        store.loadFailure = new PlanStore.Refused("POLICY_UNRESOLVED", "QUEUED_POLICY_UNRESOLVED");
        refused(409, "QUEUED_POLICY_UNRESOLVED", () -> api.executions("101"));
        var database = new DataAccessResourceFailureException("connection refused");
        store.loadFailure = database;
        var error = assertThrows(V2ApiException.class, () -> api.planState("1"));
        assertEquals(503, error.status());
        assertEquals("PERSISTENCE_UNAVAILABLE", error.code());
        assertSame(database, error.getCause(), "kept for the V2 handler's type/SQL-code log");
        assertFalse(error.getMessage().contains("connection refused"));
    }

    @Test void aSessionWithoutWindowOrWithoutPlanIsRefused() {
        var store = new StubStore();
        var noWindow = new OraclePlanStoreApiService(store, new PlanStoreDirectory() {
            @Override public Optional<SessionClock> session(String id) { return Optional.of(new SessionClock(null, EPOCH)); }
            @Override public Optional<String> sessionOfTask(String taskId) { return Optional.of("1"); }
        });
        refused(409, "SESSION_WINDOW_MISSING", () -> noWindow.start("1", "101", "k", "4", null, null));
        store.active = new PlanStore.Plan("SYN-V2", null, "RUN-2", "OPTIMAL", "PASSED", List.of(S102));
        refused(409, "NOT_IN_PLAN", () -> new OraclePlanStoreApiService(store, DIRECTORY).start("1", "101", "k", "4", null, null));
        assertTrue(store.calls.stream().noneMatch(call -> call.startsWith("start")), "nothing reached the store");
    }

    @Test void theServiceIsNotAPlanStore() {
        assertFalse(PlanStore.class.isAssignableFrom(OraclePlanStoreApiService.class));
        assertTrue(new InMemoryPlanStore().load("1").completed().isEmpty());
    }
}
