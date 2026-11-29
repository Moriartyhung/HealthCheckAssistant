package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.PortInUseException;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import javax.sql.DataSource;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage 07B W3, offline guards for the real TCP listener: a refused configuration never opens the port, a port that is
 * already taken fails startup cleanly, a running server keeps the W2 isolation, and stopping it releases the port and
 * every connector thread. The real API service bean is used (its writer points at a closed port), so no database is
 * reached; no Oracle connection.
 */
class OraclePlanStoreApiHttpLifecycleTest {
    private static final String READER = PlanStoreTestIdentities.READER;
    private static final String READER_PW = PlanStoreTestIdentities.READER_PASSWORD;

    private static Map<String, String> settings(Consumer<Map<String, String>> change) {
        var settings = new LinkedHashMap<>(PlanStoreHttpServer.offlineSettings());
        change.accept(settings);
        return settings;
    }

    /** Starting must fail, and afterwards nothing may listen on {@code port} or hold a connector thread for it. */
    private static Throwable refusedAt(int port, Map<String, String> settings, ApplicationContextInitializer<ConfigurableApplicationContext> env) {
        settings.put("server.port", Integer.toString(port));
        var failure = assertThrows(Throwable.class, () -> PlanStoreHttpServer.start(settings, env, null).close());
        assertFalse(PlanStoreHttpServer.accepts(PlanStoreHttpServer.loopback(), port), "a refused start must not listen");
        PlanStoreHttpServer.awaitReleased(port);
        return failure;
    }

    private static String chain(Throwable failure) {
        var text = new StringBuilder();
        for (var t = failure; t != null; t = t.getCause()) text.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append('\n');
        return text.toString();
    }

