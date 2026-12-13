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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * V2.1 F1 with the real solver (10-visit cohort), over HTTP only: the closing report's §10-1 defect. Two (then three)
 * visits work concurrently and finish in the reverse of the planned end order; the deferred replan must still be solved,
 * Java-verified and activated, the recorded completions must stay as recorded, every client must read the same version,
 * and P5/P6 must work afterwards. Before F1 this flow ended in REPLAN_FAILED (INPUT_INVALID) and P5 answered 422.
 * Needs -Dscheduler.dynamic.python; synthetic data only.
 */
@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true", "V2_DEMO_PLANSTORE_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = IntegratedDemoPlanStoreApiTest.Environment.class)
@Import(IntegratedDemoConcurrentCompletionRealFlowTest.RealSolver.class)
@DirtiesContext
class IntegratedDemoConcurrentCompletionRealFlowTest {
    private static final String BASE = "/api/v2/scheduler-demo";
    private static final String WEB = BASE + "/integrated";
    private static final String MOBILE = WEB + "/mobile";
    private static final String VERSION = "X-HC-Demo-Plan-Version";
    private static final String WRITER = IntegratedDemoPlanStoreApiTest.WRITER;
    private static final String WRITER_PASSWORD = IntegratedDemoPlanStoreApiTest.WRITER_PASSWORD;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired IntegratedDemoService demo;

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
    void concurrentWorkFinishedInReverseOrderStillReplansAndKeepsTheRecordedHistory() throws Exception {
        mvc.perform(webCommand("/initial")).andExpect(status().isAccepted());
        var candidate = awaitWeb("INITIAL_RUNNING", Duration.ofSeconds(120));
        assertEquals("INITIAL_READY", candidate.path("status").asText(), candidate::toString);
        var applied = read(mvc.perform(webCommand("/apply").header(VERSION, candidate.path("candidateVersion").asText()))
                .andExpect(status().isOk()));
        String v1 = applied.path("planVersion").asText();
        String session = IntegratedDemoPlanStoreTest.FIXTURE.sessionId;
        var csrf = planStoreCsrf();

        // Two visits' next tasks with different planned ends: start both, finish the later-ending one first.
        var nexts = nextPerVisit(applied);
        // V2.3: pick by planned end (not by start), so the pair exists whichever engine produced the plan
        var early = nexts.stream().min(Comparator.comparingInt(row -> row.path("endSec").asInt())).orElseThrow();
        var late = nexts.stream().filter(row -> row.path("endSec").asInt() > early.path("endSec").asInt()).findFirst().orElseThrow();
        long revision = planState(session).path("revision").asLong();
        revision = start(session, early, "f1-s-early", revision, csrf);
        revision = start(session, late, "f1-s-late", revision, csrf);
        var lateDone = read(mvc.perform(command(session, late.path("taskId").asText(), "complete", "f1-c-late", revision, csrf))
                .andExpect(status().isOk()));
        revision = lateDone.path("revision").asLong();

        // Work still in progress: no replan yet, P5 refused, guidance stays on v1.
        var waiting = read(mvc.perform(get(WEB).with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk()));
        assertEquals("ACTIVE", waiting.path("status").asText(), waiting::toString);
        assertEquals(v1, waiting.path("planVersion").asText());
        mvc.perform(replan(session, revision, csrf)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORK_IN_PROGRESS"));

        long earlyRevision = revision;
        var earlyDone = read(mvc.perform(command(session, early.path("taskId").asText(), "complete", "f1-c-early", revision, csrf))
                .andExpect(status().isOk()));
        assertTrue(earlyDone.path("actualSec").asInt() >= lateDone.path("actualSec").asInt(),
                "the simulated session time never moves back");
        var recorded = completedByTask(planState(session));
        assertEquals(2, recorded.size());

        // The deferred replan: solved, Java-verified and activated.
        var v2view = awaitWeb("REPLANNING", Duration.ofSeconds(90));
        assertEquals("ACTIVE", v2view.path("status").asText(), v2view::toString);
        assertEquals("PASSED", v2view.path("javaValidation").asText());
        String v2 = v2view.path("planVersion").asText();
        assertNotEquals(v1, v2);
        assertEquals("NEW_PLAN_ACTIVE", demo.patient("P001").nextStationStatus());
        assertEquals(v1, demo.patient("P001").previousPlanVersion());
        var afterReplan = planState(session);
        assertEquals(v2, afterReplan.at("/active/version").asText());
        assertEquals(recorded, completedByTask(afterReplan), "the replan keeps the recorded completions as they were");
        assertSameVersionEverywhere(v2, early, late);

        // Repeated completion and an old revision change nothing.
        var replay = read(mvc.perform(command(session, early.path("taskId").asText(), "complete", "f1-c-early",
                earlyRevision, csrf)).andExpect(status().isOk()));
        assertEquals("REPLAYED", replay.path("outcome").asText());
        assertEquals(earlyDone.path("actualSec").asInt(), replay.path("actualSec").asInt());
        mvc.perform(command(session, early.path("taskId").asText(), "complete", "f1-c-early-2",
                afterReplan.path("revision").asLong(), csrf)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_COMPLETED"));
        var third = nextPerVisit(v2view).get(0);
        mvc.perform(command(session, third.path("taskId").asText(), "start", "f1-old", revision, csrf))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_PLAN"));
        assertEquals(recorded, completedByTask(planState(session)));

        // Three visits interleaved on v2: finish the middle one, then the latest, then the earliest planned end.
        var trio = new ArrayList<>(nextPerVisit(v2view).subList(0, 3));
        trio.sort(Comparator.comparingInt(row -> row.path("endSec").asInt()));
        revision = afterReplan.path("revision").asLong();
        for (var row : trio) revision = start(session, row, "f1-s3-" + row.path("taskId").asText(), revision, csrf);
        int previous = 0;
        for (var row : List.of(trio.get(1), trio.get(2), trio.get(0))) {
            var done = read(mvc.perform(command(session, row.path("taskId").asText(), "complete",
                    "f1-c3-" + row.path("taskId").asText(), revision, csrf)).andExpect(status().isOk()));
            assertTrue(done.path("actualSec").asInt() >= previous);
            previous = done.path("actualSec").asInt();
            revision = done.path("revision").asLong();
        }
        var v3view = awaitWeb("REPLANNING", Duration.ofSeconds(90));
        assertEquals("ACTIVE", v3view.path("status").asText(), v3view::toString);
        assertEquals(5, v3view.path("completedCount").asInt());
        String v3 = v3view.path("planVersion").asText();
        assertNotEquals(v2, v3);
        var afterSecond = planState(session);
        var all = completedByTask(afterSecond);
        recorded.forEach((task, row) -> assertEquals(row, all.get(task), "earlier completions are untouched"));
        assertSameVersionEverywhere(v3, trio.get(0), trio.get(2));

        // P5 after reverse-order completions: a verified candidate (no 422), and P6 activates it.
        var proposed = read(mvc.perform(replan(session, afterSecond.path("revision").asLong(), csrf)).andExpect(status().isOk()));
        assertEquals("PASSED", proposed.path("javaValidation").asText(), proposed::toString);
        String v4 = proposed.path("candidateVersion").asText();
        var activated = read(mvc.perform(activate(session, v4, proposed.path("baseRevision").asLong(), csrf))
                .andExpect(status().isOk()));
        assertEquals("ACTIVATED", activated.path("outcome").asText());
        assertSameVersionEverywhere(v4, trio.get(0), trio.get(2));
        var finalState = completedByTask(planState(session));
        all.forEach((task, row) -> assertEquals(row, finalState.get(task)));
    }

    /** Each visit's first pending assignment (its "next" task), ordered by planned start. */
    private static List<JsonNode> nextPerVisit(JsonNode view) {
        var first = new LinkedHashMap<String, JsonNode>();
        for (var row : view.path("assignments")) {
            first.merge(row.path("patientId").asText(), row,
                    (kept, other) -> other.path("startSec").asInt() < kept.path("startSec").asInt() ? other : kept);
        }
        var rows = new ArrayList<>(first.values());
        rows.sort(Comparator.comparingInt(row -> row.path("startSec").asInt()));
        return rows;
    }

    private static LinkedHashMap<String, JsonNode> completedByTask(JsonNode state) {
        var rows = new LinkedHashMap<String, JsonNode>();
        state.path("completed").forEach(row -> rows.put(row.path("taskId").asText(), row));
        return rows;
    }

    /** Admin Web read model, P1, both patients' App view and the station view agree on {@code version}. */
    private void assertSameVersionEverywhere(String version, JsonNode... rows) throws Exception {
        var web = read(mvc.perform(get(WEB).with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk()));
        assertEquals(version, web.path("planVersion").asText());
        assertEquals(version, planState(IntegratedDemoPlanStoreTest.FIXTURE.sessionId).at("/active/version").asText());
        for (var row : rows) {
            var patient = read(mvc.perform(mobileGet("/patients/" + row.path("patientId").asText())).andExpect(status().isOk()));
            assertEquals(version, patient.path("planVersion").asText());
            var station = read(mvc.perform(mobileGet("/stations/" + row.path("stationId").asText())).andExpect(status().isOk()));
            assertEquals(version, station.path("planVersion").asText());
        }
    }

    private long start(String session, JsonNode row, String key, long revision, Csrf csrf) throws Exception {
        var started = read(mvc.perform(command(session, row.path("taskId").asText(), "start", key, revision, csrf))
                .andExpect(status().isOk()));
        assertEquals("APPLIED", started.path("outcome").asText(), started::toString);
        return started.path("revision").asLong();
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

    private MockHttpServletRequestBuilder replan(String session, long revision, Csrf csrf) {
        return post("/api/v2/sessions/" + session + "/replans").with(httpBasic(WRITER, WRITER_PASSWORD))
                .cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token()).header("X-HC-State-Rev", Long.toString(revision));
    }

    private MockHttpServletRequestBuilder activate(String session, String version, long revision, Csrf csrf) {
        return post("/api/v2/sessions/" + session + "/plans/" + version + "/activate").with(httpBasic(WRITER, WRITER_PASSWORD))
                .cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token()).header("X-HC-State-Rev", Long.toString(revision));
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
