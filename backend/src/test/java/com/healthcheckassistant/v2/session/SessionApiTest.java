package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import com.healthcheckassistant.v2.security.V2TestIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.hamcrest.Matchers.*;
import java.util.List;
import java.util.Optional;

@SpringBootTest(properties="spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=V2TestEnvironmentInitializer.class)
class SessionApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean SessionRepository repository;
    @Autowired InMemoryUserDetailsManager users;
    @Autowired PasswordEncoder encoder;
    @BeforeEach void fixture() {
        when(repository.list(any())).thenReturn(new SessionRepository.Page(List.of(),0));
        when(repository.find(anyString())).thenReturn(Optional.empty());
        if (!users.userExists("session-reader")) users.createUser(User.withUsername("session-reader")
                .password(encoder.encode(V2TestIdentity.PASSWORD)).roles("V2_READ").build());
        if (!users.userExists("session-preview-only")) users.createUser(User.withUsername("session-preview-only")
                .password(encoder.encode(V2TestIdentity.PASSWORD)).roles("V2_PREVIEW").build());
    }
    @Test void noSessionsReturnsEmptyPageWithoutCreatingData() throws Exception {
        mvc.perform(get("/api/v2/sessions").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
        verifyNoInteractions(jdbc);
    }
    @Test void exactSessionCodeCanBeUsedToRecoverAnUnknownCreateOutcome() throws Exception {
        mvc.perform(get("/api/v2/sessions").param("sessionCode","fixture-session")
                .with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        verifyNoInteractions(jdbc);
    }
    @Test void existingSessionAndReadinessExposeExactIdsAndBlockers() throws Exception {
        when(repository.find(SessionFixtures.ID)).thenReturn(Optional.of(SessionFixtures.draft()));
        mvc.perform(get("/api/v2/sessions/"+SessionFixtures.ID).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sessionId").value(SessionFixtures.ID))
                .andExpect(jsonPath("$.stateRev").value("9999999999999999997"))
                .andExpect(jsonPath("$.endsAt").isEmpty()).andExpect(jsonPath("$.activeCalRev").isEmpty())
                .andExpect(jsonPath("$.readiness.canOpen").value(false)).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/api/v2/sessions/"+SessionFixtures.ID+"/readiness").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rulesetStatus").value("DRAFT"))
                .andExpect(jsonPath("$.blockers[*].code",hasItems("RULESET_NOT_APPROVED","SESSION_END_MISSING","CAPACITY_UNCONFIRMED","CALENDAR_UNPUBLISHED")))
                .andExpect(jsonPath("$.canExecute").value(false));
        verifyNoInteractions(jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"","/1","/1/readiness"})
    void anonymousIs401(String suffix) throws Exception {
        mvc.perform(get("/api/v2/sessions"+suffix)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        verifyNoInteractions(repository,jdbc);
    }
    @Test void missingReadPermissionAndForgedRoleAreRejected() throws Exception {
        mvc.perform(get("/api/v2/sessions").with(httpBasic("session-preview-only",V2TestIdentity.PASSWORD)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/sessions").header("X-Roles","V2_READ,V2_PREVIEW"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(repository,jdbc);
    }
    @Test void draftListDetailAndReadinessNeedPreview() throws Exception {
        when(repository.find(SessionFixtures.ID)).thenReturn(Optional.of(SessionFixtures.draft()));
        mvc.perform(get("/api/v2/sessions").param("status","DRAFT").with(httpBasic("session-reader",V2TestIdentity.PASSWORD)))
                .andExpect(status().isForbidden());
        for (String suffix : List.of("","/readiness")) mvc.perform(get("/api/v2/sessions/"+SessionFixtures.ID+suffix)
                .with(httpBasic("session-reader",V2TestIdentity.PASSWORD))).andExpect(status().isForbidden());
    }
    @Test void approvedOpenMetadataIsReadableWithoutPreview() throws Exception {
        when(repository.find(SessionFixtures.ID)).thenReturn(Optional.of(SessionFixtures.row("APPROVED","OPEN","1","PUBLISHED",true)));
        mvc.perform(get("/api/v2/sessions/"+SessionFixtures.ID).with(httpBasic("session-reader",V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
    }
    @ParameterizedTest @ValueSource(strings={"","/readiness"})
    void absentSessionIs404(String suffix) throws Exception {
        mvc.perform(get("/api/v2/sessions/1"+suffix).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }
    @ParameterizedTest @ValueSource(strings={"status=APPROVED","size=0","size=101","page=-1","page=2147483648","page=1.5",
            "localDateFrom=2026-02-30","localDateFrom=0000-01-01","localDateFrom=2026-10-20&localDateTo=2026-10-19",
            "versionCode=","unexpected=1","page=0&page=1","size="})
    void invalidQueryIs400BeforeRepository(String query) throws Exception {
        mvc.perform(get("/api/v2/sessions?"+query).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(repository,jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"0","01","10000000000000000000","-1"})
    void invalidIdIs400(String id) throws Exception {
        mvc.perform(get("/api/v2/sessions/"+id).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isBadRequest());verifyNoInteractions(repository,jdbc);
    }
    @Test void detailAndReadinessDoNotAcceptQueryParameters() throws Exception {
        for (String suffix : List.of("","/readiness")) mvc.perform(get("/api/v2/sessions/1"+suffix).param("status","DRAFT")
                .with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD))).andExpect(status().isBadRequest());
        verifyNoInteractions(repository,jdbc);
    }
    @Test void draftWritesRemainDisabledByDefaultAndHeadRemainsDenied() throws Exception {
        mvc.perform(post("/api/v2/sessions").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)).with(csrf()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        mvc.perform(head("/api/v2/sessions").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isForbidden());verifyNoInteractions(repository,jdbc);
    }
    @Test void queryFailuresKeepSanitizedV2ErrorContract() throws Exception {
        when(repository.list(any())).thenThrow(new DataAccessResourceFailureException("sensitive-session-fixture"));
        mvc.perform(get("/api/v2/sessions").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.requestId").isNotEmpty()).andExpect(content().string(not(containsString("sensitive-session-fixture"))));
    }
}