    /** The same identities as {@link PlanStoreTestIdentities}, without the write account. */
    private static ApplicationContextInitializer<ConfigurableApplicationContext> readOnlyIdentity() {
        return context -> context.getEnvironment().getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of(
                        "V2_TEST_AUTH_ENABLED", "true", "V2_TEST_USERNAME", READER, "V2_TEST_PASSWORD", READER_PW,
                        "V2_TEST_PERMISSIONS", "V2_READ")));
    }

    @Test void aRunningServerKeepsTheIsolationAndStoppingItReleasesThePortAndThreads() {
        var server = PlanStoreHttpServer.start(PlanStoreHttpServer.offlineSettings(), new PlanStoreTestIdentities(), null);
        int port = server.port();
        var threads = server.threads();
        try {
            var context = server.context();
            var dataSources = context.getBeansOfType(DataSource.class);
            assertEquals(1, dataSources.size());
            assertInstanceOf(OraclePlanStoreApiConfiguration.IsolatedDataSource.class, dataSources.values().iterator().next());
            assertThrows(java.sql.SQLException.class, () -> dataSources.values().iterator().next().getConnection());
            assertFalse(context.containsBeanDefinition("integratedDemoService"));
            assertEquals(0, context.getBeanNamesForType(PlanStore.class).length, "no injectable PlanStore");
            assertEquals(1, context.getBeanNamesForType(OraclePlanStoreApiService.class).length);
            assertTrue(context.containsBean("planStoreWriteChain"));
            assertThat(server.threads()).isNotEmpty();

            // The real service: its writer points at a closed port, so a read is refused as 503 and nothing is reached.
            var reply = new PlanStoreHttpClient(port).get("/api/v2/sessions/1/plan-state", READER, READER_PW);
            assertEquals(503, reply.status());
            assertEquals("PERSISTENCE_UNAVAILABLE", reply.code());
        } finally {
            server.close();
        }
        assertFalse(PlanStoreHttpServer.accepts(PlanStoreHttpServer.loopback(), port));
        assertThat(server.threads()).isEmpty();
        assertThat(threads).allMatch(name -> PlanStoreHttpServer.threadsNamed(name).isEmpty());
        assertTrue(PlanStoreHttpServer.bindable(port));
    }

    @Test void aPortAlreadyInUseFailsStartupWithoutTakingItOver() throws Exception {
        try (var blocker = new ServerSocket()) {
            blocker.bind(new InetSocketAddress(PlanStoreHttpServer.loopback(), 0));
            int port = blocker.getLocalPort();
            var settings = settings(s -> s.put("server.port", Integer.toString(port)));
            var failure = assertThrows(Throwable.class, () -> PlanStoreHttpServer.start(settings, new PlanStoreTestIdentities(), null).close());
            assertTrue(chain(failure).contains(PortInUseException.class.getSimpleName()) || hasCause(failure, PortInUseException.class), chain(failure));
            assertThat(PlanStoreHttpServer.connectorThreads(port)).isEmpty();
            assertTrue(blocker.isBound() && !blocker.isClosed(), "the other listener keeps its port");
        }
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        for (var t = failure; t != null; t = t.getCause()) if (type.isInstance(t)) return true;
        return false;
    }

    @Test void aNonLoopbackOrForwardedBindIsRefusedBeforeAnythingListens() {
        for (var address : new String[] {"0.0.0.0", "localhost", "::"}) {
            var failure = refusedAt(PlanStoreHttpServer.freePort(), settings(s -> s.put("server.address", address)), new PlanStoreTestIdentities());
            assertThat(chain(failure)).as(address).contains("loopback");
        }
        var forwarded = refusedAt(PlanStoreHttpServer.freePort(), settings(s -> s.put("server.forward-headers-strategy", "native")),
                new PlanStoreTestIdentities());
        assertThat(chain(forwarded)).contains("forward");
    }

    /** Refused before the listener opens, and for the stated reason (the root cause of the startup failure). */
    private static void refusedFor(String reason, Consumer<Map<String, String>> change,
                                   ApplicationContextInitializer<ConfigurableApplicationContext> env) {
        var failure = refusedAt(PlanStoreHttpServer.freePort(), settings(change), env);
        var root = failure;
        while (root.getCause() != null) root = root.getCause();
        assertThat(root.getMessage()).as(chain(failure)).contains(reason);
    }

    @Test void misconfigurationsAreRefusedBeforeTheListenerOpens() {
        var identities = new PlanStoreTestIdentities();
        refusedFor("requires a Thin JDBC URL", s -> s.put("SCHEDULER_ORACLE_WRITER_URL", "jdbc:h2:mem:not-oracle"), identities);
        refusedFor("dedicated test writer account", s -> s.put("SCHEDULER_ORACLE_WRITER_USERNAME", "HEALTH_CHECK"), identities);
        refusedFor("dedicated test writer account", s -> s.put("SCHEDULER_ORACLE_WRITER_USERNAME", "HEALTH_CHECK_TEST"), identities);
        refusedFor("dedicated test writer account", s -> s.put("SCHEDULER_ORACLE_WRITER_USERNAME", "SYNTHETIC_READER"), identities);
        refusedFor("Missing plan-store setting SCHEDULER_ORACLE_WRITER_PASSWORD", s -> s.put("SCHEDULER_ORACLE_WRITER_PASSWORD", ""), identities);
        refusedFor("incompatible with profile", s -> s.put("SCHEDULER_ORACLE_SCHEMA", "HEALTH_CHECK"), identities);
        refusedFor("cannot run with the synthetic demos", s -> s.put("V2_SCHEDULER_DEMO_ENABLED", "true"), identities);
        refusedFor("cannot run with the synthetic demos", s -> s.put("V2_DRAFT_SESSION_WRITE_ENABLED", "true"), identities);
        // The integrated demo brings its own second DataSource; the context fails on that before the plan-store guard runs.
        refusedAt(PlanStoreHttpServer.freePort(), settings(s -> s.put("V2_SCHEDULER_INTEGRATED_ENABLED", "true")), identities);
        // No write account in the environment: the write chain refuses to start.
        refusedFor("plan-store write account requires", s -> { }, readOnlyIdentity());
    }

    @Test void withoutTheSwitchTheApiDoesNotExistOnTheListener() {
        var settings = settings(s -> s.put("HC_PLANSTORE_ORACLE_ENABLED", "false"));
        var server = PlanStoreHttpServer.start(settings, new PlanStoreTestIdentities(), null);
        try {
            assertEquals(0, server.context().getBeanNamesForType(OraclePlanStoreApiService.class).length);
            assertFalse(server.context().containsBean("planStoreWriteChain"));
            var client = new PlanStoreHttpClient(server.port());
            assertThat(client.get("/api/v2/sessions/1/plan-state", READER, READER_PW).status()).isIn(403, 404);
            assertThat(client.get(PlanStoreHttpClient.CSRF_PATH, READER, READER_PW).status()).isIn(403, 404);
        } finally {
            server.close();
        }
    }
}
