package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.jdbc.core.*;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.security.Principal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static com.healthcheckassistant.v2.visit.VisitReadFixtures.*;

@SpringBootTest(properties="spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=V2TestEnvironmentInitializer.class)
class VisitReadApiTest {
    static final String VISITS="/api/v2/sessions/"+SID+"/visits", TASKS="/api/v2/visits/"+VID+"/tasks";
    @Autowired MockMvc mvc;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean VisitScopeResolver resolver;
    @MockitoBean com.healthcheckassistant.v2.session.SessionWriteRepository writer;
    Map<String,Object> values;
    @BeforeEach void fixture() throws Exception {
        values=values(false,false);
        when(resolver.resolve(any(Principal.class))).thenAnswer(c->Optional.of(scope(((Principal)c.getArgument(0)).getName())));
        var rs=resultSet(values);
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(c->{
            RowMapper<?> mapper=c.getArgument(1);return List.of(mapper.mapRow(rs,0));
        });
    }
    private org.springframework.test.web.servlet.request.RequestPostProcessor preview() {
        return user("patient-reader").roles("V2_READ","V2_VISIT_READ","V2_PREVIEW");
    }
    private org.springframework.test.web.servlet.request.RequestPostProcessor reader() {
        return user("patient-reader").roles("V2_READ","V2_VISIT_READ");
    }
    private void task(boolean empty) { values.clear(); values.putAll(values(true,empty)); }
    @AfterEach void noWrites() {
        verifyNoInteractions(writer);
        assertThat(mockingDetails(jdbc).getInvocations()).allSatisfy(i->assertThat(i.getMethod().getName()).isEqualTo("query"));
    }
    @Test void draftVisitsUseTrustedPatientScopeAndPreserveStringIdsAndNulls() throws Exception {
        mvc.perform(get(VISITS).with(preview())).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.sessionId").value(SID)).andExpect(jsonPath("$.rulesetId").value(RS))
            .andExpect(jsonPath("$.versionCode").value("fixture-rules")).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(20))
            .andExpect(jsonPath("$.items[0].visitId").value(VID)).andExpect(jsonPath("$.items[0].patientId").value(PATIENT))
            .andExpect(jsonPath("$.items[0].occurrenceNo").value("9999999999"))
            .andExpect(jsonPath("$.items[0].rowVersion").value("9999999999999999998"))
            .andExpect(jsonPath("$.items[0].checkedInAt").isEmpty()).andExpect(jsonPath("$.items[0].arrivalSeq").isEmpty())
            .andExpect(jsonPath("$.items[0].patientName").doesNotExist());
        verify(jdbc,times(1)).query(anyString(),any(RowMapper.class),any(Object[].class));
    }
    @Test void tasksAreScopedToParentAndConvertYToBooleanWithoutInventingTimes() throws Exception {
        task(false);
        mvc.perform(get(TASKS).with(preview())).andExpect(status().isOk()).andExpect(jsonPath("$.visitId").value(VID))
            .andExpect(jsonPath("$.sessionId").value(SID)).andExpect(jsonPath("$.items[0].taskId").value(TID))
            .andExpect(jsonPath("$.items[0].required").value(true)).andExpect(jsonPath("$.items[0].variantCode").value("UNKNOWN"))
            .andExpect(jsonPath("$.items[0].completedAt").isEmpty()).andExpect(jsonPath("$.items[0].earliestStartAt").isEmpty())
            .andExpect(jsonPath("$.items[0].startedAt").doesNotExist());
    }
    @ParameterizedTest @ValueSource(strings={"visits","tasks"})
    void existingAuthorizedParentWithoutChildrenIs200(String kind) throws Exception {
        values.clear();values.putAll(values(kind.equals("tasks"),true));
        mvc.perform(get(kind.equals("tasks")?TASKS:VISITS).with(preview()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.total").value(0));
    }
    @Test void outOfRangePagePreservesScopedTotal() throws Exception {
        values.clear();values.putAll(values(false,true)); values.put("TOTAL_COUNT",new java.math.BigDecimal(7));
        mvc.perform(get(VISITS).param("page","5").param("size","2").with(preview()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.total").value(7))
            .andExpect(jsonPath("$.page").value(5)).andExpect(jsonPath("$.size").value(2));
    }
    @ParameterizedTest @ValueSource(strings={"visits","tasks"})
    void draftRequiresPreview(String kind) throws Exception {
        if(kind.equals("tasks"))task(true);
        mvc.perform(get(kind.equals("tasks")?TASKS:VISITS).with(reader()))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
    @Test void approvedOpenSessionWorksWithoutPreviewButDoesNotGrantScope() throws Exception {
        values.put("P_RULESET_STATUS","APPROVED");values.put("P_STATUS","OPEN");
        mvc.perform(get(VISITS).with(reader())).andExpect(status().isOk());
        when(resolver.resolve(any())).thenReturn(Optional.empty());
        mvc.perform(get(VISITS).with(reader())).andExpect(status().isForbidden());
    }
    @Test void wrongSessionDeniedBeforeSqlAndClientScopeHeadersCannotWidenGrants() throws Exception {
        mvc.perform(get("/api/v2/sessions/3/visits").header("X-Session-Id","3").header("X-Patient-Id",PATIENT).with(preview()))
            .andExpect(status().isForbidden()).andExpect(content().string(not(containsString(PATIENT))));
        verifyNoInteractions(jdbc);
    }
    @Test void resolverMustBindScopeToCurrentPrincipal() throws Exception {
        when(resolver.resolve(any())).thenReturn(Optional.of(scope("different-subject")));
        mvc.perform(get(VISITS).with(preview())).andExpect(status().isForbidden());
        verifyNoInteractions(jdbc);
    }
    @Test void missingReadOrVisitRoleDeniedBeforeResolverAndSql() throws Exception {
        mvc.perform(get(VISITS).with(user("no-read").roles("V2_VISIT_READ","V2_PREVIEW"))).andExpect(status().isForbidden());
        mvc.perform(get(VISITS).with(user("no-visit").roles("V2_READ","V2_PREVIEW"))).andExpect(status().isForbidden());
        verifyNoInteractions(jdbc,resolver);
    }
    @Test void hiddenOrAbsentVisitIs404WithNoPatientLeak() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenReturn(List.of());
        mvc.perform(get(TASKS).with(preview())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"))
            .andExpect(content().string(not(containsString(PATIENT))));
    }
    @Test void absentSessionIs404EvenForAuthorizedScope() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenReturn(List.of());
        mvc.perform(get(VISITS).with(preview())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
    }
    @Test void crossPatientAndCrossSessionParentCannotEscapeEvenIfQueryAdapterReturnsIt() throws Exception {
        task(false); values.put("P_PATIENT_ID","SYNTHETIC-B");
        mvc.perform(get(TASKS).with(preview())).andExpect(status().isNotFound()).andExpect(content().string(not(containsString("SYNTHETIC-B"))));
        values.put("P_PATIENT_ID",PATIENT); values.put("P_SESSION_ID",new java.math.BigDecimal(2));
        mvc.perform(get(TASKS).with(preview())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"));
    }
    @Test void incorrectReturnedChildScopeFailsClosedRatherThanReturningOtherPatient() throws Exception {
        values.put("PATIENT_ID","SYNTHETIC-B");
        mvc.perform(get(VISITS).with(preview())).andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR")).andExpect(content().string(not(containsString("SYNTHETIC-B"))));
    }
    @Test void archivedVisitStillRequiresPreviewInsideAnOtherwisePublicSession() throws Exception {
        task(true);values.put("P_RULESET_STATUS","APPROVED");values.put("P_STATUS","OPEN");
        values.put("P_FLOW_MODE","ARCHIVE");values.put("P_VISIT_STATUS","ARCHIVED");
        mvc.perform(get(TASKS).with(reader())).andExpect(status().isForbidden());
        mvc.perform(get(TASKS).with(preview())).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }
    @Test void incorrectTaskRulesetOrVisitCannotLeak() throws Exception {
        task(false);values.put("RULESET_ID",java.math.BigDecimal.ONE);
        mvc.perform(get(TASKS).with(preview())).andExpect(status().isInternalServerError());
        values.put("RULESET_ID",new java.math.BigDecimal(RS));values.put("VISIT_ID",java.math.BigDecimal.ONE);
        mvc.perform(get(TASKS).with(preview())).andExpect(status().isInternalServerError());
    }
    @ParameterizedTest @ValueSource(strings={"0","01","-1","10000000000000000000"})
    void invalidIdsAre400BeforeSql(String id) throws Exception {
        for(String path:List.of("/api/v2/sessions/"+id+"/visits","/api/v2/visits/"+id+"/tasks"))
            mvc.perform(get(path).with(preview())).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"page=-1","size=0","size=101","page=2147483648","size=","page=01","page=0&page=1","patientId=SYNTHETIC-B"})
    void invalidOrUnknownQueriesAre400BeforeSql(String query) throws Exception {
        mvc.perform(get(VISITS+"?"+query).with(preview())).andExpect(status().isBadRequest());
        mvc.perform(get(TASKS+"?"+query).with(preview())).andExpect(status().isBadRequest());
        verifyNoInteractions(jdbc);
    }
    @Test void sqlFailureIsSanitizedAndWritesRemainDisabled() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenThrow(new DataAccessResourceFailureException("private-patient-fixture"));
        mvc.perform(get(VISITS).with(preview())).andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.requestId").isNotEmpty()).andExpect(content().string(not(containsString("private-patient-fixture"))));
        clearInvocations(jdbc);
        mvc.perform(post(VISITS).with(preview()).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(head(TASKS).with(preview())).andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/security/csrf")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        verifyNoInteractions(jdbc);
    }
}
