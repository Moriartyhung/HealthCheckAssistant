package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.healthcheckassistant.v2.scheduling.oracle.PlanStoreHttpClient.command;
import static com.healthcheckassistant.v2.scheduling.oracle.PlanStoreHttpClient.commandPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage 07B W3, offline: the plan-store API through a <b>real TCP listener</b> on {@code 127.0.0.1} and a real HTTP
 * client socket (not MockMvc). The application context, security filter chains, CSRF repository and startup isolation are
 * the application's own; only the API service's storage is the H2 (MODE=Oracle) test double, with the real
 * {@link OraclePlanStore} and {@link PlanStoreDirectory.Oracle} SQL. No Oracle connection; <b>not</b> an Oracle acceptance.
 */
@ExtendWith(OutputCaptureExtension.class)
class OraclePlanStoreApiHttpTest {
    private static final String READER = PlanStoreTestIdentities.READER;
    private static final String READER_PW = PlanStoreTestIdentities.READER_PASSWORD;
    private static final String WRITER = PlanStoreTestIdentities.WRITER;
    private static final String WRITER_PW = PlanStoreTestIdentities.WRITER_PASSWORD;
    private static final PlanStore.Plan V1 = new PlanStore.Plan("SYN-V1", null, "RUN-1", "OPTIMAL", "PASSED", List.of(
            new PlanStore.Slot("101", "11", 60, 180), new PlanStore.Slot("102", "12", 240, 360),
            new PlanStore.Slot("103", "11", 420, 540)));

    /** The H2 double: one named in-memory database that outlives a server, so a restarted server sees the same data. */
    static final class Backend {
        final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
                "jdbc:h2:mem:plan-http-" + UUID.randomUUID() + ";MODE=Oracle;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        final JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        /** Seconds subtracted from the database clock, so a start and its completion fall in different seconds. */
        volatile int lag;

        Backend() { new ResourceDatabasePopulator(new ClassPathResource("plan-store/h2-schema.sql")).execute(dataSource); }

        OraclePlanStore store() {
            var transactions = new DataSourceTransactionManager(dataSource);
            var read = new TransactionTemplate(transactions);
            read.setReadOnly(true); // H2 has no SET TRANSACTION READ ONLY
            return new OraclePlanStore(jdbc, transactions, read, OracleSchedulingSchema.HEALTH_CHECK_TEST);
        }

        OraclePlanStoreApiService service() {
            var sql = new PlanStoreDirectory.Oracle(jdbc, OracleSchedulingSchema.HEALTH_CHECK_TEST);
            return new OraclePlanStoreApiService(store(), new PlanStoreDirectory() {
                @Override public Optional<SessionClock> session(String sessionId) {
                    return sql.session(sessionId).map(c -> new SessionClock(c.startsAt(), c.now().minusSeconds(lag)));
                }
                @Override public Optional<String> sessionOfTask(String taskId) { return sql.sessionOfTask(taskId); }
            });
        }

        int count(String query) { return jdbc.queryForObject(query, Integer.class); }

        int rev() { return count("SELECT STATE_REV FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 1"); }

