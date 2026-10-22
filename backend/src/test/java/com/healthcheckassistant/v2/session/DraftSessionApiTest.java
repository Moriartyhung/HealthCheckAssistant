package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.security.V2TestIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Map;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import java.math.BigDecimal;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.dao.DataIntegrityViolationException;
import java.sql.SQLException;
import jakarta.servlet.http.Cookie;
import com.healthcheckassistant.v2.security.SessionPreparationPolicy;
import com.healthcheckassistant.v2.common.V2ApiException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

@SpringBootTest(properties="spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=DraftSessionApiTest.Enabled.class)
class DraftSessionApiTest {
    // No DataSource auto-configuration in this test: explicitly enable the same service transaction advice.
    @org.springframework.boot.test.context.TestConfiguration
    @org.springframework.transaction.annotation.EnableTransactionManagement
    static class Transactions {}
    public static class Enabled implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        public void initialize(ConfigurableApplicationContext context) {
            context.getEnvironment().getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,Map.of(
                    "V2_TEST_AUTH_ENABLED","true","V2_TEST_USERNAME",V2TestIdentity.USERNAME,
                    "V2_TEST_PASSWORD",V2TestIdentity.PASSWORD,"V2_TEST_PERMISSIONS","V2_READ,V2_PREVIEW",
                    "V2_DRAFT_SESSION_WRITE_ENABLED","true","V2_DRAFT_SESSION_ALLOWED_ORIGINS","http://127.0.0.1:5173")));
        }
    }
    @Autowired MockMvc mvc;
    @Autowired InMemoryUserDetailsManager users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired SessionPreparationPolicy policy;
    @Autowired SessionCommandService service;
    @MockitoBean org.springframework.transaction.PlatformTransactionManager transactions;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean SessionWriteRepository writeRepository;
    @MockitoBean SessionRepository readRepository;
    @BeforeEach void writer() {
        when(transactions.getTransaction(any())).thenAnswer(call->new org.springframework.transaction.support.SimpleTransactionStatus());
        if(!users.userExists("writer-fixture")) users.createUser(User.withUsername("writer-fixture")
                .password(encoder.encode(V2TestIdentity.PASSWORD)).roles("V2_READ","V2_PREVIEW","V2_SESSION_MANAGE").build());
        when(writeRepository.lockRuleset("fixture-version")).thenReturn(Optional.of(
                new SessionWriteRepository.Ruleset(SessionFixtures.RS,"DRAFT","0","08:00")));
        when(writeRepository.nextId()).thenReturn(new BigDecimal(SessionFixtures.ID));
        when(readRepository.find(SessionFixtures.ID)).thenReturn(Optional.of(new SessionSnapshot(SessionFixtures.ID,
                "fixture-session",SessionFixtures.RS,"fixture-version","LIVE","DRAFT",null,null,"Asia/Taipei",null,
                "0","0","DRAFT","08:00",null,null,null,0,43,43)));
        for(var entry:Map.of("no-manage",new String[]{"V2_READ","V2_PREVIEW"},
                "no-preview",new String[]{"V2_READ","V2_SESSION_MANAGE"},
                "no-read",new String[]{"V2_PREVIEW","V2_SESSION_MANAGE"}).entrySet()) {
            if(!users.userExists(entry.getKey())) users.createUser(User.withUsername(entry.getKey())
                    .password(encoder.encode(V2TestIdentity.PASSWORD)).roles(entry.getValue()).build());
        }
    }
    @Test void authenticatedLocalWriterCanGetMaskedCsrfWithoutDatabaseAccess() throws Exception {
        mvc.perform(get("/api/v2/security/csrf").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.headerName").value("X-HC-V2-CSRF"))
            .andExpect(jsonPath("$.token").isNotEmpty()).andExpect(cookie().httpOnly("HC_V2_CSRF",true))
            .andExpect(header().string("Cache-Control","no-store"));
        verifyNoInteractions(jdbc);
    }
    @Test void readinessOnlyAdvertisesPreparationCreationAndNeverOperationalPermissions() throws Exception {
        mvc.perform(get("/api/v2/sessions/"+SessionFixtures.ID).with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.readiness.canSaveDraft").value(true))
                .andExpect(jsonPath("$.readiness.canOpen").value(false)).andExpect(jsonPath("$.readiness.canExecute").value(false))
                .andExpect(jsonPath("$.readiness.canRegisterVisit").value(false)).andExpect(jsonPath("$.readiness.schedulingReady").value(false));
        verifyNoInteractions(writeRepository,jdbc);
    }
    @Test void draftCreateHasAnAuthenticatedCsrfProtectedEntryPoint() throws Exception {
        var token=mvc.perform(get("/api/v2/security/csrf").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        mvc.perform(post("/api/v2/sessions").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD))
                .header("Origin","http://127.0.0.1:5173")
                .cookie(token.getCookie("HC_V2_CSRF"))
                .header("X-HC-V2-CSRF",json.readTree(token.getContentAsString()).get("token").asText())
                .contentType("application/json").content("""
                    {"sessionCode":"fixture-session","versionCode":"fixture-version","expectedRulesetRowVersion":"0",
                     "startsAt":null,"endsAt":null,"timezoneRegion":"Asia/Taipei"}
                    """))
                .andExpect(status().isCreated()).andExpect(header().string("Location","/api/v2/sessions/"+SessionFixtures.ID))
                .andExpect(jsonPath("$.mode").value("LIVE")).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.activeCalRev").isEmpty()).andExpect(jsonPath("$.rowVersion").value("0"))
                .andExpect(jsonPath("$.readiness.canRegisterVisit").value(false))
                .andExpect(jsonPath("$.readiness.canOpen").value(false)).andExpect(jsonPath("$.readiness.canExecute").value(false));
        verify(writeRepository).insertDraft(eq(new BigDecimal(SessionFixtures.ID)),eq(new BigDecimal(SessionFixtures.RS)),any(),eq("writer-fixture"));
        verify(transactions).commit(any());
    }
    private static final String BODY="""
        {"sessionCode":"fixture-session","versionCode":"fixture-version","expectedRulesetRowVersion":"0",
         "startsAt":null,"endsAt":null,"timezoneRegion":"Asia/Taipei"}
        """;
    private record Csrf(Cookie cookie,String masked) {}
    private Csrf token() throws Exception {
        var response=mvc.perform(get("/api/v2/security/csrf").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Csrf(response.getCookie("HC_V2_CSRF"),json.readTree(response.getContentAsString()).get("token").asText());
    }
    private MockHttpServletRequestBuilder command(String user,String body,Csrf token) {
        return post("/api/v2/sessions").with(httpBasic(user,V2TestIdentity.PASSWORD)).header("Origin","http://127.0.0.1:5173")
                .cookie(token.cookie()).header("X-HC-V2-CSRF",token.masked()).contentType("application/json").content(body);
    }
    @Test void csrfCookieIsHostOnlyAndMaskedTokenIsNotRawCookie() throws Exception {
        var result=mvc.perform(get("/api/v2/security/csrf").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        var cookie=result.getCookie("HC_V2_CSRF");
        assertThat(cookie.getDomain()).isNull();assertThat(cookie.getPath()).isEqualTo("/api/v2");
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Strict");assertThat(cookie.getMaxAge()).isEqualTo(-1);
        assertThat(json.readTree(result.getContentAsString()).get("token").asText()).isNotEqualTo(cookie.getValue());
        verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"no-manage","no-preview","no-read"})
    void everyCommandPermissionIsRequiredDespiteValidOriginAndRealCsrf(String user) throws Exception {
        mvc.perform(command(user,BODY,token())).andExpect(status().isForbidden());
        verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @Test void anonymousOrBadBasicWithValidOtherGuardsIs401() throws Exception {
        var token=token();
        mvc.perform(post("/api/v2/sessions").header("Origin","http://127.0.0.1:5173").cookie(token.cookie())
                .header("X-HC-V2-CSRF",token.masked()).contentType("application/json").content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(command("nonexistent",BODY,token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/security/csrf")).andExpect(status().isUnauthorized());
        verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"null","http://evil.localhost:5173","http://127.0.0.1:9999","http://localhost:5173",
            "http://127.0.0.1:5173/","http://127.0.0.1:5173?q=secret","https://127.0.0.1:5173","http://evil.invalid"})
    void onlyExplicitlyConfiguredOriginCanSubmit(String origin) throws Exception {
        var request=command("writer-fixture",BODY,token()).with(r->{r.removeHeader("Origin");r.addHeader("Origin",origin);return r;});
        mvc.perform(request).andExpect(status().isForbidden());verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @Test void missingOrMultipleOriginsAreRejectedAndForwardedHostCannotReplaceThem() throws Exception {
        var token=token();
        mvc.perform(post("/api/v2/sessions").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD)).cookie(token.cookie())
                .header("X-HC-V2-CSRF",token.masked()).header("X-Forwarded-Host","127.0.0.1:5173")
                .contentType("application/json").content(BODY)).andExpect(status().isForbidden());
        mvc.perform(command("writer-fixture",BODY,token).header("Origin","http://127.0.0.1:5173"))
                .andExpect(status().isForbidden());verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @Test void remoteClientIsRejectedEvenWithEverythingElseValid() throws Exception {
        mvc.perform(command("writer-fixture",BODY,token()).with(r->{r.setRemoteAddr("192.0.2.10");return r;}))
                .andExpect(status().isForbidden());verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @Test void missingMismatchedAndRawCsrfCannotReachService() throws Exception {
        var token=token();
        mvc.perform(post("/api/v2/sessions").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD))
                .header("Origin","http://127.0.0.1:5173").contentType("application/json").content(BODY)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/sessions").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD))
                .header("Origin","http://127.0.0.1:5173").cookie(token.cookie())
                .contentType("application/json").content(BODY)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/sessions").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD))
                .header("Origin","http://127.0.0.1:5173").header("X-HC-V2-CSRF",token.masked())
                .contentType("application/json").content(BODY)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/sessions").with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD))
                .header("Origin","http://127.0.0.1:5173").cookie(token.cookie()).header("X-HC-V2-CSRF",token.cookie().getValue())
                .contentType("application/json").content(BODY)).andExpect(status().isForbidden());
        mvc.perform(command("writer-fixture",BODY,new Csrf(new Cookie("HC_V2_CSRF","different"),token.masked())))
                .andExpect(status().isForbidden());verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"mode","status","activeCalRev","actorRef","sessionId","patientId","unknown"})
    void serverOwnedAndUnknownFieldsCannotBeMassAssigned(String field) throws Exception {
        String body=BODY.strip().replaceFirst("\\}$",",\""+field+"\":\"LIVE\"}");
        mvc.perform(command("writer-fixture",body,token())).andExpect(status().isBadRequest());
        verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @ParameterizedTest @ValueSource(strings={
        "{}","[]","null",
        "{\"sessionCode\":\"one\",\"sessionCode\":\"two\"}",
        "{\"sessionCode\":123}","{\"expectedRulesetRowVersion\":0}",
        "{\"sessionCode\":\" leading\",\"versionCode\":\"fixture-version\",\"timezoneRegion\":\"Asia/Taipei\",\"expectedRulesetRowVersion\":\"0\"}"})
    void invalidJsonTypesMissingFieldsAndDuplicateKeysAre400(String body) throws Exception {
        mvc.perform(command("writer-fixture",body,token())).andExpect(status().isBadRequest());verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @Test void queryArgumentsAreNotAcceptedOnCreate() throws Exception {
        mvc.perform(command("writer-fixture",BODY,token()).param("status","OPEN")).andExpect(status().isBadRequest());
        verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @Test void duplicateCodeReturns409WithoutReadbackOrAutomaticRetry() throws Exception {
        doThrow(new DataIntegrityViolationException("synthetic-secret",new SQLException("unique (HEALTH_CHECK.U_SE_01)","23000",1)))
                .when(writeRepository).insertDraft(any(),any(),any(),any());
        mvc.perform(command("writer-fixture",BODY,token())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_CODE_EXISTS"));
        verify(writeRepository,times(1)).insertDraft(any(),any(),any(),any());verifyNoInteractions(readRepository);
        verify(transactions).rollback(any());verify(transactions,never()).commit(any());
    }
    @Test void sameCodeResubmissionWithSameOrDifferentPayloadNeverCreatesAnotherContainer() throws Exception {
        var token=token();
        mvc.perform(command("writer-fixture",BODY,token)).andExpect(status().isCreated());
        doThrow(new DataIntegrityViolationException("fixture",new SQLException("unique (HEALTH_CHECK.U_SE_01)","23000",1)))
                .when(writeRepository).insertDraft(any(),any(),any(),any());
        mvc.perform(command("writer-fixture",BODY,token)).andExpect(status().isConflict());
        mvc.perform(command("writer-fixture",BODY.replace("\"endsAt\":null","\"endsAt\":\"2026-10-20T10:00:00+08:00\""),token))
                .andExpect(status().isConflict());
        verify(writeRepository,times(3)).insertDraft(any(),any(),argThat(r->r.sessionCode().equals("fixture-session")),eq("writer-fixture"));
        verify(readRepository,times(1)).find(any());verify(transactions,times(1)).commit(any());verify(transactions,times(2)).rollback(any());
    }
    @Test void readbackFailureCannotProduce201AndRollsBackInTheSpringContext() throws Exception {
        when(readRepository.find(any())).thenThrow(new IllegalStateException("synthetic readback failure"));
        mvc.perform(command("writer-fixture",BODY,token())).andExpect(status().isInternalServerError());
        verify(writeRepository).insertDraft(any(),any(),any(),any());verify(transactions).rollback(any());verify(transactions,never()).commit(any());
    }
    @Test void databaseFailureReturnsSanitized500WithRequestId() throws Exception {
        when(writeRepository.lockRuleset(any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic-secret"));
        mvc.perform(command("writer-fixture",BODY,token())).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.requestId").isNotEmpty()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("synthetic-secret"))));
        verify(writeRepository,never()).nextId();verifyNoInteractions(readRepository);
    }
    @ParameterizedTest @ValueSource(strings={"/api/v2/sessions/1/open","/api/v2/visits","/api/v2/executions","/api/v2/tokens","/api/v2/calendars/1/publish","/api/v2/calling"})
    void manageDoesNotAuthorizeOtherOperationalCommands(String path) throws Exception {
        mvc.perform(post(path).with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isForbidden());verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"PUT","PATCH","DELETE","HEAD","OPTIONS"})
    void manageDoesNotAuthorizeOtherMethodsOnSessionRoute(String method) throws Exception {
        mvc.perform(request(org.springframework.http.HttpMethod.valueOf(method),"/api/v2/sessions")
                .with(httpBasic("writer-fixture",V2TestIdentity.PASSWORD))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(status().isForbidden());verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
    @Test void basicAndRolesWithoutApprovedHttpContextCannotInvokeCommandPolicyDirectly() {
        try {
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("writer-fixture","",
                    AuthorityUtils.createAuthorityList("ROLE_V2_READ","ROLE_V2_PREVIEW","ROLE_V2_SESSION_MANAGE")));
            assertThatThrownBy(()->policy.requireCreateActor()).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(403));
            assertThatThrownBy(()->service.create(new com.healthcheckassistant.v2.session.dto.CreateDraftSessionRequest(
                    "fixture-session","fixture-version",null,null,"Asia/Taipei","0")))
                    .isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(403));
        } finally {SecurityContextHolder.clearContext();}
        verifyNoInteractions(writeRepository,readRepository,jdbc);
    }
}
