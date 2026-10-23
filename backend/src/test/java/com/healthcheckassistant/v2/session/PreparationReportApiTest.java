package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import com.healthcheckassistant.v2.security.V2TestIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=V2TestEnvironmentInitializer.class)
class PreparationReportApiTest {
    static final String PATH="/api/v2/sessions/"+SessionFixtures.ID+"/preparation-report";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired InMemoryUserDetailsManager users;
    @Autowired PasswordEncoder encoder;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean SessionWriteRepository writer;
    @MockitoBean Clock clock;
    Map<String,Object> values;
    @BeforeEach void fixture() throws Exception {
        when(clock.instant()).thenReturn(Instant.parse("2026-10-23T00:00:00Z"));
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Taipei"));
        values=new HashMap<>();
        values.put("SESSION_ID",new BigDecimal(SessionFixtures.ID));
        values.put("RULESET_ID",new BigDecimal(SessionFixtures.RS));
        values.put("ROW_VERSION",new BigDecimal("9999999999999999996"));
        values.put("STATE_REV",new BigDecimal("9999999999999999997"));
        values.put("RULESET_ROW_VERSION",new BigDecimal("9007199254740993"));
        values.put("SESSION_CODE","SYNTHETIC-F1");
        values.put("VERSION_CODE","fixture-rules");
        values.put("SESSION_MODE","LIVE"); values.put("SESSION_STATUS","DRAFT"); values.put("RULESET_STATUS","DRAFT");
        values.put("TIMEZONE_REGION","Asia/Taipei"); values.put("DEFAULT_START_LOCAL","08:00");
        values.put("RULESET_SOURCE_REF","synthetic:rules-v1");
        values.put("CAPACITY_WINDOW_COUNT",BigDecimal.ZERO);
        values.put("OFFERING_COUNT",BigDecimal.valueOf(43));
        values.put("INCOMPLETE_OFFERING_COUNT",BigDecimal.valueOf(43));
        ResultSet rs=mock(ResultSet.class);
        when(rs.getBigDecimal(anyString())).thenAnswer(c->values.get(c.getArgument(0)));
        when(rs.getString(anyString())).thenAnswer(c->values.get(c.getArgument(0)));
        when(rs.getObject(anyString(),eq(OffsetDateTime.class))).thenAnswer(c->values.get(c.getArgument(0)));
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(c->{
            RowMapper<?> mapper=c.getArgument(1); return List.of(mapper.mapRow(rs,0));
        });
        for(String role:List.of("V2_READ","V2_PREVIEW")) {
            String name="f1-"+role;
            if(!users.userExists(name)) users.createUser(User.withUsername(name).password(encoder.encode(V2TestIdentity.PASSWORD)).roles(role).build());
        }
    }
    @Test void draftReportUsesOneSelectAndCannotAuthorizeOperations() throws Exception {
        var result=mvc.perform(get(PATH).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.sessionId").value(SessionFixtures.ID))
            .andExpect(jsonPath("$.versionCode").value("fixture-rules"))
            .andExpect(jsonPath("$.rulesetRowVersion").value("9007199254740993"))
            .andExpect(jsonPath("$.sessionRowVersion").value("9999999999999999996"))
            .andExpect(jsonPath("$.stateRev").value("9999999999999999997"))
            .andExpect(jsonPath("$.activeCalRev").isEmpty())
            .andExpect(jsonPath("$.assessmentStatus").value("PARTIALLY_EVALUATED"))
            .andExpect(jsonPath("$.evaluatedAt").value("2026-10-23T08:00:00+08:00"))
            .andExpect(jsonPath("$.readiness.canSaveDraft").value(false))
            .andExpect(jsonPath("$.readiness.canRegisterVisit").value(false))
            .andExpect(jsonPath("$.readiness.canOpen").value(false))
            .andExpect(jsonPath("$.readiness.canExecute").value(false))
            .andExpect(jsonPath("$.readiness.schedulingReady").value(false))
            .andExpect(jsonPath("$.checks[?(@.code == 'RULESET_NOT_APPROVED')].status",everyItem(is("BLOCKED"))))
            .andExpect(jsonPath("$.checks[?(@.code == 'SOLVER_NOT_IMPLEMENTED')].status",contains("NOT_EVALUATED")))
            .andExpect(jsonPath("$.checks[?(@.code == 'TRAVEL_NOT_EVALUATED')].status",contains("NOT_EVALUATED")))
            .andReturn();
        var body=json.readTree(result.getResponse().getContentAsString());
        String snapshot=System.getProperty("preparation.snapshot");
        if(snapshot!=null) java.nio.file.Files.writeString(java.nio.file.Path.of(snapshot),
                json.writerWithDefaultPrettyPrinter().writeValueAsString(body),java.nio.charset.StandardCharsets.UTF_8);
        assertThat(body.get("checks").size()).isGreaterThan(10);
        for(var check:body.get("checks")) {
            for(String field:List.of("code","feature","field","status","reasonCode","sourceRef")) assertThat(check.has(field)).isTrue();
            assertThat(check.get("status").asText()).isIn("PASS","BLOCKED","UNKNOWN","NOT_EVALUATED");
        }
        verify(jdbc,times(1)).query(argThat(sql->sql.contains("r.ROW_VERSION AS RULESET_ROW_VERSION")
                && sql.contains("r.SOURCE_REF AS RULESET_SOURCE_REF")
                && sql.contains("WHERE s.SESSION_ID = ?")
                && !sql.toUpperCase(Locale.ROOT).matches("(?s).*\\b(INSERT|UPDATE|DELETE|MERGE|NEXTVAL)\\b.*")),
                any(RowMapper.class),eq(new BigDecimal(SessionFixtures.ID)));
        assertThat(mockingDetails(jdbc).getInvocations()).allSatisfy(i->assertThat(i.getMethod().getName()).isEqualTo("query"));
        verifyNoInteractions(writer);
    }
    @Test void nestedReadinessIsExactlyTheExistingReadinessResponse() throws Exception {
        var report=mvc.perform(get(PATH).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD))).andExpect(status().isOk()).andReturn();
        var existing=mvc.perform(get("/api/v2/sessions/"+SessionFixtures.ID+"/readiness")
                .with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD))).andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(report.getResponse().getContentAsString()).get("readiness"))
                .isEqualTo(json.readTree(existing.getResponse().getContentAsString()));
    }
    @Test void missingMetadataRemainsNullAndUnknownNeverFabricated() throws Exception {
        values.remove("RULESET_ROW_VERSION"); values.remove("RULESET_SOURCE_REF");
        mvc.perform(get(PATH).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.rulesetRowVersion").isEmpty())
            .andExpect(jsonPath("$.checks[?(@.code == 'RULESET_SOURCE')].status",contains("UNKNOWN")))
            .andExpect(jsonPath("$.checks[?(@.code == 'RULESET_SOURCE')].sourceRef",contains(nullValue())))
            .andExpect(jsonPath("$.checks[?(@.code == 'RULESET_REVISION')].status",contains("UNKNOWN")))
            .andExpect(jsonPath("$.checks[?(@.code == 'SESSION_DATE_MISSING')].status",contains("BLOCKED")))
            .andExpect(jsonPath("$.checks[?(@.code == 'TOKEN_POLICY_UNAPPROVED')].status",contains("BLOCKED")));
    }
    @Test void recordedValuesPassOnlyTheirNamedChecksAndNeverFullOperationalGuards() throws Exception {
        values.put("STARTS_AT",OffsetDateTime.parse("2026-10-23T08:00:00+08:00"));
        values.put("ENDS_AT",OffsetDateTime.parse("2026-10-23T12:00:00+08:00"));
        values.put("RULESET_STATUS","APPROVED"); values.put("SESSION_STATUS","OPEN");
        values.put("ACTIVE_CAL_REV",BigDecimal.ONE); values.put("CALENDAR_STATUS","PUBLISHED");
        values.put("CAL_PUBLISHED_AT",OffsetDateTime.parse("2026-10-22T08:00:00+08:00"));
        values.put("CAPACITY_WINDOW_COUNT",BigDecimal.TEN); values.put("INCOMPLETE_OFFERING_COUNT",BigDecimal.ZERO);
        mvc.perform(get(PATH).with(httpBasic("f1-V2_READ",V2TestIdentity.PASSWORD)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.checks[?(@.code == 'SESSION_START_RECORDED')].status",contains("PASS")))
            .andExpect(jsonPath("$.checks[?(@.code == 'RULESET_APPROVAL_RECORDED')].status",contains("PASS")))
            .andExpect(jsonPath("$.checks[?(@.code == 'CAPACITY_NOT_FULLY_EVALUATED')].status",contains("NOT_EVALUATED")))
            .andExpect(jsonPath("$.checks[?(@.code == 'RULESET_GUARDS_NOT_EVALUATED')].status",contains("NOT_EVALUATED")))
            .andExpect(jsonPath("$.readiness.canOpen").value(false))
            .andExpect(jsonPath("$.readiness.canRegisterVisit").value(false))
            .andExpect(jsonPath("$.readiness.canExecute").value(false))
            .andExpect(jsonPath("$.readiness.schedulingReady").value(false));
    }
    @Test void anonymousIs401WithoutDatabaseAccess() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        verifyNoInteractions(jdbc,writer);
    }
    @Test void missingReadAndMissingPreviewAre403() throws Exception {
        mvc.perform(get(PATH).with(httpBasic("f1-V2_PREVIEW",V2TestIdentity.PASSWORD)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(jdbc,writer);
        mvc.perform(get(PATH).with(httpBasic("f1-V2_READ",V2TestIdentity.PASSWORD)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(writer);
    }
    @Test void missingSessionIs404() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenReturn(List.of());
        mvc.perform(get(PATH).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        verifyNoInteractions(writer);
    }
    @ParameterizedTest @ValueSource(strings={"0","01","-1","10000000000000000000"})
    void invalidIdsAre400BeforeQuery(String id) throws Exception {
        mvc.perform(get("/api/v2/sessions/"+id+"/preparation-report").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(jdbc,writer);
    }
    @Test void unknownQueryIsRejectedBeforeQuery() throws Exception {
        mvc.perform(get(PATH).param("approve","true").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(jdbc,writer);
    }
    @Test void databaseFailureIsSanitized() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class)))
            .thenThrow(new DataAccessResourceFailureException("private-fixture-failure"));
        mvc.perform(get(PATH).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)))
            .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.requestId").isNotEmpty())
            .andExpect(content().string(not(containsString("private-fixture-failure"))));
        verifyNoInteractions(writer);
    }
    @Test void reportDoesNotEnableWriteOrAcceptHeadOrPost() throws Exception {
        mvc.perform(head(PATH).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD))).andExpect(status().isForbidden());
        mvc.perform(post(PATH).with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/v2/sessions").with(httpBasic(V2TestIdentity.USERNAME,V2TestIdentity.PASSWORD)).with(csrf()))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        verifyNoInteractions(jdbc,writer);
    }
}