        int written() {
            return count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION") + count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT");
        }
    }

    private final Backend backend = new Backend();
    private final List<PlanStoreHttpServer> servers = new ArrayList<>();

    private PlanStoreHttpServer launch() {
        var server = PlanStoreHttpServer.start(PlanStoreHttpServer.offlineSettings(), new PlanStoreTestIdentities(), backend::service);
        servers.add(server);
        return server;
    }

    @AfterEach void stop() {
        for (var server : servers) {
            if (server.context().isActive()) server.close();
        }
    }

    private static String planState(String session) { return "/api/v2/sessions/" + session + "/plan-state"; }

    // ---------------------------------------------------------------- listener: loopback only, checked on the network

    @Test void theListenerIsBoundToLoopbackOnlyAndNoOtherInterfaceAccepts() {
        var server = launch();
        assertThat(server.port()).isPositive();
        assertEquals(PlanStoreHttpServer.LOOPBACK, server.boundAddress().getHostAddress(), "the connector itself, not the setting");
        assertTrue(PlanStoreHttpServer.accepts(PlanStoreHttpServer.loopback(), server.port()));

        var others = PlanStoreHttpServer.otherInterfaceAddresses();
        System.out.println("W3 network check: probed " + others.size() + " non-loopback interface address(es)");
        for (var address : others) {
            assertFalse(PlanStoreHttpServer.accepts(address, server.port()), () -> "reachable on " + address.getHostAddress());
        }
        // IPv6 loopback is a different address: an IPv4-only bind does not listen there either.
        try {
            assertFalse(PlanStoreHttpServer.accepts(java.net.InetAddress.getByName("::1"), server.port()));
        } catch (java.net.UnknownHostException noIpv6) {
            // no IPv6 stack: nothing can listen there
        }

        // A real request from 127.0.0.1 is served; a forwarded-for header is not trusted (forward headers are off).
        var client = new PlanStoreHttpClient(server.port());
        backend.store().activate("1", V1, 0);
        assertEquals(200, client.get(planState("1"), READER, READER_PW).status());
        var forwarded = client.send("GET", planState("1"), Map.of("Authorization", PlanStoreHttpClient.basic(READER, READER_PW),
                "X-Forwarded-For", "203.0.113.7", "Forwarded", "for=203.0.113.7"), null);
        assertEquals(200, forwarded.status());
    }

    // ---------------------------------------------------------------- authentication, authorization, CSRF over TCP

    @Test void authenticationAndRolesAreEnforcedOverTcpAndRefusalsWriteNothing() {
        var server = launch();
        var client = new PlanStoreHttpClient(server.port());
        backend.store().activate("1", V1, 0);
        var csrf = client.csrf(WRITER, WRITER_PW);
        var path = commandPath("1", "101", "start");

        var anonymousRead = client.get(planState("1"), null, null);
        assertEquals(401, anonymousRead.status());
        var anonymous = client.send("POST", path, command(null, null, csrf, csrf, "h1", 1), null);
        assertEquals(401, anonymous.status());
        assertThat(anonymous.header("WWW-Authenticate")).startsWith("Basic");
        assertEquals(401, client.send("POST", path, command(WRITER, "wrong-" + WRITER_PW, csrf, csrf, "h2", 1), null).status());
        var reader = client.send("POST", path, command(READER, READER_PW, csrf, csrf, "h3", 1), null);
        assertEquals(403, reader.status());
        assertEquals("FORBIDDEN", reader.code());
        assertEquals(403, client.get(PlanStoreHttpClient.CSRF_PATH, READER, READER_PW).status(), "the read account gets no write token");
        assertEquals(401, client.get(PlanStoreHttpClient.CSRF_PATH, null, null).status());
        assertEquals(403, client.send("POST", path, command(WRITER, WRITER_PW, null, null, "h4", 1), null).status(), "no CSRF");

        var read = client.get(planState("1"), READER, READER_PW);
        assertEquals(200, read.status());
        assertEquals("1", read.header("X-HC-State-Rev"));
        assertEquals(1, backend.rev());
        assertEquals(0, backend.written(), "no refused request wrote anything");
    }

    @Test void theCsrfCookieHasTheRequiredAttributesAndOnlyCookiePlusHeaderPasses(CapturedOutput output) {
        var server = launch();
        var client = new PlanStoreHttpClient(server.port());
        backend.store().activate("1", V1, 0);
        var issued = client.get(PlanStoreHttpClient.CSRF_PATH, WRITER, WRITER_PW);
        assertEquals(200, issued.status());
        assertEquals("no-store", issued.header("Cache-Control"));
        var csrf = client.csrf(WRITER, WRITER_PW);
        assertEquals(PlanStoreHttpClient.CSRF_HEADER, csrf.headerName());
        var attributes = List.of(csrf.setCookie().split(";")).stream().map(String::strip).toList();
        assertThat(attributes).contains("Path=/api/v2", "HttpOnly", "SameSite=Strict");
        assertThat(attributes).noneMatch(a -> a.toLowerCase().startsWith("domain="));
        assertNotEquals(csrf.cookie(), csrf.token(), "the header carries the masked token, not the cookie value");

        var path = commandPath("1", "101", "start");
        var other = client.csrf(WRITER, WRITER_PW);
        assertEquals(403, client.send("POST", path, command(WRITER, WRITER_PW, csrf, null, "c1", 1), null).status(), "cookie only");
        assertEquals(403, client.send("POST", path, command(WRITER, WRITER_PW, null, csrf, "c2", 1), null).status(), "header only");
        var forged = new PlanStoreHttpClient.Csrf(csrf.setCookie(), csrf.cookie(), "forged-" + csrf.token(), csrf.headerName());
        assertEquals(403, client.send("POST", path, command(WRITER, WRITER_PW, csrf, forged, "c3", 1), null).status(), "forged");
        assertEquals(403, client.send("POST", path, command(WRITER, WRITER_PW, csrf, other, "c4", 1), null).status(), "mismatched pair");
        assertEquals(0, backend.written());
        backend.lag = 3;
        var ok = client.send("POST", path, command(WRITER, WRITER_PW, csrf, csrf, "c5", 1), null);
        assertEquals(200, ok.status(), ok.raw());
        assertEquals("APPLIED", ok.json().get("outcome").asText());

        // Nothing sensitive in the server's or the test's output.
        assertThat(output.getAll()).doesNotContain(WRITER_PW).doesNotContain(READER_PW)
                .doesNotContain(PlanStoreHttpClient.basic(WRITER, WRITER_PW).substring(6))
                .doesNotContain(PlanStoreHttpClient.basic(READER, READER_PW).substring(6))
                .doesNotContain(csrf.token()).doesNotContain(csrf.cookie()).doesNotContain(other.cookie());
    }

    // ---------------------------------------------------------------- commands: targets, validation, idempotency, versions

    @Test void commandsOverTcpHonourTargetsValidationIdempotencyAndRevisions() throws Exception {
        var server = launch();
        var client = new PlanStoreHttpClient(server.port());
        backend.store().activate("1", V1, 0);
        var csrf = client.csrf(WRITER, WRITER_PW);

        // Wrong targets (404), malformed (400), stale or not allowed (409): nothing written.
        assertEquals("TASK_NOT_FOUND", client.send("POST", commandPath("1", "201", "start"), command(WRITER, WRITER_PW, csrf, csrf, "t1", 1), null).code());
        assertEquals(404, client.send("POST", commandPath("9", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, "t2", 1), null).status());
        assertEquals(400, client.send("POST", commandPath("1", "abc", "start"), command(WRITER, WRITER_PW, csrf, csrf, "t3", 1), null).status());
        assertEquals(400, client.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, null, 1), null).status());
        assertEquals(400, client.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, "t5", null), null).status());
        var withBody = new java.util.LinkedHashMap<>(command(WRITER, WRITER_PW, csrf, csrf, "t6", 1));
        withBody.put("Content-Type", "application/json");
        assertEquals(400, client.send("POST", commandPath("1", "101", "start"), withBody, "{\"startedSec\":1}").status());
        var stale = client.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, "t7", 0), null);
        assertEquals(409, stale.status());
        assertEquals("STALE_PLAN", stale.code());
        assertEquals("NOT_STARTED", client.send("POST", commandPath("1", "102", "complete"), command(WRITER, WRITER_PW, csrf, csrf, "t8", 1), null).code());
        assertEquals(1, backend.rev());
        assertEquals(0, backend.written());

        // Start, replay (same key and content), reused key (different content), completion.
        backend.lag = 3;
        var started = client.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, "k-start-101", 1), null);
        assertEquals(200, started.status(), started.raw());
        assertEquals("APPLIED", started.json().get("outcome").asText());
        assertEquals("2", started.header("X-HC-State-Rev"));
        assertEquals("no-store", started.header("Cache-Control"));
        backend.lag = 0;
        var replay = client.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, "k-start-101", 1), null);
        assertEquals(200, replay.status());
        assertEquals("REPLAYED", replay.json().get("outcome").asText());
        assertEquals(started.json().get("actualSec").asInt(), replay.json().get("actualSec").asInt());
        var reused = client.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, "k-start-101", 2), null);
        assertEquals(409, reused.status());
        assertEquals("IDEMPOTENCY_KEY_REUSED", reused.code());
        var done = client.send("POST", commandPath("1", "101", "complete"), command(WRITER, WRITER_PW, csrf, csrf, "k-done-101", 2), null);
        assertEquals(200, done.status(), done.raw());
        assertTrue(done.json().get("actualSec").asInt() > started.json().get("actualSec").asInt());
        assertEquals("ALREADY_COMPLETED", client.send("POST", commandPath("1", "101", "complete"),
                command(WRITER, WRITER_PW, csrf, csrf, "k-done-101b", 3), null).code());

        assertEquals(3, backend.rev());
        assertEquals(1, backend.count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 101 AND STATUS = 'COMPLETED'"));
        assertEquals(2, backend.count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE TASK_ID = 101 AND SOURCE_KIND = 'V2'"
                + " AND ACTOR_REF = 'v2-api:" + WRITER + "'"));
        var executions = client.get("/api/v2/tasks/101/executions", READER, READER_PW);
        assertEquals("COMPLETED", executions.json().get("status").asText());
        assertEquals(0, backend.count("SELECT STATE_REV FROM HEALTH_CHECK.HC_SESSION WHERE SESSION_ID = 1"), "production owner untouched");
    }

    @Test void concurrentStartsOverSeparateSocketsApplyExactlyOnce() throws Exception {
        var server = launch();
        backend.store().activate("1", V1, 0);
        var csrf = new PlanStoreHttpClient(server.port()).csrf(WRITER, WRITER_PW);
        var ready = new CountDownLatch(4);
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(4);
        var codes = new ArrayList<Integer>();
        try {
            var futures = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 4; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    var own = new PlanStoreHttpClient(server.port()); // one client, one connection per thread
                    ready.countDown();
                    gate.await();
                    return own.send("POST", commandPath("1", "102", "start"), command(WRITER, WRITER_PW, csrf, csrf, "race-" + n, 1), null).status();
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
        assertEquals(2, backend.rev());
        assertEquals(1, backend.count("SELECT COUNT(*) FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID = 102"));
    }

    // ---------------------------------------------------------------- restart: the server stops, its port is released, a new one recovers

    @Test void aRestartedServerRecoversTheStateAndReplaysTheOriginalResults() {
        var first = launch();
        var client = new PlanStoreHttpClient(first.port());
        backend.store().activate("1", V1, 0);
        var csrf = client.csrf(WRITER, WRITER_PW);
        backend.lag = 6;
        var started = client.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, csrf, csrf, "r-start-101", 1), null);
        backend.lag = 3;
        assertEquals(200, client.send("POST", commandPath("1", "101", "complete"), command(WRITER, WRITER_PW, csrf, csrf, "r-done-101", 2), null).status());
        backend.lag = 3;
        var inFlight = client.send("POST", commandPath("1", "103", "start"), command(WRITER, WRITER_PW, csrf, csrf, "r-start-103", 3), null);
        assertEquals(200, inFlight.status(), inFlight.raw());
        int oldPort = first.port();

        first.close(); // verifies: nothing accepts, connector threads gone, port bindable
        assertFalse(PlanStoreHttpServer.accepts(PlanStoreHttpServer.loopback(), oldPort));

        var second = launch();
        var again = new PlanStoreHttpClient(second.port());
        var state = again.get(planState("1"), READER, READER_PW);
        assertEquals(200, state.status());
        assertEquals(4, state.json().get("revision").asLong());
        assertEquals(1, state.json().get("completed").size());
        assertEquals("101", state.json().get("completed").get(0).get("taskId").asText());
        assertEquals(1, state.json().get("inProgress").size());
        assertEquals("103", state.json().get("inProgress").get(0).get("taskId").asText());

        var fresh = again.csrf(WRITER, WRITER_PW);
        var replay = again.send("POST", commandPath("1", "101", "start"), command(WRITER, WRITER_PW, fresh, fresh, "r-start-101", 1), null);
        assertEquals("REPLAYED", replay.json().get("outcome").asText());
        assertEquals(started.json().get("actualSec").asInt(), replay.json().get("actualSec").asInt(), "the original time, after restart");
        backend.lag = 0;
        var finished = again.send("POST", commandPath("1", "103", "complete"), command(WRITER, WRITER_PW, fresh, fresh, "r-done-103", 4), null);
        assertEquals(200, finished.status(), finished.raw());
        assertEquals(5, backend.rev());
    }
}
