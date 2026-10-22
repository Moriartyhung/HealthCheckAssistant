package com.healthcheckassistant.v2.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ContextConfiguration;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import org.springframework.jdbc.core.RowMapper;
import java.util.List;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "V2_TEST_AUTH_ENABLED=true"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ContextConfiguration(initializers=V2TestEnvironmentInitializer.class)
class V2DisabledAuthenticationTest {
    @Autowired MockMvc mvc;
    @Autowired V2LocalIdentitySource.Identity identity;
    @Autowired InMemoryUserDetailsManager users;
    @Autowired DelegatingFilterProxyRegistrationBean registration;
    @MockitoBean JdbcTemplate jdbc;
    @Test void enableFlagWithoutLocalProfileCreatesNoDefaultUser() throws Exception {
        assertThat(identity.enabled()).isFalse(); assertThat(users.userExists("user")).isFalse();
        mvc.perform(get("/api/v2/rulesets")).andExpect(status().isUnauthorized());
        verifyNoInteractions(jdbc);
    }
    @Test void servletSecurityRegistrationIsV2Only() {
        assertThat(registration.getUrlPatterns()).containsExactly("/api/v2/*");
    }
    @Test void v1ReadIsNotChallengedOrChangedByBasicAndLocalAddressRules() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class))).thenReturn(List.of());
        mvc.perform(get("/api/admin/progress").header("Authorization","Basic !!!")
                        .with(req->{req.setRemoteAddr("192.0.2.10");return req;}))
                .andExpect(status().isOk()).andExpect(content().json("[]",true))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(header().doesNotExist("X-Frame-Options"));
    }
    @Test void v1PostStillUsesItsOriginalValidationWithoutCsrfOrLogin() throws Exception {
        mvc.perform(post("/api/ws1/check").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"message\":\"請提供受檢者與站點代碼\"}",true));
        verifyNoInteractions(jdbc);
    }
    @Test void v1MatrixPathDoesNotAcquireANewSecurityFirewallRule() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class))).thenReturn(List.of());
        mvc.perform(get("/api/admin/progress;legacy=1"))
                .andExpect(status().isOk()).andExpect(content().json("[]",true));
    }
}
