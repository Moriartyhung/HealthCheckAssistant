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
 * V2.1 A2 with the real solver (10-visit cohort): a P2/P3 completion triggers the same verified replan as WS2, P1
 * follows the new plan, and WS1/WS2 keep working on it. Needs -Dscheduler.dynamic.python; synthetic data only.
 */
@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true", "V2_DEMO_PLANSTORE_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = IntegratedDemoPlanStoreApiTest.Environment.class)
@Import(IntegratedDemoPlanStoreRealFlowTest.RealSolver.class)
@DirtiesContext
class IntegratedDemoPlanStoreRealFlowTest {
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
    void aP3CompletionReplansLikeWs2AndBothPathsStayOnOneState() throws Exception {
        mvc.perform(webCommand("/initial")).andExpect(status().isAccepted());
        var candidate = awaitWeb("INITIAL_RUNNING", Duration.ofSeconds(120));
        assertEquals("INITIAL_READY", candidate.path("status").asText(), candidate::toString);
        var applied = read(mvc.perform(webCommand("/apply").header(VERSION, candidate.path("candidateVersion").asText()))
                .andExpect(status().isOk()));
        String v1 = applied.path("planVersion").asText();
        String session = IntegratedDemoPlanStoreTest.FIXTURE.sessionId;

        var p1 = planState(session);
        assertEquals(v1, p1.at("/active/version").asText());
        assertEquals("PASSED", p1.at("/active/javaValidation").asText());
        long revision = p1.path("revision").asLong();

        // P2/P3 on the earliest assignment (the first pending task of its visit).
        var first = applied.at("/assignments/0");
        String task = first.path("taskId").asText();
        String patient = first.path("patientId").asText();
        var csrf = planStoreCsrf();
        var started = read(mvc.perform(command(session, task, "start", "rf-1", revision, csrf)).andExpect(status().isOk()));
        assertEquals(first.path("startSec").asInt(), started.path("actualSec").asInt());
        var done = read(mvc.perform(command(session, task, "complete", "rf-2", started.path("revision").asLong(), csrf))
                .andExpect(status().isOk()));
        assertEquals(first.path("endSec").asInt(), done.path("actualSec").asInt());

        // The same verified replan WS2 would start.
        var web = awaitWeb("REPLANNING", Duration.ofSeconds(90));
        assertEquals("ACTIVE", web.path("status").asText(), web::toString);
        assertEquals("PASSED", web.path("javaValidation").asText());
        assertEquals(1, web.path("completedCount").asInt());
        String v2 = web.path("planVersion").asText();
        assertNotEquals(v1, v2);
        var after = planState(session);
        assertEquals(v2, after.at("/active/version").asText());
        assertEquals(v1, after.at("/active/parentVersion").asText());
        assertEquals(1, after.path("completed").size());
        assertEquals(task, after.at("/completed/0/taskId").asText());
        assertEquals(1, after.path("planBasis").asInt());
        assertFalse(after.path("replanPending").asBoolean());
        var mine = read(mvc.perform(mobileGet("/patients/" + patient)).andExpect(status().isOk()));
        assertEquals(v2, mine.path("planVersion").asText());
        assertNotEquals(task, mine.at("/next/taskId").asText());

        // WS1/WS2 continue on the new plan for another visit; P1 sees that completion too.
        var other = StreamSupport.stream(web.path("assignments").spliterator(), false)
                .filter(row -> !patient.equals(row.path("patientId").asText())).findFirst().orElseThrow();
        String otherPatient = other.path("patientId").asText();
        String station = other.path("stationId").asText();
        var check = read(mvc.perform(mobileCommand("/ws1").header(VERSION, v2).header("X-HC-Demo-Patient", otherPatient)
                .header("X-HC-Demo-Station", station)).andExpect(status().isOk()));
        assertTrue(check.path("allowed").asBoolean(), check::toString);
        mvc.perform(mobileCommand("/ws2").header(VERSION, v2).header("X-HC-Demo-Patient", otherPatient)
                .header("X-HC-Demo-Station", station).header("X-HC-Demo-Code", check.path("code1").asText()))
                .andExpect(status().isOk());
        var final_ = awaitWeb("REPLANNING", Duration.ofSeconds(90));
        assertEquals("ACTIVE", final_.path("status").asText(), final_::toString);
        assertEquals(2, final_.path("completedCount").asInt());
        var last = planState(session);
        assertEquals(final_.path("planVersion").asText(), last.at("/active/version").asText());
        assertEquals(2, last.path("completed").size());
        // A P2 with the revision read before the WS2 write is stale.
        mvc.perform(command(session, final_.at("/assignments/0/taskId").asText(), "start", "rf-3", after.path("revision").asLong(), csrf))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_PLAN"));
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
