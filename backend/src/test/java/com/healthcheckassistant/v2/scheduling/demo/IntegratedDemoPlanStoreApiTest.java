package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import com.healthcheckassistant.v2.security.V2TestIdentity;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * V2.1 A2: P1–P4 in the synthetic demo profile over the integrated demo's state. Seeded verified plan, no solver, no
 * database; the real cookie-plus-header CSRF flow of the plan-store write chain.
 */
@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true", "V2_DEMO_PLANSTORE_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = IntegratedDemoPlanStoreApiTest.Environment.class)
@Import(IntegratedDemoPlanStoreApiTest.Seeded.class)
@DirtiesContext
class IntegratedDemoPlanStoreApiTest {
    static final String WRITER = "demo-planstore-writer-test";
    static final String WRITER_PASSWORD = secret();
    private static final String SESSION = IntegratedDemoPlanStoreTest.FIXTURE.sessionId;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ApplicationContext context;
    @Autowired IntegratedDemoService demo;

    private static String secret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Reader identity of the other demo tests plus the dedicated plan-store writer; synthetic demo switches on. */
    public static final class Environment implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override public void initialize(ConfigurableApplicationContext context) {
            new V2TestEnvironmentInitializer().initialize(context);
            var sources = context.getEnvironment().getPropertySources();
            String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            var values = new HashMap<>(((SystemEnvironmentPropertySource) sources.get(name)).getSource());
            values.put("V2_SCHEDULER_DEMO_ENABLED", "true");
            values.put("V2_EXECUTION_TEST_USERNAME", WRITER);
            values.put("V2_EXECUTION_TEST_PASSWORD", WRITER_PASSWORD);
            sources.replace(name, new SystemEnvironmentPropertySource(name, values));
        }
    }

    /** The integrated demo on a store that already holds a verified plan; replans fail fast (no solver). */
    @TestConfiguration(proxyBeanMethods = false)
    static class Seeded {
        @Bean @Primary
        IntegratedDemoService seededIntegratedDemo(SchedulerDemoWorker worker) {
            var store = new InMemoryPlanStore();
            store.activate(IntegratedDemoPlanStoreTest.SCOPE, IntegratedDemoPlanStoreTest.plan(), 0);
            return new IntegratedDemoService(IntegratedDemoPlanStoreTest.NEVER,
                    new DynamicRouteAnalysis(IntegratedDemoPlanStoreTest.NEVER), worker,
                    IntegratedDemoFixture.Cohort.COHORT_10, store);
        }
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private JsonNode planState() throws Exception {
        return read(mvc.perform(get("/api/v2/sessions/" + SESSION + "/plan-state").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")));
    }

    private record Csrf(Cookie cookie, String token) {}

    private Csrf csrf() throws Exception {
        var issued = mvc.perform(get("/api/v2/plan-store/csrf").with(httpBasic(WRITER, WRITER_PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.headerName").value("X-HC-V2-CSRF")).andReturn();
        var cookie = issued.getResponse().getCookie("HC_V2_PLANSTORE_CSRF");
        assertNotNull(cookie);
        return new Csrf(cookie, json.readTree(issued.getResponse().getContentAsString()).get("token").asText());
    }

    private MockHttpServletRequestBuilder command(String taskId, String action, String key, long revision, Csrf csrf) {
        return post("/api/v2/sessions/" + SESSION + "/tasks/" + taskId + "/" + action)
                .with(httpBasic(WRITER, WRITER_PASSWORD)).cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token())
                .header("Idempotency-Key", key).header("X-HC-State-Rev", Long.toString(revision));
    }

    private List<PlanStore.Slot> visit(int index) {
        var ids = IntegratedDemoPlanStoreTest.FIXTURE.visits.get(index).exams().stream()
                .map(IntegratedDemoFixture.ExamEntry::taskId).toList();
        return IntegratedDemoPlanStoreTest.plan().slots().stream().filter(slot -> ids.contains(slot.taskId())).toList();
    }

    @Test
    void demoModeWiresTheSameApiWithoutOracleAndKeepsItsSecurity() throws Exception {
        assertTrue(context.containsBean("demoPlanStoreApiService"));
        assertTrue(context.containsBean("integratedDemoPlanStore"));
        assertFalse(context.containsBean("oraclePlanStoreApiService"), "no Oracle store in the demo profile");
        assertFalse(context.containsBean("planStoreIsolatedDataSource"));

        mvc.perform(get("/api/v2/sessions/" + SESSION + "/plan-state")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/sessions/1/plan-state").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        mvc.perform(get("/api/v2/tasks/1/executions").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));
        // The reader can read but never write; the write chain keeps CSRF and its loopback rule.
        mvc.perform(get("/api/v2/plan-store/csrf").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isForbidden());
        var csrf = csrf();
        String task = visit(9).get(0).taskId();
        long revision = planState().path("revision").asLong();
        mvc.perform(post("/api/v2/sessions/" + SESSION + "/tasks/" + task + "/start").with(httpBasic(USERNAME, PASSWORD))
                .cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token()).header("Idempotency-Key", "sec-1")
                .header("X-HC-State-Rev", Long.toString(revision))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/sessions/" + SESSION + "/tasks/" + task + "/start").with(httpBasic(WRITER, WRITER_PASSWORD))
                .header("Idempotency-Key", "sec-2").header("X-HC-State-Rev", Long.toString(revision))).andExpect(status().isForbidden());
        mvc.perform(command(task, "start", "sec-3", revision, csrf)
                .with(request -> { request.setRemoteAddr("192.0.2.8"); return request; })).andExpect(status().isForbidden());
        // A body is refused before anything is read.
        mvc.perform(command(task, "start", "sec-4", revision, csrf).contentType("application/json").content("{\"startSec\":1}"))
                .andExpect(status().isBadRequest());
        assertEquals(revision, planState().path("revision").asLong(), "nothing was written");
    }

    @Test
    void p2AndP3GoThroughTheDemoAndP1MatchesTheIntegratedView() throws Exception {
        var csrf = csrf();
        var state = planState();
        var view = read(mvc.perform(get("/api/v2/scheduler-demo/integrated").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()));
        assertEquals(view.path("planVersion").asText(), state.at("/active/version").asText());
        // V2.1 W1: the integrated view names its session so the Web can call P1–P6 for it.
        assertEquals(SESSION, view.path("sessionId").asText());
        assertEquals(view.path("completedCount").asInt(), state.path("completed").size());

        var first = visit(0).get(0);
        var second = visit(0).get(1);
        long revision = state.path("revision").asLong();
        // Not the visit's next task: told to reload.
        mvc.perform(command(second.taskId(), "start", "p2-x", revision, csrf)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));

        var started = read(mvc.perform(command(first.taskId(), "start", "p2-1", revision, csrf)).andExpect(status().isOk())
                .andExpect(header().string("X-HC-State-Rev", Long.toString(revision + 1))));
        assertEquals("APPLIED", started.path("outcome").asText());
        assertEquals(first.startSec(), started.path("actualSec").asInt(), "demo start on the simulated timeline");
        // A replay returns the recorded result; a stale revision is refused.
        var replay = read(mvc.perform(command(first.taskId(), "start", "p2-1", revision, csrf)).andExpect(status().isOk()));
        assertEquals("REPLAYED", replay.path("outcome").asText());
        mvc.perform(command(visit(1).get(0).taskId(), "start", "p2-2", revision, csrf)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));

        var executions = read(mvc.perform(get("/api/v2/tasks/" + first.taskId() + "/executions").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()));
        assertEquals("IN_PROGRESS", executions.path("status").asText());
        assertEquals(revision + 1, executions.path("revision").asLong());

        var completed = read(mvc.perform(command(first.taskId(), "complete", "p3-1", revision + 1, csrf)).andExpect(status().isOk()));
        assertEquals("APPLIED", completed.path("outcome").asText());
        assertEquals(first.endSec(), completed.path("actualSec").asInt());

        // The integrated demo (Web/Android read model) sees the same completion as P1 and P4.
        var after = read(mvc.perform(get("/api/v2/scheduler-demo/integrated").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()));
        assertEquals(1, after.path("completedCount").asInt());
        assertEquals(first.taskId(), after.at("/completed/0/assignment/taskId").asText());
        var p1 = planState();
        assertEquals(1, p1.path("completed").size());
        assertEquals(first.taskId(), p1.at("/completed/0/taskId").asText());
        assertEquals(first.endSec(), p1.at("/completed/0/completedSec").asInt());
        assertEquals("COMPLETED", read(mvc.perform(get("/api/v2/tasks/" + first.taskId() + "/executions")
                .with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk())).path("status").asText());
        assertEquals(1, demo.view().completedCount());
    }

    @Test
    void p5AndP6UseTheWriteChainAndNeverAcceptClientSlots() throws Exception {
        var csrf = csrf();
        long revision = planState().path("revision").asLong();
        String replans = "/api/v2/sessions/" + SESSION + "/replans";
        String activate = "/api/v2/sessions/" + SESSION + "/plans/SYN-A/activate";
        // Reader, no CSRF, other address: refused by the write chain before the controller.
        mvc.perform(post(replans).with(httpBasic(USERNAME, PASSWORD)).cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token())
                .header("X-HC-State-Rev", Long.toString(revision))).andExpect(status().isForbidden());
        mvc.perform(post(replans).with(httpBasic(WRITER, WRITER_PASSWORD)).header("X-HC-State-Rev", Long.toString(revision)))
                .andExpect(status().isForbidden());
        mvc.perform(writer(activate, revision, csrf).with(request -> { request.setRemoteAddr("192.0.2.8"); return request; }))
                .andExpect(status().isForbidden());
        // A client cannot upload a plan, and requests are validated before anything is solved or stored.
        mvc.perform(writer(activate, revision, csrf).contentType("application/json").content("{\"slots\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(writer(replans, revision, csrf).contentType("application/json").content("{\"strategy\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(replans).with(httpBasic(WRITER, WRITER_PASSWORD)).cookie(csrf.cookie())
                .header("X-HC-V2-CSRF", csrf.token())).andExpect(status().isBadRequest());
        mvc.perform(writer("/api/v2/sessions/1/replans", revision, csrf)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        mvc.perform(writer("/api/v2/sessions/" + SESSION + "/plans/bad%20version/activate", revision, csrf))
                .andExpect(status().isBadRequest());
        // Only a server candidate can be activated: the applied version itself is not one.
        mvc.perform(writer(activate, revision, csrf)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CANDIDATE_NOT_FOUND"));
        assertEquals(revision, planState().path("revision").asLong(), "nothing was written");
        assertEquals("SYN-A", planState().at("/active/version").asText());
    }

    private MockHttpServletRequestBuilder writer(String path, long revision, Csrf csrf) {
        return post(path).with(httpBasic(WRITER, WRITER_PASSWORD)).cookie(csrf.cookie()).header("X-HC-V2-CSRF", csrf.token())
                .header("X-HC-State-Rev", Long.toString(revision));
    }
}
