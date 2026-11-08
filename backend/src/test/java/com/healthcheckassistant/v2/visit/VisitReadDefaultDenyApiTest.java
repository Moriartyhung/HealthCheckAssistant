package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=V2TestEnvironmentInitializer.class)
class VisitReadDefaultDenyApiTest {
    @Autowired MockMvc mvc;
    @Autowired org.springframework.security.provisioning.InMemoryUserDetailsManager users;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @ParameterizedTest @ValueSource(strings={"/api/v2/sessions/1/visits","/api/v2/visits/1/tasks"})
    void realBasicIdentityStillCannotReadWithoutScope(String path) throws Exception {
        if(!users.userExists("visit-basic-reader")) users.createUser(org.springframework.security.core.userdetails.User
                .withUsername("visit-basic-reader").password(encoder.encode(com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD))
                .roles("V2_READ","V2_VISIT_READ","V2_PREVIEW").build());
        mvc.perform(get(path).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .httpBasic("visit-basic-reader",com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(jdbc);
    }
    @MockitoBean JdbcTemplate jdbc;
    @ParameterizedTest @ValueSource(strings={"/api/v2/sessions/1/visits","/api/v2/visits/1/tasks"})
    void missingTrustedScopeIsDeniedEvenWithAllReadRoles(String path) throws Exception {
        mvc.perform(get(path).with(user("scoped-reader").roles("V2_READ","V2_VISIT_READ","V2_PREVIEW")))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"/api/v2/sessions/1/visits","/api/v2/visits/1/tasks"})
    void readAndPreviewDoNotGrantPatientRead(String path) throws Exception {
        mvc.perform(get(path).with(user("definition-reader").roles("V2_READ","V2_PREVIEW")))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"/api/v2/sessions/1/visits","/api/v2/visits/1/tasks"})
    void anonymousIs401(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        verifyNoInteractions(jdbc);
    }
}
