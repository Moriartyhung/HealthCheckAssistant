package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = DynamicDemoApiTest.DemoEnvironment.class)
@Import(DynamicDemoApiTest.Fixtures.class)
class DynamicDemoApiTest {
    private static final String BASE = "/api/v2/scheduler-demo";
    private static final String STRATEGY = "MIN_MAKESPAN";
    private static final String ORIGIN = "http://127.0.0.1:5173";
    private static final String TOKEN = "X-HC-SCHEDULER-CSRF";
    private static final String RUN = "X-HC-Scheduler-Baseline-Run";
    private static final String REVISION = "X-HC-Scheduler-Baseline-Revision";
    private static final String SNAPSHOT = "X-HC-Scheduler-Snapshot";
    private static final String VISIT = "X-HC-Scheduler-Visit";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Controls controls;

    @BeforeEach void reset() { controls.reset(); }

    @Test void listsVersionedSyntheticMetadataAlongsideLegacyCatalog() throws Exception {
        mvc.perform(get(BASE + "/dynamic/scenarios").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[0].id").value("routine"))
                .andExpect(jsonPath("$[0].steps[0].snapshotHash").isString())
                .andExpect(jsonPath("$[0].steps[0].visitAliases[0]").value("SYN-V1"))
                .andExpect(jsonPath("$[0].steps[0].input").doesNotExist());
        mvc.perform(get(BASE + "/scenarios").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5));
    }

    @Test void integratedWorkflowIsOffByDefaultEvenWhenStage05IsEnabled() throws Exception {
        mvc.perform(get(BASE + "/integrated").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound());
    }

