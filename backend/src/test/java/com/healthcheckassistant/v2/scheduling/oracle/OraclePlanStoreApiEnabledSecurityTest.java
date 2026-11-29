package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import com.healthcheckassistant.v2.security.V2TestIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 07B W1, full application context, offline, API enabled with a mocked service (no Oracle connection): the existing
 * V2 chain admits only authenticated GETs, so the write commands stay closed until a write authorization rule is approved.
 */
@SpringBootTest(properties = {"spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "HC_PLANSTORE_ORACLE_ENABLED=true", "SCHEDULER_ORACLE_SCHEMA=HEALTH_CHECK_TEST",
        "SCHEDULER_ORACLE_URL=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE", "SCHEDULER_ORACLE_USERNAME=SYNTHETIC_READER",
        "SCHEDULER_ORACLE_PASSWORD=synthetic-placeholder", "SCHEDULER_ORACLE_WRITER_URL=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE",
        "SCHEDULER_ORACLE_WRITER_USERNAME=SYNTHETIC_WRITER", "SCHEDULER_ORACLE_WRITER_PASSWORD=synthetic-placeholder"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles({"v2-local-dev", "scheduler-oracle-test"})
@ContextConfiguration(initializers = V2TestEnvironmentInitializer.class)
class OraclePlanStoreApiEnabledSecurityTest {
static final String USER = V2TestIdentity.USERNAME;
static final String PASSWORD = V2TestIdentity.PASSWORD;
    @DynamicPropertySource static void identity(DynamicPropertyRegistry registry) { V2TestIdentity.register(registry); }
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean OraclePlanStoreApiService service;

    @Test void readsNeedTheReadRoleAndWritesStayClosed() throws Exception {
        assertThat(context.getBeansOfType(OraclePlanStoreApiController.class)).hasSize(1);
        assertThat(context.getBeansOfType(PlanStore.class)).isEmpty();
        when(service.planState("1")).thenReturn(new OraclePlanStoreApiService.PlanStateResponse("1", 1, null, null, 0, false,
                List.of(), List.of()));
        mvc.perform(get("/api/v2/sessions/1/plan-state")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/sessions/1/plan-state").with(httpBasic(USER, PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        for (var action : List.of("start", "complete")) {
            mvc.perform(post("/api/v2/sessions/1/tasks/101/" + action).with(httpBasic(USER, PASSWORD)).with(csrf())
                            .header("Idempotency-Key", "k").header("X-HC-State-Rev", "1"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mvc.perform(post("/api/v2/sessions/1/tasks/101/" + action)
                    .header("Idempotency-Key", "k").header("X-HC-State-Rev", "1")).andExpect(status().is4xxClientError());
        }
        verify(service, never()).start(anyString(), anyString(), anyString(), anyString(), any(), any());
        verify(service, never()).complete(anyString(), anyString(), anyString(), anyString(), any(), any());
        verifyNoInteractions(jdbc);
    }
}
