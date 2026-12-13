
package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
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

import java.nio.file.Path;
import java.sql.SQLNonTransientConnectionException;
import javax.sql.DataSource;
import java.time.Duration;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = DynamicDemoApiTest.DemoEnvironment.class)
@Import(IntegratedDemoApiTest.TestRuntime.class)
class IntegratedDemoApiTest {
    private static final String BASE = "/api/v2/scheduler-demo";
    private static final String API = BASE + "/integrated";
    private static final String VERSION = "X-HC-Demo-Plan-Version";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired DataSource dataSource;

    @Test
    void enforcesTheLocalSchedulerBoundaryAndRejectsCallerSuppliedFacts() throws Exception {
        assertThrows(SQLNonTransientConnectionException.class, () -> dataSource.getConnection());
        assertThrows(SQLNonTransientConnectionException.class, () -> dataSource.getConnection("unused", "unused"));
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(get(API).with(user("reader").roles("V2_READ"))).andExpect(status().isForbidden());
        mvc.perform(get(API).with(httpBasic(USERNAME, PASSWORD))
                        .with(request -> { request.setRemoteAddr("192.0.2.8"); return request; }))
                .andExpect(status().isForbidden());
        mvc.perform(post(API + "/initial").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isForbidden());
        mvc.perform(command("/initial").contentType("application/json").content("{\"dataClass\":\"FORMAL\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(API).with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.patients.length()").value(10))
                .andExpect(jsonPath("$.dataClass").value("SYNTHETIC"))
                .andExpect(jsonPath("$.publicationStatus").value("NOT_PUBLISHED"));
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void realSolverCompletesTheHttpWorkflowWithJdbcUnavailable() throws Exception {
        mvc.perform(command("/initial")).andExpect(status().isAccepted());
        var candidate = await("INITIAL_RUNNING");
        assertEquals("INITIAL_READY", candidate.path("status").asText(), candidate::toString);
        assertTrue(candidate.path("assignments").isEmpty());
        var applied = json.readTree(mvc.perform(command("/apply")
                        .header(VERSION, candidate.path("candidateVersion").asText()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        String version = applied.path("planVersion").asText();
        var first = applied.at("/assignments/0");
        String patient = first.path("patientId").asText();
        String station = first.path("stationId").asText();
        mvc.perform(check(patient, version, "S999")).andExpect(status().isOk()).andExpect(jsonPath("$.allowed").value(false));
        mvc.perform(check(patient, "expired", station)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));
        String code = issueCode(patient, version, station);
        mvc.perform(command("/ws2").header("X-HC-Demo-Code", code)).andExpect(status().isBadRequest());
        mvc.perform(complete(patient, version, station, code)).andExpect(status().isOk());
        mvc.perform(complete(patient, version, station, code)).andExpect(status().isConflict());
        var after = await("REPLANNING");
        assertEquals("ACTIVE", after.path("status").asText(), after::toString);
        String updatedVersion = after.path("planVersion").asText();
        assertNotEquals(version, updatedVersion);
        assertEquals(1, after.path("completedCount").asInt());
        assertEquals(38, after.path("assignments").size());
        assertEquals("PASSED", after.path("javaValidation").asText());
        assertEquals("NOT_PUBLISHED", after.path("publicationStatus").asText());
        mvc.perform(check(patient, version, station)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_PLAN"));
        var second = java.util.stream.StreamSupport.stream(after.path("assignments").spliterator(), false)
                .filter(row -> !patient.equals(row.path("patientId").asText())).findFirst().orElseThrow();
        String nextPatient = second.path("patientId").asText();
        String nextStation = second.path("stationId").asText();
        String nextCode = issueCode(nextPatient, updatedVersion, nextStation);
        mvc.perform(complete(nextPatient, updatedVersion, nextStation, nextCode)).andExpect(status().isOk());
        var secondReplan = await("REPLANNING");
        assertEquals("ACTIVE", secondReplan.path("status").asText(), secondReplan::toString);
        assertEquals("PASSED", secondReplan.path("javaValidation").asText());
        assertEquals(37, secondReplan.path("assignments").size());
        assertEquals(patient, secondReplan.at("/completed/0/assignment/patientId").asText());
        assertEquals(nextPatient, secondReplan.at("/completed/1/assignment/patientId").asText());
        assertNotEquals(updatedVersion, secondReplan.path("planVersion").asText());
    }

    private String issueCode(String patient, String version, String station) throws Exception {
        return json.readTree(mvc.perform(check(patient, version, station)).andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true)).andReturn().getResponse().getContentAsByteArray())
                .path("code1").asText();
    }

    private JsonNode await(String running) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(18).toNanos();
        do {
            var view = json.readTree(mvc.perform(get(API).with(httpBasic(USERNAME, PASSWORD)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            if (!running.equals(view.path("status").asText())) return view;
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        return fail("Integrated solver did not reach a terminal state");
    }

    private MockHttpServletRequestBuilder complete(String patient, String version, String station, String code) throws Exception {
        return command("/ws2").header(VERSION, version).header("X-HC-Demo-Station", station)
                .header("X-HC-Demo-Patient", patient).header("X-HC-Demo-Code", code);
    }

    private MockHttpServletRequestBuilder check(String patient, String version, String station) throws Exception {
        return command("/ws1").header(VERSION, version).header("X-HC-Demo-Station", station)
                .header("X-HC-Demo-Patient", patient);
    }

    private MockHttpServletRequestBuilder command(String path) throws Exception {
        var csrf = mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return post(API + path).with(httpBasic(USERNAME, PASSWORD)).header("Origin", "http://127.0.0.1:5173")
                .cookie(csrf.getCookie("HC_V2_SCHEDULER_CSRF"))
                .header("X-HC-SCHEDULER-CSRF", json.readTree(csrf.getContentAsByteArray()).path("token").asText());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestRuntime {
        @Bean @Primary
        IntegratedDemoService offlineWorkflow(SchedulerDemoWorker worker) {
            String python = System.getProperty("scheduler.dynamic.python");
            String scripts = Path.of("../scheduler-offline").toAbsolutePath().normalize().toString();
            return new IntegratedDemoService(SchedulerDemoConfiguration.adapter(SchedulerTestEngine.strategy(), python, scripts, null),
                    new DynamicRouteAnalysis(SchedulerDemoConfiguration.adapter(SchedulerTestEngine.dynamicAnalysis(), python, scripts, null)),
                    worker, true);
        }
    }
}
