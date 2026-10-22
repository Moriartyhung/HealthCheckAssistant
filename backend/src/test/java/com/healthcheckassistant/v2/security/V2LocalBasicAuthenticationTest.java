package com.healthcheckassistant.v2.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.healthcheckassistant.v2.definition.DefinitionRepository;
import com.healthcheckassistant.v2.definition.dto.RulesetSummary;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(properties="spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=V2TestEnvironmentInitializer.class)
class V2LocalBasicAuthenticationTest {
    static final String USER = V2TestIdentity.USERNAME;
    static final String PASSWORD = V2TestIdentity.PASSWORD;
    @DynamicPropertySource static void identity(DynamicPropertyRegistry registry) {
        V2TestIdentity.register(registry);
    }
    @Autowired MockMvc mvc;
    @Autowired InMemoryUserDetailsManager users;
    @Autowired PasswordEncoder encoder;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean DefinitionRepository repository;
    static final String VERSION="TCHR2026_608BA873D2379FB0B04A";

    @BeforeEach void fixtures() {
        // Additional identities exist only in this isolated test context, with real password authentication.
        if (!users.userExists("reader-fixture")) users.createUser(User.withUsername("reader-fixture")
                .password(encoder.encode(PASSWORD)).roles("V2_READ").build());
        if (!users.userExists("preview-only-fixture")) users.createUser(User.withUsername("preview-only-fixture")
                .password(encoder.encode(PASSWORD)).roles("V2_PREVIEW").build());
        when(repository.listRulesets("APPROVED")).thenReturn(List.of());
        var draft=new RulesetSummary("9999999999999900001",VERSION,"DRAFT","08:00",null,null,true,false,false);
        when(repository.listRulesets("DRAFT")).thenReturn(List.of(draft));
        when(repository.findSummary(VERSION)).thenReturn(Optional.of(draft));
        when(repository.offerings(draft.rulesetId(),null,null)).thenReturn(List.of());
    }

    @Test void environmentIdentityCanAuthenticateUsingBasic() throws Exception {
        String basic = "Basic " + Base64.getEncoder().encodeToString((USER+":"+PASSWORD).getBytes(StandardCharsets.UTF_8));
        mvc.perform(get("/api/v2/rulesets").header("Authorization",basic))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test void anonymousAndWrongPasswordAre401WithoutRepositoryAccess() throws Exception {
        mvc.perform(get("/api/v2/rulesets")).andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate")).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/v2/rulesets").with(httpBasic(USER,PASSWORD+"-incorrect")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        verifyNoInteractions(repository,jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"Basic !!!","Bearer unsupported"})
    void malformedOrUnsupportedCredentialsAreRejected(String authorization) throws Exception {
        mvc.perform(get("/api/v2/rulesets").header("Authorization",authorization)).andExpect(status().isUnauthorized());
        verifyNoInteractions(repository,jdbc);
    }
    @Test void previewOnlyCannotReplaceReadPermission() throws Exception {
        mvc.perform(get("/api/v2/rulesets").with(httpBasic("preview-only-fixture",PASSWORD)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(repository,jdbc);
    }
    @Test void readPermissionDoesNotAllowDraftListOrChildData() throws Exception {
        mvc.perform(get("/api/v2/rulesets").with(httpBasic("reader-fixture",PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v2/rulesets").param("status","DRAFT").with(httpBasic("reader-fixture",PASSWORD)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/rulesets/"+VERSION+"/offerings").with(httpBasic("reader-fixture",PASSWORD)))
                .andExpect(status().isForbidden());
        verify(repository,never()).offerings(anyString(),any(),any());
    }
    @Test void previewPermissionReturnsDraftWithoutPublishingOrCreatingSession() throws Exception {
        mvc.perform(get("/api/v2/rulesets").param("status","DRAFT").with(httpBasic(USER,PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.items[0].previewOnly").value(true))
                .andExpect(jsonPath("$.items[0].operationallyUsable").value(false))
                .andExpect(cookie().doesNotExist("JSESSIONID"));
        mvc.perform(get("/api/v2/rulesets/"+VERSION+"/offerings").with(httpBasic(USER,PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rulesetStatus").value("DRAFT"));
    }
    @Test void nonGetRemainsDeniedEvenWithValidPasswordAndCsrfToken() throws Exception {
        mvc.perform(post("/api/v2/rulesets").with(httpBasic(USER,PASSWORD)).with(csrf()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head("/api/v2/rulesets").with(httpBasic(USER,PASSWORD)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository,jdbc);
    }
    @Test void remoteRequestsCannotSpoofLoopbackUsingForwardedHeaders() throws Exception {
        mvc.perform(get("/api/v2/rulesets").with(httpBasic(USER,PASSWORD))
                .header("X-Forwarded-For","127.0.0.1").with(req->{req.setRemoteAddr("192.0.2.99");return req;}))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository,jdbc);
    }
    @Test void authenticationDoesNotCarryOverToNextRequest() throws Exception {
        mvc.perform(get("/api/v2/rulesets").with(httpBasic(USER,PASSWORD))).andExpect(status().isOk());
        mvc.perform(get("/api/v2/rulesets")).andExpect(status().isUnauthorized());
    }
}
