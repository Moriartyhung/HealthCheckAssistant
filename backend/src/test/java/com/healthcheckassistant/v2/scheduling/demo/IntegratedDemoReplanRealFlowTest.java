package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.StreamSupport;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * V2.1 A3 with the real solver (10-visit cohort): P5 returns a verified, unpublished candidate that keeps executed slots
 * and changes nothing; P6 activates only the current server candidate with the current revision. Needs
 * -Dscheduler.dynamic.python; synthetic data only.
 */
@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true", "V2_DEMO_PLANSTORE_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = IntegratedDemoPlanStoreApiTest.Environment.class)
@Import(IntegratedDemoReplanRealFlowTest.RealSolver.class)
@DirtiesContext
class IntegratedDemoReplanRealFlowTest {
    private static final String BASE = "/api/v2/scheduler-demo";
    private static final String WEB = BASE + "/integrated";
    private static final String MOBILE = WEB + "/mobile";
    private static final String VERSION = "X-HC-Demo-Plan-Version";
    private static final String WRITER = IntegratedDemoPlanStoreApiTest.WRITER;
    private static final String WRITER_PASSWORD = IntegratedDemoPlanStoreApiTest.WRITER_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @TestConfiguration(proxyBeanMethods = false)
    static class RealSolver {
        @Bean @Primary
        IntegratedDemoService realIntegratedDemo(SchedulerDemoWorker worker) {
            String python = System.getProperty("scheduler.dynamic.python");
            String scripts = Path.of("../scheduler-offline").toAbsolutePath().normalize().toString();
            return new IntegratedDemoService(
                    SchedulerDemoConfiguration.adapter(SchedulerTestEngine.strategy(), python, scripts, null, SchedulerDemoConfiguration.INTEGRATED_LIMITS),
                    new DynamicRouteAnalysis(SchedulerDemoConfiguration.adapter(SchedulerTestEngine.dynamicAnalysis(), python, scripts, null,
                            SchedulerDemoConfiguration.INTEGRATED_LIMITS)), worker, IntegratedDemoFixture.Cohort.COHORT_10);
        }
    }

    @Test
    void p5ProposesAVerifiedCandidateAndP6ActivatesOnlyTheCurrentOne() throws Exception {
        mvc.perform(webCommand("/initial")).andExpect(status().isAccepted());
        var candidate = awaitWeb("INITIAL_RUNNING", Duration.ofSeconds(120));
        assertEquals("INITIAL_READY", candidate.path("status").asText(), candidate::toString);
        assertJob(candidate.path("progress"), "INITIAL", "CANDIDATE_READY");
        var applied = read(mvc.perform(webCommand("/apply").header(VERSION, candidate.path("candidateVersion").asText()))
                .andExpect(status().isOk()));
        String session = IntegratedDemoPlanStoreTest.FIXTURE.sessionId;
        var csrf = planStoreCsrf();

        // One completion through P2/P3; its automatic replan settles first.
        var first = applied.at("/assignments/0");
        String task = first.path("taskId").asText();
        long revision = planState(session).path("revision").asLong();
        long started = read(mvc.perform(command(session, task, "start", "a3-1", revision, csrf)).andExpect(status().isOk()))
                .path("revision").asLong();
        mvc.perform(command(session, task, "complete", "a3-2", started, csrf)).andExpect(status().isOk());
        var web = awaitWeb("REPLANNING", Duration.ofSeconds(90));
        assertEquals("ACTIVE", web.path("status").asText(), web::toString);
        assertJob(web.path("progress"), "REPLAN", "ACTIVATED");
        var before = planState(session);
        String applied2 = before.at("/active/version").asText();
        long base = before.path("revision").asLong();

        // P5: a verified, unpublished candidate; guidance and the store are unchanged.
        var proposal = read(mvc.perform(replan(session, base, csrf)).andExpect(status().isOk())
                .andExpect(header().string("X-HC-State-Rev", Long.toString(base))));
        assertEquals("CANDIDATE_READY", proposal.path("outcome").asText());
        assertEquals("PASSED", proposal.path("javaValidation").asText());
        assertEquals("NOT_PUBLISHED", proposal.path("publicationStatus").asText());
        assertEquals("SYNTHETIC", proposal.path("dataClass").asText());
        assertEquals(applied2, proposal.path("baseVersion").asText());
        assertEquals(base, proposal.path("baseRevision").asLong());
        String version = proposal.path("candidateVersion").asText();
        assertNotEquals(applied2, version);
        var executed = before.at("/completed/0/plannedSlot");
        assertTrue(StreamSupport.stream(proposal.path("slots").spliterator(), false).anyMatch(slot ->
                        slot.path("taskId").asText().equals(task) && slot.path("startSec").asInt() == executed.path("startSec").asInt()
                                && slot.path("endSec").asInt() == executed.path("endSec").asInt()),
                "the executed slot is kept unchanged");
        var unchanged = planState(session);
        assertEquals(applied2, unchanged.at("/active/version").asText());
        assertEquals(base, unchanged.path("revision").asLong());
        var afterP5 = read(mvc.perform(get(WEB).with(httpBasic(USERNAME, PASSWORD))));
        assertEquals("ACTIVE", afterP5.path("status").asText());
        assertJob(afterP5.path("progress"), "CANDIDATE", "CANDIDATE_READY");
        assertEquals(proposal.path("solverStatus").asText(), afterP5.at("/progress/solverStatus").asText());

        // P6: wrong version, stale revision and a body are refused; the current candidate activates once.
        mvc.perform(activate(session, "SYN-unknown", base, csrf)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CANDIDATE_NOT_FOUND"));
        mvc.perform(activate(session, version, base - 1, csrf)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));
        mvc.perform(activate(session, version, base, csrf).contentType("application/json").content("{\"slots\":[]}"))
                .andExpect(status().isBadRequest());
        var activated = read(mvc.perform(activate(session, version, base, csrf)).andExpect(status().isOk())
                .andExpect(header().string("X-HC-State-Rev", Long.toString(base + 1))));
        assertEquals("ACTIVATED", activated.path("outcome").asText());
        assertEquals(version, activated.path("version").asText());
        assertEquals(applied2, activated.path("parentVersion").asText());
        var after = planState(session);
        assertEquals(version, after.at("/active/version").asText());
        assertEquals(applied2, after.at("/active/parentVersion").asText());
        assertEquals(1, after.path("completed").size());
        var view = read(mvc.perform(get(WEB).with(httpBasic(USERNAME, PASSWORD))));
        assertEquals(version, view.path("planVersion").asText(), "Web/Android read model follows the activated plan");
        mvc.perform(activate(session, version, base + 1, csrf)).andExpect(status().isNotFound());

        // A candidate goes stale when work starts after it was computed.
        long now = after.path("revision").asLong();
        String version2 = read(mvc.perform(replan(session, now, csrf)).andExpect(status().isOk())).path("candidateVersion").asText();
        String next = view.at("/assignments/0/taskId").asText();
        long moved = read(mvc.perform(command(session, next, "start", "a3-3", now, csrf)).andExpect(status().isOk()))
                .path("revision").asLong();
        mvc.perform(activate(session, version2, moved, csrf)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));
        mvc.perform(replan(session, moved, csrf)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORK_IN_PROGRESS"));
        assertEquals(version, planState(session).at("/active/version").asText());
    }

