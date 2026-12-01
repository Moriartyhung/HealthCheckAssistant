package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Stage 07B W2 (MockMvc + Oracle integration) — RUN ONCE, PASSED. HTTP-level test of the W1 plan-store API against
 * Oracle {@code HEALTH_CHECK_TEST}, through the real application context and security filter chains (MockMvc, no network
 * listener).
 *
 * <p>Status: run once on 2026-11-29 (Asia/Taipei) at commit {@code f7d030f} against session {@value #SESSION}: 5 tests
 * (H1-H12), 5 passed, 0 skipped; nothing outside the write set changed. Do not rerun on 904400504: it has been written
 * (STATE_REV 5), so a rerun needs a new synthetic session and a new authorisation. Not a TCP-port test; the real
 * HTTP/TCP run is {@link OraclePlanStoreApiHttpOracleIT}. Closure: {@code docs/v2/integration/v2_1_stage07b_w2_closure.md}.</p>
 *
 * <p>Runs only with {@code -Dhc.planstore.api-it=W2-904400504}. Writes only through {@code HC_SCHED_TEST_RW} and only into
 * synthetic session {@value #SESSION}. Requires the W2 write-authorization chain ({@value #WRITE_CHAIN}); without it the
 * pre-flight stops before any write.
 *
 * <p>Test-environment gate, not authentication: before connecting, the switch, {@code HC_PLANSTORE_ORACLE_ENABLED}, the
 * schema allow-list ({@code HEALTH_CHECK_TEST} only) and the writer account name must all match; after connecting, the
 * database id ({@value #DBID}, the isolated test database), {@code SESSION_USER}, {@code CURRENT_SCHEMA}, {@code ISDBA},
 * roles and grants must match too. Any mismatch stops before the first write. The DBID only identifies which database
 * this is; access is controlled by the writer account and its grants. Identities come from the runner's process environment (generated per run, never
 * logged): {@code V2_TEST_*} is the read-only account, {@code V2_EXECUTION_TEST_*} the write account. No cleanup.</p>
 */
@Tag("oracle-it")
@EnabledIfSystemProperty(named = OraclePlanStoreApiOracleIT.SWITCH, matches = OraclePlanStoreApiOracleIT.TOKEN)
@SpringBootTest(properties = {
        // V1 must never reach an Oracle schema in this run.
        "spring.datasource.url=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE", "spring.datasource.password=unused-w2-placeholder",
        "V2_SCHEDULER_INTEGRATED_ENABLED=false", "V2_SCHEDULER_DEMO_ENABLED=false", "server.address=127.0.0.1"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles({"v2-local-dev", "scheduler-oracle-test"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OraclePlanStoreApiOracleIT {
    static final String SWITCH = "hc.planstore.api-it";
    static final String TOKEN = "W2-904400504";
    static final String WRITE_CHAIN = "planStoreWriteChain";
    static final String SESSION = "904400504";
    static final String SESSION_CODE = "SYN-07B-W2-API";
    static final long DBID = 1755570891L;
    static final String WRITER = "HC_SCHED_TEST_RW";
    static final String T = "HEALTH_CHECK_TEST.";
    /** Tasks 721-729: visits 621 / 622 (CHECKED_IN) and 623 (PLANNED) x exams 301 / 302 / 303. */
    static final long FIRST = 904400721L;
    static final List<String> OFFERINGS = List.of("904400311", "904400313", "904400314");
    static final long R2_STATE_REV_503 = 12;

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    private final ObjectMapper json = new ObjectMapper();
    private JdbcTemplate jdbc;
    private String readUser, readPassword, writeUser, writePassword;
    private int passed;

    private static String env(String key) {
        var value = System.getenv(key);
        assertTrue(value != null && !value.isBlank(), () -> key + " is missing");
        return value;
    }

    private static String task(int index) { return Long.toString(FIRST + index); }

    // ---------------------------------------------------------------- pre-flight (no writes) and plan seed

    @BeforeAll
    void preflight() {
        assertTrue(context.containsBean(WRITE_CHAIN), "W2 write-authorization chain is not present: stopping before any write");
        assertEquals(1, context.getBeanNamesForType(OraclePlanStoreApiService.class).length);
        assertEquals(0, context.getBeanNamesForType(PlanStore.class).length, "no injectable PlanStore");
        // Gate 1, before any connection: test switch, plan-store mode, schema allow-list and writer account.
        assertEquals(TOKEN, System.getProperty(SWITCH));
        assertEquals("true", env("HC_PLANSTORE_ORACLE_ENABLED"));
        assertEquals("HEALTH_CHECK_TEST", env("SCHEDULER_ORACLE_SCHEMA"), "schema allow-list: HEALTH_CHECK_TEST only");
        assertEquals(WRITER, env("SCHEDULER_ORACLE_WRITER_USERNAME"), "only the test writer may connect");
        assertTrue(env("SCHEDULER_ORACLE_WRITER_URL").startsWith("jdbc:oracle:thin:@"));
        readUser = env("V2_TEST_USERNAME"); readPassword = env("V2_TEST_PASSWORD");
        writeUser = env("V2_EXECUTION_TEST_USERNAME"); writePassword = env("V2_EXECUTION_TEST_PASSWORD");
        assertNotEquals(readUser, writeUser);
        var ds = new DriverManagerDataSource(env("SCHEDULER_ORACLE_WRITER_URL"), env("SCHEDULER_ORACLE_WRITER_USERNAME"),
                env("SCHEDULER_ORACLE_WRITER_PASSWORD"));
        jdbc = new JdbcTemplate(ds);

        // Gate 2, first statement on the connection (read only): database id, writer identity, CURRENT_SCHEMA, grants.
        var who = jdbc.queryForMap("""
                SELECT TO_NUMBER(SYS_CONTEXT('USERENV','CON_DBID')) AS DBID, SYS_CONTEXT('USERENV','SESSION_USER') AS U,
                       SYS_CONTEXT('USERENV','CURRENT_SCHEMA') AS S, SYS_CONTEXT('USERENV','ISDBA') AS D,
                       (SELECT COUNT(*) FROM SESSION_ROLES) AS ROLES FROM DUAL
                """);
        assertEquals(DBID, ((Number) who.get("DBID")).longValue());
        assertEquals(WRITER, who.get("U"));
        assertEquals(WRITER, who.get("S"), "CURRENT_SCHEMA is the writer itself; every statement names HEALTH_CHECK_TEST");
        assertEquals("FALSE", who.get("D"));
        assertEquals(0, ((Number) who.get("ROLES")).intValue());
        assertEquals(14, count("SELECT COUNT(*) FROM USER_TAB_PRIVS WHERE GRANTEE = 'HC_SCHED_TEST_RW' AND OWNER = 'HEALTH_CHECK_TEST'"));
        assertEquals(12, count("SELECT COUNT(*) FROM USER_COL_PRIVS WHERE GRANTEE = 'HC_SCHED_TEST_RW' AND OWNER = 'HEALTH_CHECK_TEST'"));

        // Target session: fresh, open, started, with time left.
        var s = jdbc.queryForMap("SELECT SESSION_CODE, \"MODE\", STATUS, STATE_REV, STARTS_AT, ENDS_AT, SYSTIMESTAMP AS NOW FROM "
                + T + "HC_SESSION WHERE SESSION_ID = ?", SESSION);
        assertEquals(SESSION_CODE, s.get("SESSION_CODE"));
        assertEquals("LIVE", s.get("MODE"));
        assertEquals("OPEN", s.get("STATUS"));
        assertEquals(0, ((Number) s.get("STATE_REV")).intValue());
        var window = jdbc.queryForObject("SELECT CASE WHEN STARTS_AT + INTERVAL '2' MINUTE <= SYSTIMESTAMP AND ENDS_AT - INTERVAL '30' MINUTE"
                + " > SYSTIMESTAMP THEN 1 ELSE 0 END FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", Integer.class, SESSION);
        assertEquals(1, window, "904400504 must have started and have at least 30 minutes left");
        assertEquals(List.of("PENDING"), jdbc.queryForList("SELECT DISTINCT STATUS FROM " + T + "HC_VISIT_EXAM WHERE SESSION_ID = ?",
                String.class, SESSION));
        assertEquals(9, count("SELECT COUNT(*) FROM " + T + "HC_VISIT_EXAM WHERE SESSION_ID = ? AND TASK_ID BETWEEN ? AND ?",
                SESSION, FIRST, FIRST + 8));
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION));
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION));
        // 904400503 is exactly as the R2 continuation left it.
        assertEquals(R2_STATE_REV_503, count("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = 904400503"));
        assertEquals(5, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = 904400503"));

        // Seed the first plan (the API has no activate command): W2-V1 with nine slots, through the writer.
        var slots = new ArrayList<PlanStore.Slot>();
        for (int i = 0; i < 9; i++) slots.add(new PlanStore.Slot(task(i), OFFERINGS.get(i % 3), 600 + i * 700, 600 + i * 700 + 600));
        var store = OraclePlanStore.forTestOwner(ds, new DataSourceTransactionManager(ds), "scheduler-oracle-test", "HEALTH_CHECK_TEST");
        assertEquals(1, store.activate(SESSION, new PlanStore.Plan("W2-V1", null, "W2-RUN-1", "FEASIBLE", "PASSED", slots), 0));
    }

    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }

    private long rev() { return count("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", SESSION); }

    private void begin(int order) {
        org.junit.jupiter.api.Assumptions.assumeTrue(passed == order - 1, () -> "#" + (order - 1) + " did not pass: #" + order + " stopped");
    }

    private MockHttpServletRequestBuilder command(String session, String taskId, String action, String key, Object stateRev) {
        // Commands are only ever sent for 904400504, or for a pair the directory proves mismatched (404 before any write).
        if (!SESSION.equals(session)) {
            assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_VISIT_EXAM WHERE SESSION_ID = ? AND TASK_ID = ?", session, taskId),
                    "refusing to address a real task of another session");
        }
        var request = post("/api/v2/sessions/" + session + "/tasks/" + taskId + "/" + action);
        if (key != null) request.header("Idempotency-Key", key);
        if (stateRev != null) request.header("X-HC-State-Rev", stateRev.toString());
        return request;
    }

    private MvcResult send(MockHttpServletRequestBuilder request, int status) throws Exception {
        var result = mvc.perform(request).andReturn();
        assertEquals(status, result.getResponse().getStatus(), result.getResponse().getContentAsString());
        return result;
    }

    private JsonNode body(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsString()); }

    private MockHttpServletRequestBuilder asWriter(MockHttpServletRequestBuilder r) { return r.with(httpBasic(writeUser, writePassword)).with(csrf()); }

    // ---------------------------------------------------------------- H1-H5 authentication and authorization (no writes)

    @Test @Order(1)
    void unauthenticatedWrongPasswordReadRoleCsrfAndRemoteAddressAreRefused() throws Exception {
        begin(1);
        long before = rev();
        send(get("/api/v2/sessions/" + SESSION + "/plan-state"), 401);
        send(command(SESSION, task(0), "start", "w2-h1", before).with(csrf()), 401);
        send(command(SESSION, task(0), "start", "w2-h2", before).with(httpBasic(writeUser, "wrong-" + writePassword)).with(csrf()), 401);
        send(command(SESSION, task(0), "start", "w2-h3", before).with(httpBasic(readUser, readPassword)).with(csrf()), 403);
        send(command(SESSION, task(0), "start", "w2-h4", before).with(httpBasic(writeUser, writePassword)), 403); // no CSRF token
        send(asWriter(command(SESSION, task(0), "start", "w2-h5", before)).with(r -> { r.setRemoteAddr("192.0.2.10"); return r; }), 403);
        var state = body(send(get("/api/v2/sessions/" + SESSION + "/plan-state").with(httpBasic(readUser, readPassword)), 200));
        assertEquals(before, state.get("revision").asLong());
        assertEquals("W2-V1", state.at("/active/version").asText());
        assertEquals(before, rev(), "nothing written");
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT e JOIN " + T + "HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID WHERE t.SESSION_ID = ?", SESSION));
        passed = 1;
    }

    // ---------------------------------------------------------------- H6-H8 wrong targets, malformed requests, stale revision (no writes)

    @Test @Order(2)
    void wrongTargetsMalformedRequestsAndStaleRevisionsWriteNothing() throws Exception {
        begin(2);
        long before = rev();
        send(asWriter(command(SESSION, "904400711", "start", "w2-h6a", before)), 404);           // task of 904400503
        send(asWriter(command("904400503", task(0), "start", "w2-h6b", before)), 404);          // session 503, task of 504
        send(asWriter(command("904400599", task(0), "start", "w2-h6c", before)), 404);          // no such session
        send(asWriter(command(SESSION, "abc", "start", "w2-h7a", before)), 400);
        send(asWriter(command(SESSION, task(0), "start", null, before)), 400);
        send(asWriter(command(SESSION, task(0), "start", "w2-h7c", null)), 400);
        send(asWriter(command(SESSION, task(0), "start", "w2-h7d", before)).contentType("application/json").content("{\"startedSec\":1}"), 400);
        var stale = body(send(asWriter(command(SESSION, task(0), "start", "w2-h8", before - 1)), 409));
        assertEquals("STALE_PLAN", stale.get("code").asText());
        send(asWriter(command(SESSION, task(6), "start", "w2-h8b", before)), 409);              // visit 623 PLANNED
        send(asWriter(command(SESSION, task(1), "complete", "w2-h8c", before)), 409);           // not started
        assertEquals(before, rev());
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION));
        assertEquals(R2_STATE_REV_503, count("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = 904400503"));
        passed = 2;
    }

    // ---------------------------------------------------------------- H9-H10 start, replay, reused key, complete

    @Test @Order(3)
    void startReplayReusedKeyAndCompletionThroughHttp() throws Exception {
        begin(3);
        long r1 = rev();
        var dbBefore = jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class);
        var started = body(send(asWriter(command(SESSION, task(0), "start", "w2-start-721", r1)), 200));
        var dbAfter = jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class);
        assertEquals("APPLIED", started.get("outcome").asText());
        assertEquals(r1 + 1, started.get("revision").asLong());
        assertEquals(1, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE TASK_ID = ? AND STATUS = 'IN_PROGRESS'"
                + " AND STARTED_AT BETWEEN CAST(? AS TIMESTAMP WITH TIME ZONE) - INTERVAL '1' SECOND AND ?", FIRST, dbBefore, dbAfter),
                "STARTED_AT is the database clock at the request");

        var replay = body(send(asWriter(command(SESSION, task(0), "start", "w2-start-721", r1)), 200));
        assertEquals("REPLAYED", replay.get("outcome").asText());
        assertEquals(started.get("actualSec").asInt(), replay.get("actualSec").asInt());
        var reused = body(send(asWriter(command(SESSION, task(0), "start", "w2-start-721", r1 + 1)), 409));
        assertEquals("IDEMPOTENCY_KEY_REUSED", reused.get("code").asText());
        assertEquals(r1 + 1, rev());

        Thread.sleep(2_000);
        var done = body(send(asWriter(command(SESSION, task(0), "complete", "w2-complete-721", r1 + 1)), 200));
        assertEquals("APPLIED", done.get("outcome").asText());
        assertTrue(done.get("actualSec").asInt() > started.get("actualSec").asInt());
        var again = body(send(asWriter(command(SESSION, task(0), "complete", "w2-complete-721b", r1 + 2)), 409));
        assertEquals("ALREADY_COMPLETED", again.get("code").asText());
        assertEquals(2, count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT WHERE TASK_ID = ? AND SOURCE_KIND = 'V2' AND ACTOR_REF = ?",
                FIRST, "v2-api:" + writeUser));
        passed = 3;
    }

    // ---------------------------------------------------------------- H11 concurrent starts over HTTP

    @Test @Order(4)
    void concurrentHttpStartsApplyExactlyOnce() throws Exception {
        begin(4);
        long r = rev();
        var ready = new CountDownLatch(4);
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        var codes = new ArrayList<Integer>();
        try {
            var futures = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 4; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    gate.await();
                    return mvc.perform(asWriter(command(SESSION, task(2), "start", "w2-race-723-" + n, r))).andReturn().getResponse().getStatus();
                }));
            }
            assertTrue(ready.await(30, TimeUnit.SECONDS));
            gate.countDown();
            for (var f : futures) codes.add(f.get(120, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, codes.stream().filter(c -> c == 200).count(), codes::toString);
        assertEquals(3, codes.stream().filter(c -> c == 409).count(), codes::toString);
        assertEquals(r + 1, rev());
        Thread.sleep(2_000);
        assertEquals("APPLIED", body(send(asWriter(command(SESSION, task(2), "complete", "w2-complete-723", r + 1)), 200)).get("outcome").asText());
        passed = 4;
    }

    // ---------------------------------------------------------------- H12 reads and restart

    @Test @Order(5)
    void readsAgreeWithOracleAndARestartedStore() throws Exception {
        begin(5);
        var executions = body(send(get("/api/v2/tasks/" + task(0) + "/executions").with(httpBasic(readUser, readPassword)), 200));
        assertEquals("COMPLETED", executions.get("status").asText());
        assertEquals(SESSION, executions.get("sessionId").asText());
        var state = body(send(get("/api/v2/sessions/" + SESSION + "/plan-state").with(httpBasic(readUser, readPassword)), 200));
        assertEquals(5, state.get("revision").asLong());
        assertEquals(2, state.get("completed").size());
        assertEquals(0, state.get("inProgress").size());
        assertTrue(state.get("replanPending").asBoolean());
        var fresh = new DriverManagerDataSource(env("SCHEDULER_ORACLE_WRITER_URL"), env("SCHEDULER_ORACLE_WRITER_USERNAME"),
                env("SCHEDULER_ORACLE_WRITER_PASSWORD"));
        var restarted = OraclePlanStore.forTestOwner(fresh, new DataSourceTransactionManager(fresh), "scheduler-oracle-test", "HEALTH_CHECK_TEST")
                .load(SESSION);
        assertEquals(5, restarted.revision());
        assertEquals(List.of(task(0), task(2)), restarted.completed().stream().map(PlanStore.Done::taskId).sorted().toList());
        assertEquals(Map.of("plans", 1, "slots", 9, "executions", 2, "events", 4), Map.of(
                "plans", count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION),
                "slots", count("SELECT COUNT(*) FROM " + T + "HC_PLAN_SLOT s JOIN " + T + "HC_PLAN_VERSION v ON v.PLAN_VERSION = s.PLAN_VERSION WHERE v.SESSION_ID = ?", SESSION),
                "executions", count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION),
                "events", count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT e JOIN " + T + "HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID WHERE t.SESSION_ID = ?", SESSION)));
        assertEquals(R2_STATE_REV_503, count("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = 904400503"));
        passed = 5;
    }
}
