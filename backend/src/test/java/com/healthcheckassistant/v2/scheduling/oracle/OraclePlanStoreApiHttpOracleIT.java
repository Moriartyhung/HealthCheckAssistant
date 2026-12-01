package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.net.InetAddress;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.healthcheckassistant.v2.scheduling.oracle.PlanStoreHttpClient.command;
import static com.healthcheckassistant.v2.scheduling.oracle.PlanStoreHttpClient.commandPath;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage 07B W3 (real HTTP/TCP Oracle integration acceptance) — RUN ONCE, PASSED. The plan-store API over a <b>real TCP
 * listener</b> on {@code 127.0.0.1} (embedded Tomcat, OS-chosen port) and a real HTTP client socket, against Oracle
 * {@code HEALTH_CHECK_TEST}. Not MockMvc.
 *
 * <p>Status: run once on 2026-12-01 (Asia/Taipei) at commit {@code 42d6211} against session {@value #SESSION}: 6 tests,
 * 6 passed, 0 skipped; nothing outside the write set changed. Do not rerun on 904400506: its state is now STATE_REV 5 and
 * the preflight requires STATE_REV 0, so a rerun needs a new synthetic session and a new authorisation. Results and
 * acceptance limits (server embedded in this test JVM, not a separate jar process; loopback HTTP without TLS; scope
 * limited to 904400506; plan {@code W3B-V1} activated directly through the writer, not over HTTP):
 * {@code docs/v2/integration/v2_1_stage07b_w3_closure.md}. This W3 is not the P5/P6 re-plan API of the Stage 07B design
 * review section 8, which has not started.</p>
 *
 * <p>Runs only with {@code -Dhc.planstore.http-it=W3-904400506}. Writes only through {@code HC_SCHED_TEST_RW} and only
 * into synthetic session {@value #SESSION}, which must be created (separately authorised) before the run: code
 * {@value #SESSION_CODE}, LIVE/OPEN, STATE_REV 0, visits 641/642 CHECKED_IN and 643 PLANNED, tasks 741-749 PENDING, no
 * plan and no execution. Sessions 904400503, 904400504 and 904400505 (created 2026-11-29, window ended unused) are only
 * read, to prove they are unchanged.</p>
 *
 * <p>Same gates as W2, before the first write: switch, plan-store mode, schema allow-list and writer account name; then on
 * the writer connection the database id ({@value #DBID}; it identifies the isolated test database and is not
 * authentication), {@code SESSION_USER}, {@code CURRENT_SCHEMA}, {@code ISDBA}, roles and grants. Identities come from the
 * runner's process environment (generated per run, never logged). Fail-fast in order; no cleanup.</p>
 */
@Tag("oracle-it")
@EnabledIfSystemProperty(named = OraclePlanStoreApiHttpOracleIT.SWITCH, matches = OraclePlanStoreApiHttpOracleIT.TOKEN)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OraclePlanStoreApiHttpOracleIT {
    static final String SWITCH = "hc.planstore.http-it";
    static final String TOKEN = "W3-904400506";
    static final String SESSION = "904400506";
    static final String SESSION_CODE = "SYN-07B-W3B-HTTP";
    static final long DBID = 1755570891L;
    static final String WRITER = "HC_SCHED_TEST_RW";
    static final String T = "HEALTH_CHECK_TEST.";
    /** Tasks 741-749: visits 641 / 642 (CHECKED_IN) and 643 (PLANNED) x exams 301 / 302 / 303. */
    static final long FIRST = 904400741L;
    static final List<String> OFFERINGS = List.of("904400311", "904400313", "904400314");
    /** Earlier sessions, as their own runs left them: (STATE_REV, executions). */
    static final Map<String, List<Integer>> EARLIER = Map.of("904400503", List.of(12, 5), "904400504", List.of(5, 2), "904400505", List.of(0, 0));

    private JdbcTemplate jdbc;
    private String readUser, readPassword, writeUser, writePassword;
    private PlanStoreHttpServer server;
    private PlanStoreHttpClient client;
    private int passed;
    private int startedSec741;

    private static String env(String key) {
        var value = System.getenv(key);
        assertTrue(value != null && !value.isBlank(), () -> key + " is missing");
        return value;
    }

    private static String task(int index) { return Long.toString(FIRST + index); }

    /** Only listener settings and the V1 placeholder: the plan-store settings come from the runner's environment. */
    private static Map<String, String> listener() {
        var settings = new LinkedHashMap<String, String>();
        settings.put("server.address", PlanStoreHttpServer.LOOPBACK);
        settings.put("server.port", "0");
        settings.put("server.forward-headers-strategy", "none");
        settings.put("spring.datasource.url", "jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE"); // V1 must never reach an Oracle schema
        settings.put("spring.datasource.password", "unused-w3-placeholder");
        settings.put("V2_SCHEDULER_INTEGRATED_ENABLED", "false");
        settings.put("V2_SCHEDULER_DEMO_ENABLED", "false");
        settings.put("V2_DRAFT_SESSION_WRITE_ENABLED", "false");
        settings.put("spring.main.banner-mode", "off");
        return settings;
    }

    private void launch() {
        server = PlanStoreHttpServer.start(listener(), null, null);
        assertTrue(server.context().containsBean("planStoreWriteChain"), "W2 write-authorization chain missing");
        assertEquals(1, server.context().getBeanNamesForType(OraclePlanStoreApiService.class).length);
        assertEquals(0, server.context().getBeanNamesForType(PlanStore.class).length, "no injectable PlanStore");
        assertEquals(PlanStoreHttpServer.LOOPBACK, server.boundAddress().getHostAddress());
        client = new PlanStoreHttpClient(server.port());
    }

    // ---------------------------------------------------------------- pre-flight (no writes), plan seed, listener

    @BeforeAll
    void preflight() {
        // Gate 1, before any connection.
        assertEquals(TOKEN, System.getProperty(SWITCH));
        assertEquals("true", env("HC_PLANSTORE_ORACLE_ENABLED"));
        assertEquals("HEALTH_CHECK_TEST", env("SCHEDULER_ORACLE_SCHEMA"), "schema allow-list: HEALTH_CHECK_TEST only");
        assertEquals(WRITER, env("SCHEDULER_ORACLE_WRITER_USERNAME"), "only the test writer may connect");
        assertTrue(env("SCHEDULER_ORACLE_WRITER_URL").startsWith("jdbc:oracle:thin:@"));
        readUser = env("V2_TEST_USERNAME"); readPassword = env("V2_TEST_PASSWORD");
        writeUser = env("V2_EXECUTION_TEST_USERNAME"); writePassword = env("V2_EXECUTION_TEST_PASSWORD");
        assertNotEquals(readUser, writeUser);
        var ds = new DriverManagerDataSource(env("SCHEDULER_ORACLE_WRITER_URL"), WRITER, env("SCHEDULER_ORACLE_WRITER_PASSWORD"));
        jdbc = new JdbcTemplate(ds);

        // Gate 2, first statement on the connection (read only).
        var who = jdbc.queryForMap("""
                SELECT TO_NUMBER(SYS_CONTEXT('USERENV','CON_DBID')) AS DBID, SYS_CONTEXT('USERENV','SESSION_USER') AS U,
                       SYS_CONTEXT('USERENV','CURRENT_SCHEMA') AS S, SYS_CONTEXT('USERENV','ISDBA') AS D,
                       (SELECT COUNT(*) FROM SESSION_ROLES) AS ROLES FROM DUAL
                """);
        assertEquals(DBID, ((Number) who.get("DBID")).longValue());
        assertEquals(WRITER, who.get("U"));
        assertEquals(WRITER, who.get("S"));
        assertEquals("FALSE", who.get("D"));
        assertEquals(0, ((Number) who.get("ROLES")).intValue());
        assertEquals(14, count("SELECT COUNT(*) FROM USER_TAB_PRIVS WHERE GRANTEE = 'HC_SCHED_TEST_RW' AND OWNER = 'HEALTH_CHECK_TEST'"));
        assertEquals(12, count("SELECT COUNT(*) FROM USER_COL_PRIVS WHERE GRANTEE = 'HC_SCHED_TEST_RW' AND OWNER = 'HEALTH_CHECK_TEST'"));

        // Target session: fresh, open, started, at least 30 minutes left.
        var s = jdbc.queryForMap("SELECT SESSION_CODE, \"MODE\", STATUS, STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", SESSION);
        assertEquals(SESSION_CODE, s.get("SESSION_CODE"));
        assertEquals("LIVE", s.get("MODE"));
        assertEquals("OPEN", s.get("STATUS"));
        assertEquals(0, ((Number) s.get("STATE_REV")).intValue());
        assertEquals(1, count("SELECT CASE WHEN STARTS_AT + INTERVAL '2' MINUTE <= SYSTIMESTAMP AND ENDS_AT - INTERVAL '30' MINUTE"
                + " > SYSTIMESTAMP THEN 1 ELSE 0 END FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", SESSION));
        assertEquals(List.of("PENDING"), jdbc.queryForList("SELECT DISTINCT STATUS FROM " + T + "HC_VISIT_EXAM WHERE SESSION_ID = ?",
                String.class, SESSION));
        assertEquals(9, count("SELECT COUNT(*) FROM " + T + "HC_VISIT_EXAM WHERE SESSION_ID = ? AND TASK_ID BETWEEN ? AND ?",
                SESSION, FIRST, FIRST + 8));
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION));
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION));
        earlierSessionsUnchanged();

        // Seed the first plan through the writer (the API has no activate command).
        var slots = new ArrayList<PlanStore.Slot>();
        for (int i = 0; i < 9; i++) slots.add(new PlanStore.Slot(task(i), OFFERINGS.get(i % 3), 600 + i * 700, 600 + i * 700 + 600));
        var store = OraclePlanStore.forTestOwner(ds, new DataSourceTransactionManager(ds), "scheduler-oracle-test", "HEALTH_CHECK_TEST");
        assertEquals(1, store.activate(SESSION, new PlanStore.Plan("W3B-V1", null, "W3B-RUN-1", "FEASIBLE", "PASSED", slots), 0));

        launch();
    }

    @AfterAll
    void stop() {
        if (server != null && server.context().isActive()) server.close(); // verifies the port and threads are released
    }

    private int count(String sql, Object... args) { return jdbc.queryForObject(sql, Integer.class, args); }

    private long rev() { return count("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", SESSION); }

    private void earlierSessionsUnchanged() {
        EARLIER.forEach((session, expected) -> {
            assertEquals(expected.get(0), count("SELECT STATE_REV FROM " + T + "HC_SESSION WHERE SESSION_ID = ?", session), session);
            assertEquals(expected.get(1), count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", session), session);
        });
    }

    private void begin(int order) {
        org.junit.jupiter.api.Assumptions.assumeTrue(passed == order - 1, () -> "#" + (order - 1) + " did not pass: #" + order + " stopped");
    }

    /** Commands go only to 904400506, or to a pair the directory proves mismatched (404 before any write). */
    private PlanStoreHttpClient.Reply post(String session, String taskId, String action, Map<String, String> headers) {
        if (!SESSION.equals(session)) {
            assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_VISIT_EXAM WHERE SESSION_ID = ? AND TASK_ID = ?", session, taskId),
                    "refusing to address a real task of another session");
        }
        return client.send("POST", commandPath(session, taskId, action), headers, null);
    }

    private Map<String, String> asWriter(PlanStoreHttpClient.Csrf csrf, String key, Object stateRev) {
        return command(writeUser, writePassword, csrf, csrf, key, stateRev);
    }

    private static void status(int expected, PlanStoreHttpClient.Reply reply) { assertEquals(expected, reply.status(), reply.raw()); }

    // ---------------------------------------------------------------- N1 the listener, on the network

    @Test @Order(1)
    void theListenerIsReachableOnlyOnLoopback() throws Exception {
        begin(1);
        assertTrue(PlanStoreHttpServer.accepts(PlanStoreHttpServer.loopback(), server.port()));
        var others = PlanStoreHttpServer.otherInterfaceAddresses();
        System.out.println("W3 network check: probed " + others.size() + " non-loopback interface address(es)");
        for (var address : others) assertFalse(PlanStoreHttpServer.accepts(address, server.port()), address::getHostAddress);
        assertFalse(PlanStoreHttpServer.accepts(InetAddress.getByName("::1"), server.port()));
        var state = client.get("/api/v2/sessions/" + SESSION + "/plan-state", readUser, readPassword);
        status(200, state);
        assertEquals("W3B-V1", state.json().at("/active/version").asText());
        assertEquals(1, rev());
        passed = 1;
    }

    // ---------------------------------------------------------------- H1-H5 and CSRF over TCP (no writes)

    @Test @Order(2)
    void authenticationRolesAndTheCsrfCookieOverTcp() {
        begin(2);
        long before = rev();
        var csrf = client.csrf(writeUser, writePassword);
        var attributes = List.of(csrf.setCookie().split(";")).stream().map(String::strip).toList();
        assertTrue(attributes.containsAll(List.of("Path=/api/v2", "HttpOnly", "SameSite=Strict")), attributes::toString);
        status(401, client.get("/api/v2/sessions/" + SESSION + "/plan-state", null, null));
        status(401, post(SESSION, task(0), "start", command(null, null, csrf, csrf, "w3b-h1", before)));
        status(401, post(SESSION, task(0), "start", command(writeUser, "wrong-" + writePassword, csrf, csrf, "w3b-h2", before)));
        status(403, post(SESSION, task(0), "start", command(readUser, readPassword, csrf, csrf, "w3b-h3", before)));
        status(403, client.get(PlanStoreHttpClient.CSRF_PATH, readUser, readPassword));
        status(403, post(SESSION, task(0), "start", command(writeUser, writePassword, null, null, "w3b-h4", before)));
        status(403, post(SESSION, task(0), "start", command(writeUser, writePassword, csrf, null, "w3b-h4b", before)));
        status(403, post(SESSION, task(0), "start", command(writeUser, writePassword, null, csrf, "w3b-h4c", before)));
        var forged = new PlanStoreHttpClient.Csrf(csrf.setCookie(), csrf.cookie(), "forged-" + csrf.token(), csrf.headerName());
        status(403, post(SESSION, task(0), "start", command(writeUser, writePassword, csrf, forged, "w3b-h4d", before)));
        assertEquals(before, rev(), "nothing written");
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION));
        passed = 2;
    }

    // ---------------------------------------------------------------- H6-H8 wrong targets, malformed, stale (no writes)

    @Test @Order(3)
    void wrongTargetsMalformedRequestsAndStaleRevisionsWriteNothing() {
        begin(3);
        long before = rev();
        var csrf = client.csrf(writeUser, writePassword);
        status(404, post(SESSION, "904400721", "start", asWriter(csrf, "w3b-h6a", before)));     // task of 904400504 (505 is never addressed)
        status(404, post("904400504", task(0), "start", asWriter(csrf, "w3b-h6b", before)));    // session 504, task of 506
        status(404, post("904400599", task(0), "start", asWriter(csrf, "w3b-h6c", before)));    // no such session
        status(400, post(SESSION, "abc", "start", asWriter(csrf, "w3b-h7a", before)));
        status(400, post(SESSION, task(0), "start", asWriter(csrf, null, before)));
        status(400, post(SESSION, task(0), "start", asWriter(csrf, "w3b-h7c", null)));
        var withBody = new LinkedHashMap<>(asWriter(csrf, "w3b-h7d", before));
        withBody.put("Content-Type", "application/json");
        status(400, client.send("POST", commandPath(SESSION, task(0), "start"), withBody, "{\"startedSec\":1}"));
        var stale = post(SESSION, task(0), "start", asWriter(csrf, "w3b-h8", before - 1));
        status(409, stale);
        assertEquals("STALE_PLAN", stale.code());
        status(409, post(SESSION, task(6), "start", asWriter(csrf, "w3b-h8b", before)));         // visit 643 PLANNED
        status(409, post(SESSION, task(1), "complete", asWriter(csrf, "w3b-h8c", before)));      // not started
        assertEquals(before, rev());
        assertEquals(0, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION));
        earlierSessionsUnchanged();
        passed = 3;
    }

    // ---------------------------------------------------------------- H9-H10 start, replay, reused key, complete

    @Test @Order(4)
    void startReplayReusedKeyAndCompletionOverTcp() throws Exception {
        begin(4);
        long r1 = rev();
        var csrf = client.csrf(writeUser, writePassword);
        var dbBefore = jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class);
        var started = post(SESSION, task(0), "start", asWriter(csrf, "w3b-start-741", r1));
        var dbAfter = jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class);
        status(200, started);
        assertEquals("APPLIED", started.json().get("outcome").asText());
        assertEquals(Long.toString(r1 + 1), started.header("X-HC-State-Rev"));
        startedSec741 = started.json().get("actualSec").asInt();
        assertEquals(1, count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE TASK_ID = ? AND STATUS = 'IN_PROGRESS'"
                + " AND STARTED_AT BETWEEN CAST(? AS TIMESTAMP WITH TIME ZONE) - INTERVAL '1' SECOND AND ?", FIRST, dbBefore, dbAfter));

        var replay = post(SESSION, task(0), "start", asWriter(csrf, "w3b-start-741", r1));
        status(200, replay);
        assertEquals("REPLAYED", replay.json().get("outcome").asText());
        assertEquals(startedSec741, replay.json().get("actualSec").asInt());
        var reused = post(SESSION, task(0), "start", asWriter(csrf, "w3b-start-741", r1 + 1));
        status(409, reused);
        assertEquals("IDEMPOTENCY_KEY_REUSED", reused.code());
        assertEquals(r1 + 1, rev());

        Thread.sleep(2_000);
        var done = post(SESSION, task(0), "complete", asWriter(csrf, "w3b-complete-741", r1 + 1));
        status(200, done);
        assertTrue(done.json().get("actualSec").asInt() > startedSec741);
        var again = post(SESSION, task(0), "complete", asWriter(csrf, "w3b-complete-741b", r1 + 2));
        status(409, again);
        assertEquals("ALREADY_COMPLETED", again.code());
        assertEquals(2, count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT WHERE TASK_ID = ? AND SOURCE_KIND = 'V2' AND ACTOR_REF = ?",
                FIRST, "v2-api:" + writeUser));
        passed = 4;
    }

    // ---------------------------------------------------------------- H11 concurrent starts on separate sockets

    @Test @Order(5)
    void concurrentStartsOnSeparateSocketsApplyExactlyOnce() throws Exception {
        begin(5);
        long r = rev();
        var csrf = client.csrf(writeUser, writePassword);
        var ready = new CountDownLatch(4);
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        var codes = new ArrayList<Integer>();
        try {
            var futures = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 4; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    var own = new PlanStoreHttpClient(server.port());
                    ready.countDown();
                    gate.await();
                    return own.send("POST", commandPath(SESSION, task(2), "start"), asWriter(csrf, "w3b-race-743-" + n, r), null).status();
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
        var done = post(SESSION, task(2), "complete", asWriter(csrf, "w3b-complete-743", r + 1));
        status(200, done);
        assertEquals("APPLIED", done.json().get("outcome").asText());
        passed = 5;
    }

    // ---------------------------------------------------------------- H12 the server restarts; port released; state recovered

    @Test @Order(6)
    void aRestartedServerRecoversTheStateFromOracle() {
        begin(6);
        int oldPort = server.port();
        server.close(); // nothing accepts, connector threads gone, port bindable
        assertFalse(PlanStoreHttpServer.accepts(PlanStoreHttpServer.loopback(), oldPort));
        launch();

        var state = client.get("/api/v2/sessions/" + SESSION + "/plan-state", readUser, readPassword);
        status(200, state);
        assertEquals(5, state.json().get("revision").asLong());
        assertEquals(2, state.json().get("completed").size());
        assertEquals(0, state.json().get("inProgress").size());
        assertTrue(state.json().get("replanPending").asBoolean());
        assertEquals("COMPLETED", client.get("/api/v2/tasks/" + task(0) + "/executions", readUser, readPassword).json().get("status").asText());

        var csrf = client.csrf(writeUser, writePassword);
        var replay = post(SESSION, task(0), "start", asWriter(csrf, "w3b-start-741", 1));
        status(200, replay);
        assertEquals("REPLAYED", replay.json().get("outcome").asText());
        assertEquals(startedSec741, replay.json().get("actualSec").asInt(), "the original time, after restart");

        assertEquals(Map.of("plans", 1, "slots", 9, "executions", 2, "events", 4), Map.of(
                "plans", count("SELECT COUNT(*) FROM " + T + "HC_PLAN_VERSION WHERE SESSION_ID = ?", SESSION),
                "slots", count("SELECT COUNT(*) FROM " + T + "HC_PLAN_SLOT s JOIN " + T + "HC_PLAN_VERSION v ON v.PLAN_VERSION = s.PLAN_VERSION WHERE v.SESSION_ID = ?", SESSION),
                "executions", count("SELECT COUNT(*) FROM " + T + "HC_EXECUTION WHERE SESSION_ID = ?", SESSION),
                "events", count("SELECT COUNT(*) FROM " + T + "HC_EXEC_EVENT e JOIN " + T + "HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID WHERE t.SESSION_ID = ?", SESSION)));
        assertEquals(5, rev());
        earlierSessionsUnchanged();
        passed = 6;
    }
}
