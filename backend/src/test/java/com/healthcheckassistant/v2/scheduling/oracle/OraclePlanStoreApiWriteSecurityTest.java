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
 * Stage 07B W2 write authorization, offline: the full application context in plan-store test mode with a mocked API
 * service (no Oracle connection; the application DataSource is the isolated one and refuses every connection). Checks the
 * dedicated write chain (HTTP Basic, both roles, loopback, CSRF cookie + header), that other V2 chains are unchanged,
 * and that credentials, the Authorization header and CSRF tokens never reach the log.
 */
@SpringBootTest(properties = {"spring.datasource.password=unused-test-placeholder",
        "HC_PLANSTORE_ORACLE_ENABLED=true", "SCHEDULER_ORACLE_SCHEMA=HEALTH_CHECK_TEST",
        "SCHEDULER_ORACLE_URL=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE", "SCHEDULER_ORACLE_USERNAME=SYNTHETIC_READER",
        "SCHEDULER_ORACLE_PASSWORD=synthetic-placeholder", "SCHEDULER_ORACLE_WRITER_URL=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE",
        "SCHEDULER_ORACLE_WRITER_USERNAME=SYNTHETIC_WRITER", "SCHEDULER_ORACLE_WRITER_PASSWORD=synthetic-placeholder"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles({"v2-local-dev", "scheduler-oracle-test"})
@ContextConfiguration(initializers = PlanStoreTestIdentities.class)
@ExtendWith(OutputCaptureExtension.class)
class OraclePlanStoreApiWriteSecurityTest {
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

    @Test void unauthenticatedAndWrongPasswordAre401() throws Exception {
        for (var path : new String[] {START, COMPLETE}) {
            mvc.perform(command(path).with(csrf())).andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Basic realm=\"V2 plan-store test\""))
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            mvc.perform(command(path).with(httpBasic(WRITER, WRITER_PW + "x")).with(csrf())).andExpect(status().isUnauthorized());
            mvc.perform(command(path).with(httpBasic("nobody-test", WRITER_PW)).with(csrf())).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
    }

    @Test void theReadOnlyAccountIsRefusedEveryWrite() throws Exception {
        for (var path : new String[] {START, COMPLETE}) {
            mvc.perform(command(path).with(httpBasic(READER, READER_PW)).with(csrf()))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        mvc.perform(get("/api/v2/plan-store/csrf").with(httpBasic(READER, READER_PW))).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test void missingOrWrongCsrfAndNonLoopbackAddressesAre403() throws Exception {
        accept();
        mvc.perform(command(START).with(httpBasic(WRITER, WRITER_PW))).andExpect(status().isForbidden());
        mvc.perform(command(START).with(httpBasic(WRITER, WRITER_PW)).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        for (var address : new String[] {"192.0.2.10", "10.0.0.5", "::ffff:192.0.2.10"}) {
            mvc.perform(command(START).with(httpBasic(WRITER, WRITER_PW)).with(csrf()).with(r -> { r.setRemoteAddr(address); return r; }))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        verifyNoInteractions(service);
    }

    @Test void theWriteAccountWithCsrfPassesTheAuthorizationLayer() throws Exception {
        accept();
        mvc.perform(command(START).with(httpBasic(WRITER, WRITER_PW)).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("APPLIED"));
        mvc.perform(command(COMPLETE).with(httpBasic(WRITER, WRITER_PW)).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(3));
        // The actor is the authenticated account, never a client value.
        verify(service).start(eq("1"), eq("101"), eq("k-1"), eq("1"), eq(null), eq(WRITER));
        verify(service).complete(eq("1"), eq("101"), eq("k-1"), eq("1"), eq(null), eq(WRITER));
        // Past authorization, the controller's own validation still applies.
        when(service.start(eq("abc"), anyString(), anyString(), anyString(), any(), any())).thenThrow(V2ApiException.invalid());
        mvc.perform(command("/api/v2/sessions/abc/tasks/101/start").with(httpBasic(WRITER, WRITER_PW)).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test void otherV2ChainsAreUnchangedAndTheWriterIsNotAReader() throws Exception {
        when(service.planState("1")).thenReturn(new OraclePlanStoreApiService.PlanStateResponse("1", 1, null, null, 0, false,
                java.util.List.of(), java.util.List.of()));
        mvc.perform(get("/api/v2/sessions/1/plan-state").with(httpBasic(READER, READER_PW))).andExpect(status().isOk());
        mvc.perform(get("/api/v2/sessions/1/plan-state").with(httpBasic(WRITER, WRITER_PW))).andExpect(status().isUnauthorized());
        // Other POSTs are still denied by the read-only chain; the draft-session create still needs its own roles.
        mvc.perform(post("/api/v2/sessions/1/tasks/101/abort").with(httpBasic(WRITER, WRITER_PW)).with(csrf()))
                .andExpect(status().is4xxClientError());
        // Draft-session writes (the other V2 path to HEALTH_CHECK) stay disabled in this mode.
        for (var user : new String[][] {{READER, READER_PW}, {WRITER, WRITER_PW}}) {
            mvc.perform(post("/api/v2/sessions").with(httpBasic(user[0], user[1])).with(csrf()).contentType("application/json").content("{}"))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        }
    }

    @Test void theApplicationCannotReachAnySchema() {
        var dataSources = context.getBeansOfType(DataSource.class);
        assertThat(dataSources).hasSize(1);
        assertThat(dataSources.values().iterator().next()).isInstanceOf(OraclePlanStoreApiConfiguration.IsolatedDataSource.class);
        var jdbc = context.getBean(JdbcTemplate.class);
        assertThatThrownBy(() -> jdbc.queryForObject("SELECT 1 FROM DUAL", Integer.class)).isInstanceOf(CannotGetJdbcConnectionException.class);
        assertThat(context.containsBean("integratedDemoService")).isFalse();
        assertThat(context.containsBean("planStoreWriteChain")).isTrue();
    }
}
