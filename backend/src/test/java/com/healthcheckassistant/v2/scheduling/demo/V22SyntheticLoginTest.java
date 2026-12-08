package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"V2_SCHEDULER_INTEGRATED_ENABLED=true", "V2_DEMO_PLANSTORE_ENABLED=true",
        "spring.datasource.hikari.jdbc-url=jdbc:oracle:thin:@//127.0.0.1:1/UNUSED",
        "spring.datasource.jndi-name=java:comp/env/jdbc/unavailable"})
@AutoConfigureMockMvc
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = V22SyntheticLoginTest.Environment.class)
@Import(IntegratedDemoPlanStoreApiTest.Seeded.class)
@DirtiesContext
class V22SyntheticLoginTest {
    private static final String WEB = "/api/v2/scheduler-demo/integrated";
    private static final String ORIGIN = "http://127.0.0.1:5173";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    public static final class Environment implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override public void initialize(ConfigurableApplicationContext context) {
            new IntegratedDemoPatientAccountTest.Environment().initialize(context);
            var sources = context.getEnvironment().getPropertySources();
            String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            var values = new HashMap<>(((SystemEnvironmentPropertySource) sources.get(name)).getSource());
            values.put("V2_EXECUTION_TEST_USERNAME", IntegratedDemoPlanStoreApiTest.WRITER);
            values.put("V2_EXECUTION_TEST_PASSWORD", IntegratedDemoPlanStoreApiTest.WRITER_PASSWORD);
            values.put("V2_DEMO_ONE_CLICK_ENABLED", "true");
            sources.replace(name, new SystemEnvironmentPropertySource(name, values));
        }
    }

    @Test
    void oneLoginPerRoleWithCsrfAndPatientScopeAcrossTheExistingChains() throws Exception {
        String admin = login("{\"role\":\"ADMIN\"}");
        String staff = login("{\"role\":\"STAFF\"}");
        String patient = login("{\"role\":\"PATIENT\",\"patientId\":\"P002\"}");
        String session = "/api/v2/sessions/" + IntegratedDemoPlanStoreTest.FIXTURE.sessionId;

        mvc.perform(get(WEB + "/initial-comparison").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NOT_REQUESTED"));
        var schedulerCsrf = mvc.perform(get("/api/v2/scheduler-demo/csrf").header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse();
        mvc.perform(post(WEB + "/initial-comparison").header("Authorization", admin).header("Origin", ORIGIN)
                .cookie(schedulerCsrf.getCookie("HC_V2_SCHEDULER_CSRF"))
                .header("X-HC-SCHEDULER-CSRF", json.readTree(schedulerCsrf.getContentAsByteArray()).path("token").asText()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_STATE_CHANGED"));
        mvc.perform(get(WEB + "/initial-comparison").header("Authorization", staff)).andExpect(status().isForbidden());
        mvc.perform(get(WEB).header("Authorization", staff)).andExpect(status().isOk());
        mvc.perform(get(WEB).header("Authorization", patient)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/scheduler-demo/strategies").header("Authorization", staff)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/scheduler-demo/strategies").header("Authorization", admin))
                .andExpect(result -> org.junit.jupiter.api.Assertions.assertNotEquals(403, result.getResponse().getStatus()));
        mvc.perform(post(WEB + "/retry").header("Authorization", staff).header("Origin", ORIGIN)
                .header("X-HC-SCHEDULER-CSRF", "unused")).andExpect(status().isForbidden());
        mvc.perform(get(WEB + "/me").header("Authorization", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.patientId").value("P002"))
                .andExpect(jsonPath("$.nextStationStatus").value("CURRENT_PLAN"));
        mvc.perform(get(WEB + "/mobile/patients/P001").header("Authorization", patient)
                .header("X-HC-Demo-Client", "android-synthetic")).andExpect(status().isForbidden());
        mvc.perform(get(WEB + "/mobile/directory").header("Authorization", staff)
                .header("X-HC-Demo-Client", "android-synthetic")).andExpect(status().isOk());
        mvc.perform(get(session + "/plan-state").header("Authorization", staff)).andExpect(status().isOk());
        mvc.perform(get(session + "/plan-state").header("Authorization", patient)).andExpect(status().isForbidden());

        var issued = mvc.perform(get("/api/v2/plan-store/csrf").header("Authorization", staff))
                .andExpect(status().isOk()).andReturn().getResponse();
        var cookie = issued.getCookie("HC_V2_PLANSTORE_CSRF");
        String token = json.readTree(issued.getContentAsByteArray()).path("token").asText();
        String task = IntegratedDemoPlanStoreTest.plan().slots().get(0).taskId();
        mvc.perform(post(session + "/tasks/" + task + "/start").header("Authorization", staff)
                .header("Idempotency-Key", "v22-start").header("X-HC-State-Rev", "1")).andExpect(status().isForbidden());
        mvc.perform(post(session + "/tasks/" + task + "/start").header("Authorization", admin)
                .cookie(cookie).header("X-HC-V2-CSRF", token)
                .header("Idempotency-Key", "v22-admin").header("X-HC-State-Rev", "1"))
                .andExpect(status().isForbidden());
        mvc.perform(post(session + "/tasks/" + task + "/start").header("Authorization", staff)
                .cookie(cookie).header("X-HC-V2-CSRF", token)
                .header("Idempotency-Key", "v22-start").header("X-HC-State-Rev", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("APPLIED"));
        mvc.perform(post(session + "/tasks/" + task + "/complete").header("Authorization", staff)
                .cookie(cookie).header("X-HC-V2-CSRF", token)
                .header("Idempotency-Key", "v22-complete").header("X-HC-State-Rev", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("APPLIED"));
        mvc.perform(post(session + "/replans").header("Authorization", staff)
                .cookie(cookie).header("X-HC-V2-CSRF", token).header("X-HC-State-Rev", "3"))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginRequiresLocalClientAndAnExistingPatient() throws Exception {
        mvc.perform(post(WEB + "/login").header("Origin", "https://example.invalid")
                .header("X-HC-Demo-Login", "synthetic").contentType("application/json").content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(WEB + "/login").header("Origin", ORIGIN)
                .contentType("application/json").content("{\"role\":\"ADMIN\"}")).andExpect(status().isForbidden());
        mvc.perform(post(WEB + "/login").header("Origin", ORIGIN).header("X-HC-Demo-Login", "synthetic")
                .with(request -> { request.setRemoteAddr("192.0.2.2"); return request; })
                .contentType("application/json").content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(WEB + "/login").header("Origin", ORIGIN).header("X-HC-Demo-Login", "synthetic")
                .contentType("application/json").content("{\"role\":\"PATIENT\",\"patientId\":\"P011\"}"))
                .andExpect(status().isNotFound());
    }

    private String login(String body) throws Exception {
        var response = mvc.perform(post(WEB + "/login").header("Origin", ORIGIN).header("X-HC-Demo-Login", "synthetic")
                .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.tokenType").value("Bearer")).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsByteArray()).path("accessToken").asText();
    }
}
