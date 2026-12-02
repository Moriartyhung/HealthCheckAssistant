package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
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

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * V2.1 U1: each synthetic patient logs in with its own id and the shared demo password and reads only its own visit;
 * the server decides the patient from the login. Patient accounts reach nothing else. Seeded verified plan, no solver.
 */
@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = IntegratedDemoPatientAccountTest.Environment.class)
@Import(IntegratedDemoPatientAccountTest.Seeded.class)
@DirtiesContext
class IntegratedDemoPatientAccountTest {
    private static final String BASE = "/api/v2/scheduler-demo";
    private static final String SHARED = secret();
    private static final String ANDROID = "android-synthetic";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private static String secret() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static final class Environment implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override public void initialize(ConfigurableApplicationContext context) {
            new V2TestEnvironmentInitializer().initialize(context);
            var sources = context.getEnvironment().getPropertySources();
            String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            var values = new HashMap<>(((SystemEnvironmentPropertySource) sources.get(name)).getSource());
            values.put("V2_SCHEDULER_DEMO_ENABLED", "true");
            values.put("V2_DEMO_PATIENT_ACCOUNTS_ENABLED", "true");
            values.put("V2_DEMO_PATIENT_PASSWORD", SHARED);
            sources.replace(name, new SystemEnvironmentPropertySource(name, values));
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Seeded {
        @Bean @Primary
        IntegratedDemoService seededPatientDemo(SchedulerDemoWorker worker) {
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

    private MockHttpServletRequestBuilder mobile(MockHttpServletRequestBuilder request) {
        return request.header("X-HC-Demo-Client", ANDROID);
    }

    @Test
    void eachPatientReadsOnlyItsOwnVisitOnWebAndAndroidWithTheSameAccount() throws Exception {
        var fixture = IntegratedDemoPlanStoreTest.FIXTURE;
        for (int index : new int[]{0, 1}) {
            var visit = fixture.visits.get(index);
            String patient = visit.patientId();
            var web = read(mvc.perform(get(BASE + "/integrated/me").with(httpBasic(patient, SHARED))).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store")));
            var android = read(mvc.perform(mobile(get(BASE + "/integrated/mobile/me")).with(httpBasic(patient, SHARED)))
                    .andExpect(status().isOk()));
            assertEquals(patient, web.path("patientId").asText());
            // Server time and elapsed time of the progress block move between the two calls; the rest is identical.
            ((com.fasterxml.jackson.databind.node.ObjectNode) web).remove("progress");
            ((com.fasterxml.jackson.databind.node.ObjectNode) android).remove("progress");
            assertEquals(web, android, "Web and the Patient App read the same patient-scoped model");
            assertEquals("SYNTHETIC", web.path("dataClass").asText());
            assertEquals(visit.exams().size(), web.path("exams").size());
            var own = visit.exams().stream().map(IntegratedDemoFixture.ExamEntry::taskId).toList();
            for (var exam : web.path("exams")) assertTrue(own.contains(exam.path("taskId").asText()));
            assertTrue(web.path("guidanceAvailable").asBoolean());
            assertTrue(own.contains(web.at("/next/taskId").asText()));
            String other = fixture.visits.get(1 - index).patientId();
            assertFalse(web.toString().contains("\"" + other + "\""), "no other patient's id appears");
        }
    }

    @Test
    void patientAccountsReachNothingElseAndStaffCannotUseThePatientPaths() throws Exception {
        String patient = IntegratedDemoPlanStoreTest.FIXTURE.visits.get(0).patientId();
        String other = IntegratedDemoPlanStoreTest.FIXTURE.visits.get(1).patientId();
        // Wrong password, unknown patient, lower case and no login are not authenticated.
        mvc.perform(get(BASE + "/integrated/me").with(httpBasic(patient, SHARED + "x"))).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/integrated/me").with(httpBasic("P999", SHARED))).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/integrated/me").with(httpBasic(patient.toLowerCase(), SHARED))).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/integrated/me")).andExpect(status().isUnauthorized());
        // A patient cannot read the full view, the roster, another patient, a station, or send commands.
        for (var forbidden : new MockHttpServletRequestBuilder[]{
                get(BASE + "/integrated"), mobile(get(BASE + "/integrated/mobile/directory")),
                mobile(get(BASE + "/integrated/mobile/patients/" + other)), mobile(get(BASE + "/integrated/mobile/patients/" + patient)),
                mobile(get(BASE + "/integrated/mobile/stations/S001")), get(BASE + "/scenarios"), get(BASE + "/csrf")}) {
            mvc.perform(forbidden.with(httpBasic(patient, SHARED))).andExpect(status().isForbidden());
        }
        var csrf = mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk()).andReturn().getResponse();
        Cookie cookie = csrf.getCookie("HC_V2_SCHEDULER_CSRF");
        String token = json.readTree(csrf.getContentAsByteArray()).path("token").asText();
        mvc.perform(post(BASE + "/integrated/ws1").with(httpBasic(patient, SHARED)).header("Origin", "http://127.0.0.1:5173")
                .cookie(cookie).header("X-HC-SCHEDULER-CSRF", token).header("X-HC-Demo-Patient", patient)
                .header("X-HC-Demo-Station", "S001").header("X-HC-Demo-Plan-Version", "SYN-A")).andExpect(status().isForbidden());
        // The patient account is unknown outside the demo chain.
        int outside = mvc.perform(get("/api/v2/sessions").with(httpBasic(patient, SHARED))).andReturn().getResponse().getStatus();
        assertTrue(outside == 401 || outside == 403 || outside == 404, "no data outside the demo chain: " + outside);
        // The Android path still needs the native client header; staff accounts have no "me".
        mvc.perform(get(BASE + "/integrated/mobile/me").with(httpBasic(patient, SHARED))).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/integrated/me").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isForbidden());
        // Staff and admin keep their full view.
        mvc.perform(get(BASE + "/integrated").with(httpBasic(USERNAME, PASSWORD))).andExpect(status().isOk());
    }
}