    /** U2: a finished job with its real result, server times and a server-computed elapsed time. */
    private static void assertJob(JsonNode progress, String kind, String outcome) {
        assertEquals(kind, progress.path("kind").asText(), progress::toString);
        assertEquals("DONE", progress.path("phase").asText());
        assertEquals(outcome, progress.path("outcome").asText());
        assertEquals("PASSED", progress.path("javaValidation").asText());
        assertFalse(progress.path("solverStatus").asText().isEmpty());
        var started = java.time.Instant.parse(progress.path("startedAt").asText());
        var finished = java.time.Instant.parse(progress.path("finishedAt").asText());
        assertEquals(java.time.Duration.between(started, finished).toMillis(), progress.path("elapsedMs").asLong());
        assertTrue(progress.path("elapsedMs").asLong() > 0, "a real solve takes time");
        assertFalse(java.time.Instant.parse(progress.path("serverTime").asText()).isBefore(finished));
    }

    private MockHttpServletRequestBuilder replan(String session, long revision, Csrf csrf) {
        return post("/api/v2/sessions/" + session + "/replans").with(httpBasic(WRITER, WRITER_PASSWORD))
                .cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token()).header("X-HC-State-Rev", Long.toString(revision));
    }

    private MockHttpServletRequestBuilder activate(String session, String version, long revision, Csrf csrf) {
        return post("/api/v2/sessions/" + session + "/plans/" + version + "/activate").with(httpBasic(WRITER, WRITER_PASSWORD))
                .cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token()).header("X-HC-State-Rev", Long.toString(revision));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode planState(String session) throws Exception {
        return read(mvc.perform(get("/api/v2/sessions/" + session + "/plan-state").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()));
    }

    private record Csrf(Cookie cookie, String token) {}

    private Csrf planStoreCsrf() throws Exception {
        var issued = mvc.perform(get("/api/v2/plan-store/csrf").with(httpBasic(WRITER, WRITER_PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        return new Csrf(issued.getResponse().getCookie("HC_V2_PLANSTORE_CSRF"),
                json.readTree(issued.getResponse().getContentAsString()).get("token").asText());
    }

    private MockHttpServletRequestBuilder command(String session, String task, String action, String key, long revision, Csrf csrf) {
        return post("/api/v2/sessions/" + session + "/tasks/" + task + "/" + action)
                .with(httpBasic(WRITER, WRITER_PASSWORD)).cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token())
                .header("Idempotency-Key", key).header("X-HC-State-Rev", Long.toString(revision));
    }

    private JsonNode awaitWeb(String running, Duration budget) throws Exception {
        long deadline = System.nanoTime() + budget.toNanos();
        do {
            var view = read(mvc.perform(get(WEB).with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk()));
            if (!running.equals(view.path("status").asText())) return view;
            Thread.sleep(50);
        } while (System.nanoTime() < deadline);
        return fail("Integrated solver did not reach a terminal state");
    }

    private MockHttpServletRequestBuilder mobileGet(String path) {
        return get(MOBILE + path).with(httpBasic(USERNAME, PASSWORD)).header("X-HC-Demo-Client", "android-synthetic");
    }

    private MockHttpServletRequestBuilder mobileCommand(String path) throws Exception {
        return withCsrf(post(MOBILE + path).with(httpBasic(USERNAME, PASSWORD)).header("X-HC-Demo-Client", "android-synthetic"));
    }

    private MockHttpServletRequestBuilder webCommand(String path) throws Exception {
        return withCsrf(post(WEB + path).with(httpBasic(USERNAME, PASSWORD)).header("Origin", "http://127.0.0.1:5173"));
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) throws Exception {
        var csrf = mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk())
                .andReturn().getResponse();
        return request.cookie(csrf.getCookie("HC_V2_SCHEDULER_CSRF"))
                .header("X-HC-SCHEDULER-CSRF", json.readTree(csrf.getContentAsByteArray()).path("token").asText());
    }
}
