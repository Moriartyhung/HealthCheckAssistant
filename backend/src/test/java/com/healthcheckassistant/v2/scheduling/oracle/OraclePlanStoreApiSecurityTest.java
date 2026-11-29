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

/** Stage 07B W1, full application context, offline: by default the plan-store API and the Oracle store do not exist. */
@SpringBootTest(properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = V2TestEnvironmentInitializer.class)
class OraclePlanStoreApiSecurityTest {
static final String USER = V2TestIdentity.USERNAME;
static final String PASSWORD = V2TestIdentity.PASSWORD;
    @DynamicPropertySource static void identity(DynamicPropertyRegistry registry) { V2TestIdentity.register(registry); }
    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @MockitoBean JdbcTemplate jdbc;

    @Test void theApiAndTheOracleStoreDoNotExist() throws Exception {
        assertThat(context.getBeansOfType(OraclePlanStoreApiService.class)).isEmpty();
        assertThat(context.getBeansOfType(OraclePlanStoreApiController.class)).isEmpty();
        assertThat(context.getBeansOfType(PlanStore.class)).isEmpty();
        mvc.perform(get("/api/v2/sessions/1/plan-state").with(httpBasic(USER, PASSWORD))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v2/tasks/101/executions").with(httpBasic(USER, PASSWORD))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").with(httpBasic(USER, PASSWORD)).with(csrf())
                .header("Idempotency-Key", "k").header("X-HC-State-Rev", "0")).andExpect(status().isForbidden());
        verifyNoInteractions(jdbc);
    }
}
