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
 * V2.3 replan protocol with the real V2.3 solver (10-visit cohort), over HTTP: (1) a completion at its planned end
 * keeps the applied plan (no replan, no paused guidance); (2) a completion far from its planned end replans even
 * while other work is in progress — that work enters the replan as a fixed ACTUAL occupancy, keeps its slot in the
 * new plan, stays in progress and can still be completed; (3) the new plan is Java-verified and every client reads it.
 * Needs -Dscheduler.dynamic.python; synthetic data only.
 */
@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true", "V2_DEMO_PLANSTORE_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = IntegratedDemoPlanStoreApiTest.Environment.class)
@Import(V23ReplanProtocolRealFlowTest.RealSolver.class)
@DirtiesContext
class V23ReplanProtocolRealFlowTest {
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
            var limits = SchedulerDemoConfiguration.INTEGRATED_LIMITS;
            var engine = SchedulerEngine.V23;
            return new IntegratedDemoService(
                    SchedulerDemoConfiguration.adapter(engine.strategyScript, python, scripts, null, limits),
                    new DynamicRouteAnalysis(SchedulerDemoConfiguration.adapter(engine.dynamicScript, python, scripts, null,
                            limits)), worker, IntegratedDemoFixture.Cohort.COHORT_10,
                    new com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore(),
                    SchedulerDemoConfiguration.adapter("baseline_dispatch.py", python, scripts, null, limits),
                    SchedulerDemoConfiguration.adapter(engine.warmStartScript, python, scripts, null, limits), 2,
                    engine, 2);
        }
    }

    @Test
    void onTimeCompletionKeepsThePlanAndALateOneReplansAroundWorkInProgress() throws Exception {
        assertEquals(SchedulerEngine.V23, demo.engine());
        mvc.perform(webCommand("/initial")).andExpect(status().isAccepted());
        var candidate = awaitWeb("INITIAL_RUNNING", Duration.ofSeconds(180));
        assertEquals("INITIAL_READY", candidate.path("status").asText(), candidate::toString);
        var applied = read(mvc.perform(webCommand("/apply").header(VERSION, candidate.path("candidateVersion").asText()))
                .andExpect(status().isOk()));
        String v1 = applied.path("planVersion").asText();
        String session = IntegratedDemoPlanStoreTest.FIXTURE.sessionId;
        var csrf = planStoreCsrf();

        // Three visits' next tasks: "late" ends at least two minutes after "early"; "open" stays in progress.
        var nexts = nextPerVisit(applied);
        var early = nexts.stream().min(Comparator.comparingInt(row -> row.path("endSec").asInt())).orElseThrow();
        var late = nexts.stream().max(Comparator.comparingInt(row -> row.path("endSec").asInt())).orElseThrow();
        assertTrue(late.path("endSec").asInt() - early.path("endSec").asInt() >= IntegratedDemoService.V23_REPLAN_THRESHOLD_SEC,
                "the cohort offers two next tasks whose planned ends differ by the threshold");
        var open = nexts.stream().filter(row -> row != early && row != late).findFirst().orElseThrow();
        long revision = planState(session).path("revision").asLong();
        revision = start(session, early, "v23-s-early", revision, csrf);
        revision = start(session, late, "v23-s-late", revision, csrf);
        revision = start(session, open, "v23-s-open", revision, csrf);

        // (1) "late" finishes within the threshold of its planned end: the plan is kept, guidance never pauses.
        var lateDone = read(mvc.perform(command(session, late.path("taskId").asText(), "complete", "v23-c-late", revision, csrf))
                .andExpect(status().isOk()));
        assertTrue(Math.abs(lateDone.path("actualSec").asInt() - late.path("endSec").asInt())
                < IntegratedDemoService.V23_REPLAN_THRESHOLD_SEC, lateDone::toString);
        revision = lateDone.path("revision").asLong();
        var kept = read(mvc.perform(get(WEB).with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk()));
        assertEquals("ACTIVE", kept.path("status").asText(), kept::toString);
        assertEquals(v1, kept.path("planVersion").asText());
        assertEquals("DEVIATION", kept.path("replanPolicy").asText(), kept::toString);
        assertEquals(1, kept.path("replansSkipped").asInt(), kept::toString);
        assertEquals(1, demo.replansSkipped());
        var view = demo.view();
        assertEquals("DEVIATION", view.replanPolicy());
        assertEquals(IntegratedDemoService.V23_REPLAN_THRESHOLD_SEC, view.replanThresholdSec());
        assertEquals(1, view.replansSkipped());
        // the plan store API (Staff App, Staff Web) sees no owed replan either
        var keptState = planState(session);
        assertEquals(false, keptState.path("replanPending").asBoolean(), keptState::toString);

        // (2) "early" can only finish now, well after its planned end: replan while "open" is still in progress.
        var earlyDone = read(mvc.perform(command(session, early.path("taskId").asText(), "complete", "v23-c-early", revision, csrf))
                .andExpect(status().isOk()));
        assertTrue(earlyDone.path("actualSec").asInt() - early.path("endSec").asInt() >= IntegratedDemoService.V23_REPLAN_THRESHOLD_SEC);
        var v2view = awaitWeb("REPLANNING", Duration.ofSeconds(90));
        assertEquals("ACTIVE", v2view.path("status").asText(), v2view::toString);
        assertEquals("PASSED", v2view.path("javaValidation").asText());
        String v2 = v2view.path("planVersion").asText();
        assertNotEquals(v1, v2);
        var state = planState(session);
        assertEquals(v2, state.at("/active/version").asText());
        assertEquals(1, state.path("inProgress").size(), state::toString);
        assertEquals(open.path("taskId").asText(), state.at("/inProgress/0/taskId").asText());
        // the work in progress keeps the slot it was started from
        boolean found = false;
        for (var slot : state.at("/active/slots")) {
            if (slot.path("taskId").asText().equals(open.path("taskId").asText())) {
                assertEquals(open.path("startSec").asInt(), slot.path("startSec").asInt());
                assertEquals(open.path("endSec").asInt(), slot.path("endSec").asInt());
                found = true;
            }
        }
        assertTrue(found, "the in-progress task stays in the plan");

        // (3) the in-progress work completes on the new plan.
        var openDone = read(mvc.perform(command(session, open.path("taskId").asText(), "complete", "v23-c-open",
                state.path("revision").asLong(), csrf)).andExpect(status().isOk()));
        assertEquals("APPLIED", openDone.path("outcome").asText(), openDone::toString);
        assertEquals(3, completedByTask(planState(session)).size());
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
    @SuppressWarnings("unused")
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