    @Test void enforcesRolesLoopbackOriginAndCsrf() throws Exception {
        var step = label("routine", "after-first");
        var token = csrf();
        mvc.perform(get(BASE + "/dynamic/scenarios")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get(BASE + "/dynamic/scenarios").with(user("read-only").roles("V2_READ")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(BASE + "/dynamic/scenarios").with(httpBasic(USERNAME, PASSWORD))
                        .header("X-Forwarded-For", "127.0.0.1")
                        .with(request -> { request.setRemoteAddr("192.0.2.8"); return request; }))
                .andExpect(status().isForbidden());
        mvc.perform(command("routine", "after-first", STRATEGY, step, null))
                .andExpect(status().isForbidden());
        mvc.perform(command("routine", "after-first", STRATEGY, step, new Csrf(token.cookie(), "wrong")))
                .andExpect(status().isForbidden());
        mvc.perform(command("routine", "after-first", STRATEGY, step, token)
                        .with(request -> { request.removeHeader("Origin"); request.addHeader("Origin", "https://example.invalid"); return request; }))
                .andExpect(status().isForbidden());
        assertEquals(0, controls.calls.get());
    }

    @Test void enforcesSelectorsAndExpectedVersionsBeforeSolving() throws Exception {
        var step = label("routine", "after-first");
        var token = csrf();
        mvc.perform(command("routine", "after-first", STRATEGY, step, token)
                        .contentType("application/json").content("{\"tasks\":[],\"dataClass\":\"FORMAL\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(command("routine", "after-first", STRATEGY, step, token).queryParam("path", "local"))
                .andExpect(status().isBadRequest());
        mvc.perform(command("routine", "after-first", "arbitrary", step, token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(command("formal-oracle", "after-first", STRATEGY, step, token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SCENARIO_NOT_FOUND"));
        mvc.perform(command("routine", "unlisted", STRATEGY, step, token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STEP_NOT_FOUND"));
        mvc.perform(command("routine", "after-first", STRATEGY, step, token)
                        .with(request -> { request.removeHeader(VISIT); request.addHeader(VISIT, "SYN-UNKNOWN"); return request; }))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"));
        mvc.perform(command("routine", "after-first", STRATEGY, step, token).header(REVISION, "duplicate"))
                .andExpect(status().isBadRequest());
        mvc.perform(command("routine", "after-first", STRATEGY, step, token)
                        .with(request -> { request.removeHeader(SNAPSHOT); request.addHeader(SNAPSHOT, "0".repeat(64)); return request; }))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_SNAPSHOT"));
        assertEquals(0, controls.calls.get());
    }

    @Test void readsTheOriginalNextStationWithoutCallingSolver() throws Exception {
        mvc.perform(versioned(get(BASE + "/scenarios/routine/steps/after-first/baseline-next/SYN-V1")
                        .with(httpBasic(USERNAME, PASSWORD)), label("routine", "after-first")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.next.source").value("BASELINE_PLAN"))
                .andExpect(jsonPath("$.next.stop.checkpointId").value("S2"))
                .andExpect(jsonPath("$.next.stop.occurrenceNo").value(2))
                .andExpect(jsonPath("$.next.publicationStatus").value("NOT_PUBLISHED"));
        assertEquals(0, controls.calls.get());
    }

    @Test @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void realSolverReturnsVerifiedComparisonAndSeparatesStrategiesAndSteps() throws Exception {
        var step = label("routine", "after-first");
        var token = csrf();
        String id = submit("routine", "after-first", STRATEGY, step, token);
        var result = await(id).path("result");
        var comparison = result.path("comparison");
        assertEquals("CANDIDATE_READY", result.path("outcome").asText());
        assertEquals("OPTIMAL", result.path("solverStatus").asText());
        assertEquals("PASSED", result.path("javaValidation").asText());
        assertEquals("NOT_PUBLISHED", result.path("publicationStatus").asText());
        assertEquals("S2", result.at("/baselineNext/stop/checkpointId").asText());
        assertEquals("S1", result.at("/candidateNext/stop/checkpointId").asText());
        assertEquals(2, result.at("/candidateNext/stop/occurrenceNo").asInt());
        assertEquals(70, comparison.at("/candidate/metrics/objectiveScore").asInt());
        assertEquals(step.snapshotHash(), comparison.at("/versions/snapshotHash").asText());
        assertEquals(step.baselineRunId(), comparison.at("/versions/baselineRunId").asText());
        assertEquals(comparison.at("/versions/candidateRevision"), result.at("/candidateNext/versions/candidateRevision"));
        assertEquals(comparison.at("/candidate/byVisit/0/assignments/0"), comparison.at("/candidate/byStation/0/assignments/0"));
        assertEquals("COMPLETED_SINCE_BASELINE", comparison.at("/changes/0/status").asText());
        assertEquals("POLICY_UNRESOLVED", result.at("/t11/findings/0/dynamicScoring").asText());
        assertEquals("FOOD_INTAKE_OBSERVED", result.at("/t11/findings/0/evidence").asText());
        assertEquals(id, submit("routine", "after-first", STRATEGY, step, token));
        String second = submit("routine", "after-first", "MIN_TOTAL_WAITING_TIME", step, token);
        assertNotEquals(id, second);
        assertEquals("MIN_TOTAL_WAITING_TIME", await(second).path("strategy").asText());
        String other = submit("routine", "capacity-drop", STRATEGY, label("routine", "capacity-drop"), token);
        assertNotEquals(id, other);
        var capacity = await(other).path("result");
        assertFalse(capacity.at("/comparison/baseline/feasible").asBoolean());
        assertFalse(capacity.at("/comparison/metricsComparable").asBoolean());
        assertEquals("CAPACITY_EXCEEDED", capacity.at("/comparison/baseline/issues/0/code").asText());
        assertEquals("BASELINE_INVALID", capacity.at("/baselineNext/status").asText());
    }

    @ParameterizedTest
    @CsvSource({"missing-location,DATA_INCOMPLETE", "queue-policy,POLICY_UNRESOLVED",
            "occupancy-conflict,FIXED_ASSIGNMENT_CONFLICT", "infeasible,INFEASIBLE", "expired-observation,STALE_SNAPSHOT"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void returnsTypedBusinessRejections(String step, String expected) throws Exception {
        var job = await(submit("edge-cases", step, STRATEGY, label("edge-cases", step), csrf()));
        assertRejected(job, expected);
        if ("FIXED_ASSIGNMENT_CONFLICT".equals(expected)) {
            assertEquals("S1", job.at("/result/capacityConflict/checkpointId").asText());
            assertEquals(60, job.at("/result/capacityConflict/startSec").asInt());
            assertEquals(70, job.at("/result/capacityConflict/endSec").asInt());
        }
    }

    @ParameterizedTest
    @CsvSource({"UNAVAILABLE,SOLVER_ERROR", "TIMEOUT,SOLVER_TIMEOUT", "INVALID,CHECK_FAILED"})
    void transportAndParseFailuresAreSafe(String mode, String expected) throws Exception {
        controls.mode = mode;
        assertRejected(await(submit("routine", "manual-lock", STRATEGY, label("routine", "manual-lock"), csrf())), expected);
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,UNKNOWN", "FORGED_ASSIGNMENT,CHECK_FAILED", "FORGED_METRICS,CHECK_FAILED",
            "REVOKED,ACCESS_DENIED"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void rejectsUntrustedSolverProposals(String mode, String expected) throws Exception {
        controls.mode = mode;
        var job = await(submit("routine", "manual-lock", STRATEGY, label("routine", "manual-lock"), csrf()));
        assertRejected(job, expected);
        if ("UNKNOWN".equals(expected)) assertEquals("UNKNOWN", job.at("/result/solverStatus").asText());
        if ("CHECK_FAILED".equals(expected)) assertEquals("FAILED", job.at("/result/javaValidation").asText());
    }

    @ParameterizedTest
    @CsvSource({"observations", "policy"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void versionsChangingDuringSolveAndBeforePollInvalidateTheCandidate(String kind) throws Exception {
        String name = "manual-lock";
        var original = controls.original.get("routine", name);
        controls.next = modified(original, kind, "2");
        controls.mode = "CHANGE";
        var token = csrf();
        String staleId = submit("routine", name, STRATEGY, original.label(), token);
        assertRejected(await(staleId), "STALE_SNAPSHOT");
        mvc.perform(command("routine", name, STRATEGY, original.label(), token))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_SNAPSHOT"));
        controls.mode = "REAL";
        String freshId = submit("routine", name, STRATEGY, controls.next.label(), token);
        assertNotEquals(staleId, freshId);
        assertEquals("CANDIDATE_READY", await(freshId).at("/result/outcome").asText());
        controls.replacement = modified(controls.next, kind, "3");
        assertRejected(await(freshId), "STALE_SNAPSHOT");
    }

    @ParameterizedTest
    @CsvSource({"routine,after-first,CANDIDATE_READY", "edge-cases,infeasible,INFEASIBLE"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void candidateAndInfeasibilityExpireBeforeJobTtl(String scene, String id, String outcome) throws Exception {
        var step = label(scene, id);
        var token = csrf();
        String jobId = submit(scene, id, STRATEGY, step, token);
        assertEquals(outcome, await(jobId).at("/result/outcome").asText());
        controls.tick.addAndGet(Duration.ofSeconds(step.evidenceValidUntilSec() - step.replanAtSec()).toNanos());
        assertRejected(await(jobId), "STALE_SNAPSHOT");
        controls.tick.addAndGet(Duration.ofSeconds(5).toNanos());
        String replay = submit(scene, id, STRATEGY, step, token);
        assertNotEquals(jobId, replay);
        assertEquals(outcome, await(replay).at("/result/outcome").asText());
    }

    @Test void ownsJobsDeduplicatesCapsConcurrencyAcrossModesAndExpires() throws Exception {
        controls.mode = "BLOCK";
        var step = label("routine", "manual-lock");
        var token = csrf();
        String id = submit("routine", "manual-lock", STRATEGY, step, token);
        try {
            assertTrue(controls.entered.await(5, TimeUnit.SECONDS));
            assertEquals(id, submit("routine", "manual-lock", STRATEGY, step, token));
            mvc.perform(command("routine", "manual-lock", "MIN_MAX_WAITING_TIME", step, token))
                    .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("SCHEDULER_BUSY"));
            mvc.perform(post(BASE + "/scenarios/three-visits/runs/" + STRATEGY).with(httpBasic(USERNAME, PASSWORD))
                            .header("Origin", ORIGIN).cookie(token.cookie()).header(TOKEN, token.token()))
                    .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("SCHEDULER_BUSY"));
            mvc.perform(get(BASE + "/dynamic/jobs/" + id).with(user("other-owner").roles("V2_READ", "V2_PREVIEW")))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("JOB_NOT_FOUND"));
            mvc.perform(get(BASE + "/jobs/" + id).with(httpBasic(USERNAME, PASSWORD)))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("JOB_NOT_FOUND"));
        } finally {
            controls.release.countDown();
        }
        assertRejected(await(id), "SOLVER_ERROR");
        controls.tick.addAndGet(Duration.ofMinutes(15).toNanos());
        mvc.perform(get(BASE + "/dynamic/jobs/" + id).with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("JOB_NOT_FOUND"));
    }

    @Test void capsRetainedDynamicJobsAtSixteenWithoutChangingLegacyRoutes() throws Exception {
        controls.mode = "UNAVAILABLE";
        var token = csrf();
        var ids = new java.util.ArrayList<String>();
        for (String step : java.util.List.of("after-first", "manual-lock", "in-progress", "capacity-drop", "late-arrival")) {
            for (String strategy : SchedulerDemoService.STRATEGIES) {
                String id = submit("routine", step, strategy, label("routine", step), token);
                ids.add(id);
                assertRejected(await(id), "SOLVER_ERROR");
                if (ids.size() == 17) break;
            }
            if (ids.size() == 17) break;
        }
        mvc.perform(get(BASE + "/dynamic/jobs/" + ids.get(0)).with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("JOB_NOT_FOUND"));
        assertRejected(await(ids.get(1)), "SOLVER_ERROR");
    }

    private DynamicDemoCatalog.StepLabel label(String scene, String step) { return controls.original.get(scene, step).label(); }

    private DynamicDemoCatalog.Step modified(DynamicDemoCatalog.Step step, String kind, String revision) throws Exception {
        var request = (ObjectNode) json.readTree(step.request(STRATEGY).input());
        ((ObjectNode) request.at("/payload/facts/revisionVector")).put(kind, revision);
        for (var row : request.at("/payload/facts/sources")) {
            if (kind.equals(row.path("kind").asText())) ((ObjectNode) row).put("revision", revision);
        }
        var sealed = (ObjectNode) json.readTree(DynamicReplanFlow.prepare(SchedulerContractHashes.canonical(request)));
        return new DynamicDemoCatalog.Step(step.label().id(), step.label().label(), sealed, NullNode.instance);
    }

    private static void assertRejected(JsonNode job, String code) {
        assertEquals(code, job.at("/result/errorCode").asText());
        assertEquals("NOT_PUBLISHED", job.at("/result/publicationStatus").asText());
        assertTrue(job.at("/result/candidateNext").isNull());
        assertTrue(job.at("/result/comparison").isNull());
        assertTrue(job.at("/result/t11").isNull());
    }

    private record Csrf(Cookie cookie, String token) {}
    private Csrf csrf() throws Exception {
        var response = mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Csrf(response.getCookie("HC_V2_SCHEDULER_CSRF"),
                json.readTree(response.getContentAsByteArray()).path("token").asText());
    }

    private String submit(String scene, String step, String strategy, DynamicDemoCatalog.StepLabel label, Csrf token)
            throws Exception {
        var response = mvc.perform(command(scene, step, strategy, label, token)).andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.publicationStatus").value("NOT_PUBLISHED")).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("id").asText();
    }

    private JsonNode await(String id) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(16).toNanos();
        do {
            var response = mvc.perform(get(BASE + "/dynamic/jobs/" + id).with(httpBasic(USERNAME, PASSWORD)))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn().getResponse();
            JsonNode job = json.readTree(response.getContentAsByteArray());
            if ("COMPLETED".equals(job.path("status").asText())) return job;
            Thread.sleep(25);
        } while (System.nanoTime() < end);
        return fail("Dynamic work did not finish");
    }

    private static MockHttpServletRequestBuilder command(String scene, String step, String strategy,
                                                         DynamicDemoCatalog.StepLabel label, Csrf token) {
        var request = versioned(post(BASE + "/scenarios/" + scene + "/replans/" + step + "/" + strategy)
                .with(httpBasic(USERNAME, PASSWORD)).header("Origin", ORIGIN).header(VISIT, "SYN-V1"), label);
        return token == null ? request : request.cookie(token.cookie()).header(TOKEN, token.token());
    }

    private static MockHttpServletRequestBuilder versioned(MockHttpServletRequestBuilder request,
                                                           DynamicDemoCatalog.StepLabel step) {
        return request.header(RUN, step.baselineRunId()).header(REVISION, step.baselineRevision())
                .header(SNAPSHOT, step.snapshotHash());
    }

    public static final class DemoEnvironment implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override public void initialize(ConfigurableApplicationContext context) {
            new V2TestEnvironmentInitializer().initialize(context);
            var sources = context.getEnvironment().getPropertySources();
            String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            var current = (SystemEnvironmentPropertySource) sources.get(name);
            var values = new HashMap<>(current.getSource());
            values.put("V2_SCHEDULER_DEMO_ENABLED", "true");
            sources.replace(name, new SystemEnvironmentPropertySource(name, values));
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean JdbcTemplate jdbcTemplate() { return new JdbcTemplate(new DriverManagerDataSource()); }
        @Bean Controls controls() { return new Controls(); }
        @Bean @Primary
        DynamicDemoService testDynamicDemoService(Controls controls, SchedulerDemoWorker worker) {
            return new DynamicDemoService(controls.catalog, new DynamicRouteAnalysis(controls::solve), worker,
                    Duration.ofMinutes(15), controls.tick::get, () -> controls.authorized);
        }
    }

    static final class Controls {
        final DynamicDemoCatalog original = new DynamicDemoCatalog();
        final DynamicDemoCatalog catalog = mock(DynamicDemoCatalog.class);
        final AtomicInteger calls = new AtomicInteger();
        final AtomicLong tick = new AtomicLong();
        final SolverAdapter real = SchedulerDemoConfiguration.adapter("dynamic_analysis.py",
                System.getProperty("scheduler.dynamic.python", ""),
                Path.of("../scheduler-offline").toAbsolutePath().normalize().toString(), null);
        final ObjectMapper json = new ObjectMapper();
        volatile String mode;
        volatile boolean authorized;
        volatile DynamicDemoCatalog.Step replacement;
        volatile DynamicDemoCatalog.Step next;
        CountDownLatch entered;
        CountDownLatch release;

        Controls() {
            when(catalog.labels()).thenReturn(original.labels());
            when(catalog.get(anyString(), anyString())).thenAnswer(call -> {
                String scene = call.getArgument(0), step = call.getArgument(1);
                var changed = replacement;
                return "routine".equals(scene) && "manual-lock".equals(step) && changed != null
                        ? changed : original.get(scene, step);
            });
        }

        void reset() {
            calls.set(0);
            tick.addAndGet(Duration.ofMinutes(16).toNanos());
            mode = "REAL";
            authorized = true;
            replacement = null;
            next = null;
            entered = new CountDownLatch(1);
            release = new CountDownLatch(1);
        }

        byte[] solve(byte[] input, Duration budget)
                throws IOException, TimeoutException, InterruptedException, SolverAdapter.Unavailable {
            calls.incrementAndGet();
            String action = mode;
            if ("TIMEOUT".equals(action)) throw new TimeoutException();
            if ("INVALID".equals(action)) return "{}".getBytes(StandardCharsets.UTF_8);
            if ("BLOCK".equals(action)) {
                entered.countDown();
                release.await(5, TimeUnit.SECONDS);
                throw new SolverAdapter.Unavailable();
            }
            if ("UNAVAILABLE".equals(action)) throw new SolverAdapter.Unavailable();
            byte[] bytes = real.solve(input, budget);
            if ("CHANGE".equals(action)) replacement = next;
            if ("REVOKED".equals(action)) authorized = false;
            if (!"UNKNOWN".equals(action) && !action.startsWith("FORGED_")) return bytes;
            var reply = (ObjectNode) json.readTree(bytes);
            var proposal = (ObjectNode) reply.path("proposal");
            if ("UNKNOWN".equals(action)) {
                proposal.put("outcome", "UNKNOWN").put("solverStatus", "UNKNOWN")
                        .put("terminationReason", "UNSPECIFIED").putArray("assignments");
                reply.putNull("metrics");
            } else if ("FORGED_ASSIGNMENT".equals(action)) {
                ((ObjectNode) proposal.at("/assignments/0")).put("checkpointId", "SYN-WRONG");
            } else {
                ((ObjectNode) reply.path("metrics")).put("objectiveScore", 999);
            }
            return json.writeValueAsBytes(reply);
        }
    }
}
