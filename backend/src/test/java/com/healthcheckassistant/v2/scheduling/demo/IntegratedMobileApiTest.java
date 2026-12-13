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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.LinkedHashMap;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Android synthetic client boundary and the shared Web/Android state. Set -Dscheduler.mobile.cohort=100 together
 * with -Dscheduler.dynamic.python to run the real-solver flow on the 100-visit cohort.
 */
@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = DynamicDemoApiTest.DemoEnvironment.class)
@Import(IntegratedMobileApiTest.TestRuntime.class)
class IntegratedMobileApiTest {
    private static final String BASE = "/api/v2/scheduler-demo";
    private static final String WEB = BASE + "/integrated";
    private static final String MOBILE = WEB + "/mobile";
    private static final String CLIENT = "X-HC-Demo-Client";
    private static final String ANDROID = "android-synthetic";
    private static final String VERSION = "X-HC-Demo-Plan-Version";
    private static final String CSRF = "X-HC-SCHEDULER-CSRF";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.context.ApplicationContext context;

    /** V2.1 A2: without V2_DEMO_PLANSTORE_ENABLED the integrated demo has no plan-store API, write chain or CSRF path. */
    @Test
    void noPlanStoreApiWithoutItsOwnSwitch() throws Exception {
        assertFalse(context.containsBean("demoPlanStoreApiService"));
        assertFalse(context.containsBean("integratedDemoPlanStore"));
        assertFalse(context.containsBean("planStoreWriteChain"));
        mvc.perform(get("/api/v2/plan-store/csrf").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v2/sessions/9007199254740993/plan-state").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isNotFound());
        // V2.1 A3: no P5/P6 either (the read-only chain denies the POST before any controller).
        assertFalse(context.containsBean("demoReplanApiController"));
        mvc.perform(post("/api/v2/sessions/9007199254740993/replans").with(httpBasic(USERNAME, PASSWORD))
                .header("X-HC-State-Rev", "0")).andExpect(status().isForbidden());
        // V2.1 U1: without V2_DEMO_PATIENT_ACCOUNTS_ENABLED there are no patient accounts.
        mvc.perform(get(WEB + "/me").with(httpBasic("P001", "any-demo-password"))).andExpect(status().isUnauthorized());
        mvc.perform(get(WEB + "/me").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isForbidden());
    }

    @Test
    void mobilePathsKeepLoginLoopbackAndCsrfAndRefuseBrowsers() throws Exception {
        mvc.perform(get(MOBILE + "/directory").header(CLIENT, ANDROID)).andExpect(status().isUnauthorized());
        mvc.perform(get(MOBILE + "/directory").with(httpBasic(USERNAME, PASSWORD + "x")).header(CLIENT, ANDROID))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(MOBILE + "/directory").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isForbidden());
        mvc.perform(get(MOBILE + "/directory").with(httpBasic(USERNAME, PASSWORD)).header(CLIENT, "browser"))
                .andExpect(status().isForbidden());
        mvc.perform(get(MOBILE + "/directory").with(httpBasic(USERNAME, PASSWORD)).header(CLIENT, ANDROID)
                .header("Origin", "http://127.0.0.1:5173")).andExpect(status().isForbidden());
        mvc.perform(get(MOBILE + "/directory").with(httpBasic(USERNAME, PASSWORD)).header(CLIENT, ANDROID)
                .with(request -> { request.setRemoteAddr("192.0.2.8"); return request; })).andExpect(status().isForbidden());
        var directory = read(mvc.perform(mobileGet("/directory")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")));
        assertEquals("SYNTHETIC", directory.path("dataClass").asText());
        assertEquals("NOT_PUBLISHED", directory.path("publicationStatus").asText());
        assertFalse(directory.path("patientIds").isEmpty());
        // V2.1 M1: the directory names the synthetic session so the Staff App can call P1–P6 for it.
        assertTrue(directory.path("sessionId").asText().matches("[1-9][0-9]{0,18}"));
        assertFalse(directory.toString().contains("patientName"), "the directory holds identifiers only");

        // POST still needs the CSRF token, and the Web paths keep requiring their browser Origin.
        String patient = directory.path("patientIds").path(0).asText();
        mvc.perform(post(MOBILE + "/ws1").with(httpBasic(USERNAME, PASSWORD)).header(CLIENT, ANDROID)
                        .header(VERSION, "SYN-x").header("X-HC-Demo-Patient", patient).header("X-HC-Demo-Station", "S001"))
                .andExpect(status().isForbidden());
        mvc.perform(mobileCommand("/ws1").header("Origin", "http://127.0.0.1:5173").header(VERSION, "SYN-x")
                .header("X-HC-Demo-Patient", patient).header("X-HC-Demo-Station", "S001")).andExpect(status().isForbidden());
        mvc.perform(withCsrf(post(WEB + "/ws1").with(httpBasic(USERNAME, PASSWORD)).header(CLIENT, ANDROID)))
                .andExpect(status().isForbidden());
        // A valid mobile command with no applied plan is a domain conflict, not a security failure.
        mvc.perform(mobileCommand("/ws1").header(VERSION, "SYN-x").header("X-HC-Demo-Patient", patient)
                .header("X-HC-Demo-Station", "S001")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));

        mvc.perform(mobileGet("/patients/P999")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATIENT_NOT_FOUND"));
        mvc.perform(mobileGet("/stations/S999")).andExpect(status().isNotFound());
        mvc.perform(mobileGet("/patients/P001%20")).andExpect(status().isBadRequest());
        mvc.perform(mobileGet("/patients/" + patient + "?all=true")).andExpect(status().isBadRequest());
        // Guidance follows the shared plan state (the real-flow test may already have applied a plan).
        var before = read(mvc.perform(mobileGet("/patients/" + patient)).andExpect(status().isOk()));
        boolean active = "ACTIVE".equals(before.path("status").asText());
        assertEquals(active, before.path("guidanceAvailable").asBoolean());
        if (!active) assertTrue(before.path("next").isNull());
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void webAndAndroidShareOneVerifiedScheduleThroughARealReplan() throws Exception {
        mvc.perform(webCommand("/initial")).andExpect(status().isAccepted());
        var candidate = awaitWeb("INITIAL_RUNNING", Duration.ofSeconds(120));
        assertEquals("INITIAL_READY", candidate.path("status").asText(), candidate::toString);
        var applied = read(mvc.perform(webCommand("/apply").header(VERSION, candidate.path("candidateVersion").asText()))
                .andExpect(status().isOk()));
        String version = applied.path("planVersion").asText();
        var first = applied.at("/assignments/0");
        String patient = first.path("patientId").asText();
        String station = first.path("stationId").asText();

        // The Android patient read model carries the Web version and only this visit's data.
        var webBytes = mvc.perform(get(WEB).with(httpBasic(USERNAME, PASSWORD))).andReturn().getResponse()
                .getContentAsByteArray().length;
        var mine = mvc.perform(mobileGet("/patients/" + patient)).andExpect(status().isOk()).andReturn().getResponse();
        var view = json.readTree(mine.getContentAsByteArray());
        assertEquals(version, view.path("planVersion").asText());
        assertTrue(view.path("guidanceAvailable").asBoolean());
        assertEquals(first.path("taskId").asText(), view.at("/next/taskId").asText());
        assertEquals(first.path("startSec").asInt(), view.at("/next/startSec").asInt());
        for (var exam : view.path("exams")) assertTrue(owns(applied, patient, exam.path("taskId").asText()));
        assertFalse(json.writeValueAsString(view).replace("\"" + patient + "\"", "").matches("(?s).*\"P\\d{3}\".*"),
                "no other visit identifier appears in a patient view");
        var other = java.util.stream.StreamSupport.stream(applied.path("assignments").spliterator(), false)
                .filter(row -> !patient.equals(row.path("patientId").asText())).findFirst().orElseThrow();
        var otherBefore = read(mvc.perform(mobileGet("/patients/" + other.path("patientId").asText())));

        var atStation = read(mvc.perform(mobileGet("/stations/" + station)).andExpect(status().isOk()));
        assertEquals(version, atStation.path("planVersion").asText());
        for (var row : atStation.path("assignments")) assertEquals(station, row.path("stationId").asText());

        // Staff on Android: wrong station, stale version, then a real WS1/WS2.
        mvc.perform(mobileCheck(patient, version, "S999")).andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false));
        mvc.perform(mobileCheck(patient, "SYN-expired", station)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));
        String code = read(mvc.perform(mobileCheck(patient, version, station)).andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true))).path("code1").asText();
        mvc.perform(mobileComplete(other.path("patientId").asText(), version, other.path("stationId").asText(), code))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFIRMATION_MISMATCH"));
        long started = System.nanoTime();
        mvc.perform(mobileComplete(patient, version, station, code)).andExpect(status().isOk());
        mvc.perform(mobileComplete(patient, version, station, code)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CODE_ALREADY_USED"));

        // While the solver runs no stale guidance is shown to either client.
        var during = read(mvc.perform(mobileGet("/patients/" + patient)));
        if ("REPLANNING".equals(during.path("status").asText())) {
            assertFalse(during.path("guidanceAvailable").asBoolean());
            assertTrue(during.path("next").isNull());
            assertTrue(read(mvc.perform(mobileGet("/stations/" + station))).path("assignments").isEmpty());
            mvc.perform(mobileCheck(other.path("patientId").asText(), version, other.path("stationId").asText()))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_NOT_ACTIVE"));
        }
        var web = awaitWeb("REPLANNING", Duration.ofSeconds(60));
        double replanSec = (System.nanoTime() - started) / 1e9;
        assertEquals("ACTIVE", web.path("status").asText(), web::toString);
        assertEquals("PASSED", web.path("javaValidation").asText());
        assertEquals(1, web.path("completedCount").asInt(), "the Web admin sees the Android completion");
        String updated = web.path("planVersion").asText();
        assertNotEquals(version, updated);

        var after = read(mvc.perform(mobileGet("/patients/" + patient)));
        assertEquals(updated, after.path("planVersion").asText());
        assertEquals(1, after.path("completedCount").asInt());
        assertTrue(after.path("guidanceAvailable").asBoolean());
        assertEquals("PASSED", after.path("javaValidation").asText());
        assertNotEquals(first.path("taskId").asText(), after.at("/next/taskId").asText());
        var webNext = java.util.stream.StreamSupport.stream(web.path("assignments").spliterator(), false)
                .filter(row -> patient.equals(row.path("patientId").asText())).findFirst().orElseThrow();
        assertEquals(webNext.path("taskId").asText(), after.at("/next/taskId").asText());
        assertEquals(webNext.path("startSec").asInt(), after.at("/next/startSec").asInt());
        var otherAfter = read(mvc.perform(mobileGet("/patients/" + other.path("patientId").asText())));
        assertEquals(otherBefore.path("completedCount").asInt(), otherAfter.path("completedCount").asInt());
        mvc.perform(mobileCheck(patient, version, after.at("/next/stationId").asText())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));

        var record = new LinkedHashMap<String, Object>();
        record.put("visits", applied.path("patients").size());
        record.put("tasks", applied.path("totalCount").asInt());
        record.put("initialSolver", candidate.path("solverStatus").asText());
        record.put("replanSolver", web.path("solverStatus").asText());
        record.put("javaValidation", web.path("javaValidation").asText());
        record.put("replanEndToEndSec", Math.round(replanSec * 1000) / 1000.0);
        record.put("webViewBytes", webBytes);
        record.put("mobilePatientBytes", mine.getContentAsByteArray().length);
        record.put("mobileStationBytes", json.writeValueAsBytes(atStation).length);
        String line = json.writeValueAsString(record);
        System.out.println("MOBILE-INTEGRATION " + line);
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/mobile-integration.jsonl"), line + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static boolean owns(JsonNode view, String patient, String taskId) {
        for (var person : view.path("patients")) {
            if (!patient.equals(person.path("patientId").asText())) continue;
            for (var exam : person.path("exams")) if (taskId.equals(exam.path("taskId").asText())) return true;
        }
        return false;
    }

    private JsonNode read(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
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
        return get(MOBILE + path).with(httpBasic(USERNAME, PASSWORD)).header(CLIENT, ANDROID);
    }

    private MockHttpServletRequestBuilder mobileCheck(String patient, String version, String station) throws Exception {
        return mobileCommand("/ws1").header(VERSION, version).header("X-HC-Demo-Patient", patient)
                .header("X-HC-Demo-Station", station);
    }

    private MockHttpServletRequestBuilder mobileComplete(String patient, String version, String station, String code)
            throws Exception {
        return mobileCommand("/ws2").header(VERSION, version).header("X-HC-Demo-Patient", patient)
                .header("X-HC-Demo-Station", station).header("X-HC-Demo-Code", code);
    }

    private MockHttpServletRequestBuilder mobileCommand(String path) throws Exception {
        return withCsrf(post(MOBILE + path).with(httpBasic(USERNAME, PASSWORD)).header(CLIENT, ANDROID));
    }

    private MockHttpServletRequestBuilder webCommand(String path) throws Exception {
        return withCsrf(post(WEB + path).with(httpBasic(USERNAME, PASSWORD)).header("Origin", "http://127.0.0.1:5173"));
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) throws Exception {
        var csrf = mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie cookie = csrf.getCookie("HC_V2_SCHEDULER_CSRF");
        return request.cookie(cookie).header(CSRF, json.readTree(csrf.getContentAsByteArray()).path("token").asText());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestRuntime {
        @Bean @Primary
        IntegratedDemoService mobileWorkflow(SchedulerDemoWorker worker) {
            String python = System.getProperty("scheduler.dynamic.python");
            String scripts = Path.of("../scheduler-offline").toAbsolutePath().normalize().toString();
            var size = IntegratedDemoFixture.Cohort.forDemo(Integer.getInteger("scheduler.mobile.cohort", 10));
            return new IntegratedDemoService(
                    SchedulerDemoConfiguration.adapter(SchedulerTestEngine.strategy(), python, scripts, null,
                            SchedulerDemoConfiguration.INTEGRATED_LIMITS),
                    new DynamicRouteAnalysis(SchedulerDemoConfiguration.adapter(SchedulerTestEngine.dynamicAnalysis(), python, scripts,
                            null, SchedulerDemoConfiguration.INTEGRATED_LIMITS)), worker, size);
        }
    }
}
