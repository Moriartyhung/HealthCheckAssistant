package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.V2TestIdentity;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Stage 07B W2, offline: the real cookie-plus-header CSRF flow of the plan-store write chain, in its own application
 * context (spring-security-test's {@code csrf()} wraps a chain's token repository, so it is never used here), and no
 * credential, Authorization header or token in the log. Mocked API service; no Oracle connection.
 */
@SpringBootTest(properties = {"spring.datasource.password=unused-test-placeholder", "plan-store.test.context=csrf-flow",
        "HC_PLANSTORE_ORACLE_ENABLED=true", "SCHEDULER_ORACLE_SCHEMA=HEALTH_CHECK_TEST",
        "SCHEDULER_ORACLE_URL=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE", "SCHEDULER_ORACLE_USERNAME=SYNTHETIC_READER",
        "SCHEDULER_ORACLE_PASSWORD=synthetic-placeholder", "SCHEDULER_ORACLE_WRITER_URL=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE",
        "SCHEDULER_ORACLE_WRITER_USERNAME=SYNTHETIC_WRITER", "SCHEDULER_ORACLE_WRITER_PASSWORD=synthetic-placeholder"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles({"v2-local-dev", "scheduler-oracle-test"})
@ContextConfiguration(initializers = PlanStoreTestIdentities.class)
@ExtendWith(OutputCaptureExtension.class)
@org.springframework.test.annotation.DirtiesContext
class OraclePlanStoreApiCsrfFlowTest {
    private static final String READER = PlanStoreTestIdentities.READER;
    private static final String READER_PW = PlanStoreTestIdentities.READER_PASSWORD;
    private static final String WRITER = PlanStoreTestIdentities.WRITER;
    private static final String WRITER_PW = PlanStoreTestIdentities.WRITER_PASSWORD;
    private static final String START = "/api/v2/sessions/1/tasks/101/start";
    private static final String COMPLETE = "/api/v2/sessions/1/tasks/101/complete";

    @DynamicPropertySource static void identity(DynamicPropertyRegistry registry) { V2TestIdentity.register(registry); }

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockitoBean OraclePlanStoreApiService service;
    private final ObjectMapper json = new ObjectMapper();

    private static MockHttpServletRequestBuilder command(String path) {
        return post(path).header("Idempotency-Key", "k-1").header("X-HC-State-Rev", "1");
    }

    private void accept() {
        when(service.start(anyString(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new OraclePlanStoreApiService.CommandResponse("1", "101", "APPLIED", 2, 600));
        when(service.complete(anyString(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new OraclePlanStoreApiService.CommandResponse("1", "101", "APPLIED", 3, 630));
    }

    @Test void theCookieAndHeaderCsrfFlowWorksEndToEnd(CapturedOutput output) throws Exception {
        accept();
        mvc.perform(get("/api/v2/plan-store/csrf")).andExpect(status().isUnauthorized());
        var issued = mvc.perform(get("/api/v2/plan-store/csrf").with(httpBasic(WRITER, WRITER_PW)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.headerName").value("X-HC-V2-CSRF")).andReturn();
        Cookie cookie = issued.getResponse().getCookie("HC_V2_PLANSTORE_CSRF");
        assertThat(cookie).isNotNull();
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/api/v2");
        String token = json.readTree(issued.getResponse().getContentAsString()).get("token").asText();
        mvc.perform(command(START).with(httpBasic(WRITER, WRITER_PW)).cookie(cookie).header("X-HC-V2-CSRF", token))
                .andExpect(status().isOk());
        mvc.perform(command(START).with(httpBasic(WRITER, WRITER_PW)).cookie(cookie).header("X-HC-V2-CSRF", "forged-" + token))
                .andExpect(status().isForbidden());
        mvc.perform(command(START).with(httpBasic(WRITER, WRITER_PW)).header("X-HC-V2-CSRF", token)).andExpect(status().isForbidden());
        // Nothing sensitive reached the log.
        String basic = Base64.getEncoder().encodeToString((WRITER + ":" + WRITER_PW).getBytes(StandardCharsets.UTF_8));
        assertThat(output.getAll()).doesNotContain(WRITER_PW).doesNotContain(READER_PW).doesNotContain(basic)
                .doesNotContain(token).doesNotContain(cookie.getValue());
    }

}
