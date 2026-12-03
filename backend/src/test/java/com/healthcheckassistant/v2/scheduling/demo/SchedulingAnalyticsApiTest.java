package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = DynamicDemoApiTest.DemoEnvironment.class)
@Import({SchedulingAnalyticsApiTest.Fixtures.class, AnalyticsDisabledApiTest.DataSourceFixture.class})
class SchedulingAnalyticsApiTest {
    static final String DEMO = "/api/v2/scheduler-demo";
    static final String API = DEMO + "/analytics";
    private static final String ORIGIN = "http://127.0.0.1:5173";
    private static final String TEN_WARM = """
            {"scenarioId":"integrated-scale-010","mode":"WARM"}
            """;
    private static final String TEN_WARM_15 = """
            {"scenarioId":"integrated-scale-010","mode":"WARM","solverBudgetSec":15}
            """;
    private static final String SAVED_R1 = "ten-warm-30s-r1";
    private static final String SAVED_R2 = "ten-warm-30s-r2";

    @TempDir static Path archiveDirectory;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Controls controls;

    @Test void requiresLocalAuthenticationRolesAndCsrfWithoutChangingLegacyCatalog() throws Exception {
        mvc.perform(get(API + "/scenarios")).andExpect(status().isUnauthorized());
        mvc.perform(get(API + "/saved").with(user("test-reader").roles("V2_READ")))
                .andExpect(status().isForbidden());
        mvc.perform(get(API + "/scenarios").with(httpBasic(USERNAME, PASSWORD))
                        .with(request -> { request.setRemoteAddr("192.0.2.9"); return request; }))
                .andExpect(status().isForbidden());
        mvc.perform(get(API + "/scenarios").with(httpBasic(USERNAME, PASSWORD))
                        .header("Origin", "http://127.0.0.1:5174"))
                .andExpect(status().isForbidden());
        mvc.perform(post(API + "/jobs").with(httpBasic(USERNAME, PASSWORD)).header("Origin", ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON).content(TEN_WARM))
                .andExpect(status().isForbidden());
        var scenarios = read(mvc.perform(get(API + "/scenarios").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.length()").value(4)).andReturn().getResponse().getContentAsByteArray());
        assertEquals(List.of(10, 30, 50, 100), scenarios.valueStream().map(row -> row.path("visitCount").asInt()).toList());
        assertEquals(List.of(5, 10, 20, 90), scenarios.valueStream().map(row -> row.path("solverBudgetSec").asInt()).toList());
        assertEquals(List.of(5, 15, 20, 30, 60, 90),
                scenarios.get(2).path("allowedSolverBudgetsSec").valueStream().map(JsonNode::asInt).toList());
        mvc.perform(get(DEMO + "/scenarios").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(5));
    }

    @Test void rejectsCallerFactsInvalidModesAndUnknownSelectors() throws Exception {
        var token = csrf();
        for (String invalid : List.of(
                "{\"scenarioId\":\"integrated-scale-010\",\"mode\":\"WARM\",\"constraints\":[]}",
                "{\"scenarioId\":\"integrated-scale-010\",\"mode\":\"LUKEWARM\"}",
                "{\"scenarioId\":\"integrated-scale-010\",\"mode\":\"COLD\",\"mode\":\"WARM\"}")) {
            mvc.perform(command(invalid, token)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        mvc.perform(command(TEN_WARM_15.replace("15", "180"), token)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SOLVER_BUDGET_UNSUPPORTED"));
        mvc.perform(command(TEN_WARM_15.replace("15", "15.0"), token)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(command("{\"scenarioId\":\"made-up-fixture\",\"mode\":\"COLD\"}", token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SCENARIO_NOT_FOUND"));
        mvc.perform(get(API + "/jobs/00000000-0000-4000-8000-000000000000").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("JOB_NOT_FOUND"));
        mvc.perform(get(API + "/saved/made-up-record").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SAVED_RESULT_NOT_FOUND"));
    }

    @Test void servesBothArchivedRunsWithTheirOriginalBudgetAndOptimumEvidence() throws Exception {
        var saved = read(mvc.perform(get(API + "/saved").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertTrue(saved.valueStream().anyMatch(row -> SAVED_R1.equals(row.path("id").asText())));
        assertTrue(saved.valueStream().anyMatch(row -> SAVED_R2.equals(row.path("id").asText())));
        for (String id : List.of(SAVED_R1, SAVED_R2)) {
            var report = read(mvc.perform(get(API + "/saved/" + id).with(httpBasic(USERNAME, PASSWORD)))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.source").value("SAVED"))
                    .andExpect(jsonPath("$.mode").value("WARM"))
                    .andExpect(jsonPath("$.baseline.metrics.maxWaitingSec").value(1890))
                    .andExpect(jsonPath("$.solverLimits.wallTimeSec").value(30))
                    .andExpect(jsonPath("$.solverLimits.randomSeed").value(1))
                    .andExpect(jsonPath("$.solverLimits.numWorkers").value(1))
                    .andReturn().getResponse().getContentAsByteArray());
            assertFalse(report.path("recordedAt").asText().isBlank());
            var result = report.path("strategies").valueStream()
                    .filter(row -> "MIN_MAX_WAITING_TIME".equals(row.path("strategy").asText())).findFirst().orElseThrow();
            boolean optimal = id.equals(SAVED_R2);
            assertEquals(optimal ? "OPTIMAL" : "FEASIBLE", result.path("solverStatus").asText());
            assertEquals(optimal ? 900 : 993, result.path("objectiveValue").asInt());
            assertEquals(optimal, result.path("optimalityProven").asBoolean());
            assertEquals("PASSED", result.path("javaValidation").asText());
            assertEquals("PASSED", result.path("hardConstraintValidation").asText());
            assertTrue(result.path("assignments").size() > 0);
            if (optimal) {
                assertEquals(52.38, result.at("/improvementPercent/maxWaitingSec").asDouble(), 0.005);
                assertEquals(27.440, result.path("runtimeSec").asDouble(), 0.0005);
                assertEquals(result.path("objectiveValue"), result.path("bestBound"));
            }
        }
    }

    @Test void refusesAnOptimalClaimWithoutMatchingIndependentlyVerifiedEvidence() {
        var row = json.createObjectNode().put("solverStatus", "OPTIMAL").put("optimalityProven", true)
                .put("javaValidation", "PASSED").put("hardConstraintValidation", "PASSED")
                .put("objectiveValue", "900").put("bestBound", "899").put("relativeGap", "0.001");
        row.putObject("metrics");
        SchedulingAnalyticsService.limitOptimalClaim(row);
        assertEquals("OPTIMAL", row.path("reportedSolverStatus").asText());
        assertEquals("FEASIBLE", row.path("solverStatus").asText());
        assertFalse(row.path("optimalityProven").asBoolean());
    }

    @Test void keepsArchivedNegativeImprovementSeparateFromTheFallback() throws Exception {
        var response = read(mvc.perform(get(API + "/saved/ten-cold-5s").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        var strategy = response.path("strategies").valueStream()
                .filter(row -> "MIN_TOTAL_WAITING_TIME".equals(row.path("strategy").asText())).findFirst().orElseThrow();
        assertEquals("FEASIBLE", strategy.path("solverStatus").asText());
        assertEquals(10145, strategy.path("objectiveValue").asInt());
        assertEquals(-51.305, strategy.at("/improvementPercent/totalWaitingSec").asDouble(), 0.001);
        assertEquals("GENERAL_DISPATCH", strategy.at("/selected/source").asText());
        assertEquals(6705, strategy.at("/selected/objective").asInt());
        assertFalse(strategy.path("assignments").equals(strategy.at("/selected/assignments")));
    }

    @Test void reportsRealWorkUnitsDeduplicatesAndKeepsFallbackSeparateFromSolverFailures() throws Exception {
        var token = csrf();
        String id = submit(TEN_WARM_15, token).path("id").asText();
        try {
            assertTrue(controls.entered.await(8, TimeUnit.SECONDS));
            var running = job(id);
            assertEquals("RUNNING", running.path("status").asText());
            assertEquals(1, running.path("completedCount").asInt());
            assertEquals(5, running.path("totalCount").asInt());
            assertEquals("MIN_TOTAL_WAITING_TIME", running.path("activity").asText());
            assertEquals(15, running.path("solverBudgetSec").asInt());
            assertTrue(running.path("elapsedSec").isNumber());
            assertTrue(running.path("report").isNull());

            assertEquals(id, submit(TEN_WARM_15, token).path("id").asText());
            mvc.perform(command(TEN_WARM, token)).andExpect(status().isTooManyRequests());
            mvc.perform(saveCommand(id, token)).andExpect(status().isConflict());
            mvc.perform(command("{\"scenarioId\":\"integrated-scale-010\",\"mode\":\"COLD\"}", token))
                    .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("ANALYTICS_BUSY"));
            mvc.perform(get(API + "/jobs/" + id).with(user("other-owner").roles("V2_READ", "V2_PREVIEW")))
                    .andExpect(status().isNotFound());
        } finally {
            controls.release.countDown();
        }
        var finished = await(id);
        assertEquals("COMPLETED", finished.path("status").asText(), finished::toString);
        assertEquals(5, finished.path("completedCount").asInt());
        assertEquals("LIVE", finished.at("/report/source").asText());
        assertEquals("PASSED", finished.at("/report/baseline/javaValidation").asText());
        assertEquals(1890, finished.at("/report/baseline/metrics/maxWaitingSec").asInt());
        var strategies = finished.at("/report/strategies");
        assertEquals(4, strategies.size());
        assertEquals("UNKNOWN", strategies.get(0).path("solverStatus").asText());
        assertEquals("TIMEOUT", strategies.get(1).path("solverStatus").asText());
        assertEquals("SOLVER_TIMEOUT", strategies.get(1).path("errorCode").asText());
        for (var result : strategies) {
            assertEquals("GENERAL_DISPATCH", result.at("/selected/source").asText());
            assertTrue(result.at("/selected/assignments").size() > 0);
            assertFalse(result.path("optimalityProven").asBoolean());
            assertTrue(result.path("objectiveValue").isNull());
            assertTrue(result.path("metrics").isNull());
            assertTrue(result.path("improvementPercent").isEmpty());
            assertTrue(result.path("assignments").isEmpty());
        }
        assertEquals(4, controls.calls.get());
        assertEquals(15, finished.at("/report/solverLimits/wallTimeSec").asInt());
        assertTrue(finished.at("/report/elapsedSec").asDouble() > 0);
        assertNotEquals(new SchedulingAnalyticsCatalog(archiveDirectory).scenario("integrated-scale-010").evidence().inputHash(),
                finished.at("/report/inputHash").asText());
        mvc.perform(post(API + "/jobs/" + id + "/save").with(httpBasic(USERNAME, PASSWORD)).header("Origin", ORIGIN))
                .andExpect(status().isForbidden());
        mvc.perform(post(API + "/jobs/" + id + "/save").with(user("other-owner").roles("V2_READ", "V2_PREVIEW"))
                        .header("Origin", ORIGIN).cookie(token.cookie()).header("X-HC-SCHEDULER-CSRF", token.token()))
                .andExpect(status().isNotFound());
        var saved = read(mvc.perform(saveCommand(id, token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals("live-" + id, saved.path("id").asText());
        mvc.perform(saveCommand(id, token)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value("live-" + id));
        mvc.perform(get(API + "/saved/live-" + id).with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.source").value("SAVED"))
                .andExpect(jsonPath("$.originalSource").value("LIVE"))
                .andExpect(jsonPath("$.solverLimits.wallTimeSec").value(15));
        String rerun = submit(TEN_WARM, token).path("id").asText();
        assertNotEquals(id, rerun);
        assertEquals("COMPLETED", await(rerun).path("status").asText());
    }

    @Test void finishesAJobWithDiagnosticsWhenNeitherDispatchNorSolverProducesAPlan() throws Exception {
        JsonNode submitted = submit("{\"scenarioId\":\"integrated-scale-030\",\"mode\":\"COLD\"}", csrf());
        var finished = await(submitted.path("id").asText());
        assertEquals("FAILED", finished.path("status").asText(), finished::toString);
        assertEquals("ANALYTICS_NO_VERIFIED_RESULT", finished.path("errorCode").asText());
        assertEquals("TIMEOUT", finished.at("/report/baseline/status").asText());
        assertEquals("SOLVER_ERROR", finished.at("/report/strategies/0/solverStatus").asText());
        assertEquals("NONE", finished.at("/report/strategies/0/selected/source").asText());
    }

    private record Csrf(Cookie cookie, String token) {}

    private Csrf csrf() throws Exception {
        var response = mvc.perform(get(DEMO + "/csrf").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Csrf(response.getCookie("HC_V2_SCHEDULER_CSRF"),
                read(response.getContentAsByteArray()).path("token").asText());
    }

    private MockHttpServletRequestBuilder command(String body, Csrf csrf) {
        return post(API + "/jobs").with(httpBasic(USERNAME, PASSWORD)).header("Origin", ORIGIN)
                .cookie(csrf.cookie()).header("X-HC-SCHEDULER-CSRF", csrf.token())
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder saveCommand(String id, Csrf csrf) {
        return post(API + "/jobs/" + id + "/save").with(httpBasic(USERNAME, PASSWORD)).header("Origin", ORIGIN)
                .cookie(csrf.cookie()).header("X-HC-SCHEDULER-CSRF", csrf.token());
    }

    private JsonNode submit(String body, Csrf csrf) throws Exception {
        return read(mvc.perform(command(body, csrf)).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode job(String id) throws Exception {
        return read(mvc.perform(get(API + "/jobs/" + id).with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode await(String id) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        do {
            var result = job(id);
            if (List.of("COMPLETED", "FAILED").contains(result.path("status").asText())) return result;
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        return fail("Analytics job did not reach a terminal state");
    }

    private JsonNode read(byte[] bytes) throws IOException { return json.readTree(bytes); }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean Controls analyticsControls(ObjectMapper json) { return new Controls(json); }

        @Bean @Primary SchedulingAnalyticsService testSchedulingAnalyticsService(ObjectMapper json, Controls controls) {
            SolverAdapter unavailable = (request, budget) -> { throw new SolverAdapter.Unavailable(); };
            return new SchedulingAnalyticsService(new SchedulingAnalyticsCatalog(archiveDirectory), controls::baseline,
                    unavailable, controls::warm, json);
        }
    }

    private static final class Controls {
        private final ObjectMapper json;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicInteger calls = new AtomicInteger();

        Controls(ObjectMapper json) { this.json = json; }

        byte[] baseline(byte[] input, Duration budget) throws IOException, TimeoutException {
            var request = json.readTree(input);
            if (request.at("/payload/visits").size() != 10) throw new TimeoutException();
            try (var stream = new ClassPathResource("scheduler-analytics-saved/" + SAVED_R1 + ".json").getInputStream()) {
                var source = json.readTree(stream).path("baseline");
                var proposal = json.createObjectNode().put("status", "COMPLETE")
                        .put("inputHash", request.path("inputHash").asText());
                for (String key : List.of("assignments", "omissions", "unassignedTaskIds")) {
                    proposal.set(key, source.path(key));
                }
                return json.writeValueAsBytes(proposal);
            }
        }

        byte[] warm(byte[] input, Duration budget) throws IOException, TimeoutException, InterruptedException {
            var envelope = json.readTree(input);
            var request = envelope.path("request");
            assertFalse(request.isMissingNode(), "warm job must send the request envelope");
            assertFalse(envelope.path("assignments").isEmpty(), "warm job must send a verified dispatcher hint");
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) throw new TimeoutException();
            }
            if ("MIN_TOTAL_WAITING_TIME".equals(request.at("/policy/strategy").asText())) {
                return unknownReply(request);
            }
            throw new TimeoutException();
        }

        private byte[] unknownReply(JsonNode request) throws IOException {
            var response = (ObjectNode) json.readTree("""
                    {"contractVersion":"hc-scheduler-offline/0.3","publishStatus":"NOT_PUBLISHED","result":{
                      "resultStatus":"UNKNOWN","solver":{"solveStatus":"UNKNOWN","terminationReason":"UNSPECIFIED",
                        "engine":"CP-SAT","engineVersion":"test-unknown","objectiveValue":null,"bestBound":null,
                        "relativeGap":null,"gapFormula":"ABS_OBJ_BOUND_OVER_MAX_1_ABS_OBJ","components":[],
                        "diagnostics":{"wallTimeSec":"0.01","deterministicTime":null,"terminationEvidence":null}},
                      "pythonCheck":{"status":"NOT_RUN","violations":[]},"javaValidation":{"status":"NOT_RUN"},
                      "acceptanceStatus":"PENDING_JAVA_VALIDATION","publishStatus":"NOT_PUBLISHED",
                      "assignments":[],"omissions":[],"failure":null,"issues":[],"isOfficialSchedule":false}}
                    """);
            response.set("requestHash", request.path("requestHash"));
            var source = request.path("input");
            var result = (ObjectNode) response.path("result");
            for (String key : List.of("contractVersion", "hashProfile", "correlationId", "snapshotId", "snapshotHash", "inputHash")) {
                result.set(key, source.path(key));
            }
            var run = result.putObject("run");
            for (String key : List.of("runId", "sessionId", "rulesetId", "parentRunId")) {
                run.set(key, source.at("/payload/run/" + key));
            }
            run.set("baseStateRev", source.at("/payload/session/stateRev"));
            run.set("calRev", source.at("/payload/calendar/calRev"));
            run.put("baseRevisionHash", SchedulerContractHashes.baseRevisionHash(source.path("payload")));
            ((ObjectNode) result.at("/solver/diagnostics")).set("limits", source.at("/payload/run/solverLimits"));
            return json.writeValueAsBytes(response);
        }
    }
}

@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "V2_SCHEDULER_DEMO_ENABLED=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = V2TestEnvironmentInitializer.class)
@Import(AnalyticsDisabledApiTest.DataSourceFixture.class)
class AnalyticsDisabledApiTest {
    @Autowired MockMvc mvc;

    @Test void springPropertyAloneCannotEnableAnalytics() throws Exception {
        mvc.perform(get(SchedulingAnalyticsApiTest.API + "/scenarios").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class DataSourceFixture {
        @Bean JdbcTemplate jdbcTemplate() {
            return new JdbcTemplate(new DriverManagerDataSource());
        }
    }
}
