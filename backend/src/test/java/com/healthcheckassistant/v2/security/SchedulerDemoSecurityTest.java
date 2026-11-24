package com.healthcheckassistant.v2.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = SchedulerDemoSecurityTest.DemoEnvironment.class)
@Import({SchedulerDemoSecurityTest.DemoTestDataSource.class, SchedulerDemoSecurityTest.CommandProbe.class})
class SchedulerDemoSecurityTest {
    private static final String BASE = "/api/v2/scheduler-demo";
    private static final String CSRF_HEADER = "X-HC-SCHEDULER-CSRF";
    private static final String CSRF_COOKIE = "HC_V2_SCHEDULER_CSRF";
    private static final String ORIGIN = "http://127.0.0.1:5173";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void csrfRequiresBasicAuthenticationAndBothRoles() throws Exception {
        mvc.perform(get(BASE + "/csrf")).andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD + "-wrong")))
                .andExpect(status().isUnauthorized());
        for (String role : new String[]{"V2_READ", "V2_PREVIEW"}) {
            mvc.perform(get(BASE + "/csrf").with(user("role-fixture").roles(role)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test void rejectsRemoteAddressesAndMismatchedOrDuplicateOrigins() throws Exception {
        mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD))
                        .header("X-Forwarded-For", "127.0.0.1")
                        .with(request -> { request.setRemoteAddr("192.0.2.10"); return request; }))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD))
                        .header("Origin", "http://127.0.0.1:5174"))
                .andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD))
                        .header("Origin", ORIGIN, "http://localhost:5173"))
                .andExpect(status().isForbidden());
    }

    @Test void postRequiresAnAllowedOriginAndDedicatedTokenHeader() throws Exception {
        var response = mvc.perform(get(BASE + "/csrf").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(cookie().path(CSRF_COOKIE, BASE)).andExpect(cookie().httpOnly(CSRF_COOKIE, true))
                .andExpect(cookie().doesNotExist("JSESSIONID")).andReturn().getResponse();
        Cookie tokenCookie = response.getCookie(CSRF_COOKIE);
        String token = json.readTree(response.getContentAsString()).get("token").asText();
        assertThat(token).isNotBlank();
        assertThat(tokenCookie.getAttribute("SameSite")).isEqualTo("Strict");

        mvc.perform(post(BASE + "/security-probe").with(httpBasic(USERNAME, PASSWORD))
                        .cookie(tokenCookie).header(CSRF_HEADER, token))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/security-probe").with(httpBasic(USERNAME, PASSWORD))
                        .header("Origin", "https://localhost:5173").cookie(tokenCookie).header(CSRF_HEADER, token))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/security-probe").with(httpBasic(USERNAME, PASSWORD))
                        .header("Origin", ORIGIN).cookie(tokenCookie).header("X-HC-V2-CSRF", token).param("_csrf", token))
                .andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/security-probe").with(httpBasic(USERNAME, PASSWORD))
                        .header("Origin", ORIGIN).cookie(tokenCookie).header(CSRF_HEADER, "bad-token"))
                .andExpect(status().isForbidden());
        for (String allowed : new String[]{ORIGIN, "http://localhost:5173"}) {
            mvc.perform(post(BASE + "/security-probe").with(httpBasic(USERNAME, PASSWORD))
                            .header("Origin", allowed).cookie(tokenCookie).header(CSRF_HEADER, token))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        }
    }

    public static final class DemoEnvironment implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override public void initialize(ConfigurableApplicationContext context) {
            new V2TestEnvironmentInitializer().initialize(context);
            var sources = context.getEnvironment().getPropertySources();
            String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
            var current = (SystemEnvironmentPropertySource) sources.get(name);
            var values = new HashMap<>(current.getSource());
            values.put("V2_SCHEDULER_DEMO_ENABLED", "true");
            sources.replace(name, new SystemEnvironmentPropertySource(name, values));
        }
    }

    @TestComponent
    @RestController
    static class CommandProbe {
        @PostMapping(BASE + "/security-probe")
        String postProbe() { return "command accepted"; }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class DemoTestDataSource {
        @Bean JdbcTemplate jdbcTemplate() {
            return new JdbcTemplate(new DriverManagerDataSource());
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
@Import(SchedulerDemoSecurityTest.DemoTestDataSource.class)
class SchedulerDemoDisabledSecurityTest {
    @Autowired MockMvc mvc;

    @Test void springPropertyCannotSubstituteForExplicitOsOptIn() throws Exception {
        mvc.perform(get("/api/v2/scheduler-demo/csrf").with(httpBasic(USERNAME, PASSWORD)))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }
}
