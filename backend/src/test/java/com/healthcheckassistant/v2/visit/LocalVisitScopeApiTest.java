package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.security.V2TestIdentity;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.context.*;
import org.springframework.core.env.*;
import org.springframework.jdbc.core.*;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.file.*;
import java.util.*;
import static com.healthcheckassistant.v2.visit.VisitReadFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=LocalVisitScopeApiTest.LocalEnvironment.class)
class LocalVisitScopeApiTest {
    static final String SUBJECT="synthetic-reader";
    static final String VISITS="/api/v2/sessions/"+SID+"/visits", TASKS="/api/v2/visits/"+VID+"/tasks";
    static final Path FILE;
    static { try { FILE=Files.createTempDirectory("hc-f3-synthetic-").resolve("grants.json"); }
        catch(Exception e) { throw new ExceptionInInitializerError(e); } }
    public static class LocalEnvironment implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        public void initialize(ConfigurableApplicationContext c) {
            c.getEnvironment().getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,Map.of(
                    "V2_TEST_AUTH_ENABLED","true","V2_TEST_USERNAME",SUBJECT,"V2_TEST_PASSWORD",V2TestIdentity.PASSWORD,
                    "V2_TEST_PERMISSIONS","V2_READ,V2_VISIT_READ,V2_PREVIEW",
                    "V2_LOCAL_VISIT_SCOPE_ENABLED","true","V2_LOCAL_VISIT_SCOPE_FILE",FILE.toString(),
                    "V2_DRAFT_SESSION_WRITE_ENABLED","false")));
        }
    }
    @Autowired MockMvc mvc;
    @Autowired InMemoryUserDetailsManager users;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean com.healthcheckassistant.v2.session.SessionWriteRepository writer;
    Map<String,Object> row;
    static void grants(String pairs) throws Exception {
        Files.writeString(FILE,"{\"schemaVersion\":1,\"subject\":\""+SUBJECT+"\",\"expiresAt\":\"2099-01-01T00:00:00Z\",\"grants\":["+pairs+"]}");
    }
    static String pair(String session,String patient) {
        return "{\"sessionId\":\""+session+"\",\"patientId\":\""+patient+"\"}";
    }
    @BeforeEach void setup() throws Exception {
        grants(pair(SID,PATIENT)+","+pair("2","SYNTHETIC-B"));
        var current=users.loadUserByUsername(SUBJECT);
        users.updateUser(User.withUserDetails(current).roles("V2_READ","V2_VISIT_READ","V2_PREVIEW").disabled(false).build());
        row=values(false,false);
        var rs=resultSet(row);
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(c->{
            RowMapper<?> mapper=c.getArgument(1);return List.of(mapper.mapRow(rs,0));
        });
    }
    @AfterEach void selectOnly() {
        verifyNoInteractions(writer);
        assertThat(mockingDetails(jdbc).getInvocations()).allSatisfy(i->assertThat(i.getMethod().getName()).isEqualTo("query"));
    }
    @AfterAll static void cleanup() throws Exception { Files.deleteIfExists(FILE);Files.deleteIfExists(FILE.getParent()); }
    @Test void realBasicIdentityGetsOnlyItsExplicitSyntheticPairs() throws Exception {
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.items[0].patientId").value(PATIENT));
        verify(jdbc).query(anyString(),any(RowMapper.class),eq(new java.math.BigDecimal(SID)),eq(PATIENT),eq(0L),eq(20));
    }
    @ParameterizedTest @ValueSource(strings={"visits","tasks"})
    void authorizedEmptyCollectionPreservesContract(String kind) throws Exception {
        row.clear(); row.putAll(values(kind.equals("tasks"),true));
        mvc.perform(get(kind.equals("tasks")?TASKS:VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0))
            .andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.sessionId").value(SID));
    }
    @Test void authorizedTaskReturnsRealMapperResult() throws Exception {
        row.clear();row.putAll(values(true,false));
        mvc.perform(get(TASKS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.visitId").value(VID))
            .andExpect(jsonPath("$.items[0].required").value(true));
    }
    @Test void deletingGrantFileRevokesNextRequestWithoutRestartOrCachedFallback() throws Exception {
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD))).andExpect(status().isOk());
        clearInvocations(jdbc); Files.delete(FILE);
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(jdbc);
    }
    @ParameterizedTest @ValueSource(strings={"visits","tasks"})
    void grantRevokedDuringSelectMustNotReturnOldSnapshot(String kind) throws Exception {
        if(kind.equals("tasks")) { row.clear();row.putAll(values(true,false)); }
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(c->{
            Files.delete(FILE); RowMapper<?> mapper=c.getArgument(1);return List.of(mapper.mapRow(resultSet(row),0));
        });
        mvc.perform(get(kind.equals("tasks")?TASKS:VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.items").doesNotExist());
    }
    @Test void narrowingGrantDuringSelectAlsoRejectsOldSnapshot() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(c->{
            grants(pair("2","SYNTHETIC-B"));RowMapper<?> mapper=c.getArgument(1);
            return List.of(mapper.mapRow(resultSet(row),0));
        });
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.items").doesNotExist());
    }
    @Test void roleRevokedDuringSelectCannotReleasePatientData() throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(c->{
            users.updateUser(User.withUserDetails(users.loadUserByUsername(SUBJECT)).roles("V2_READ").build());
            RowMapper<?> mapper=c.getArgument(1);return List.of(mapper.mapRow(resultSet(row),0));
        });
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.items").doesNotExist());
    }
    @Test void removingRoleRejectsNextBasicRequest() throws Exception {
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD))).andExpect(status().isOk());
        clearInvocations(jdbc);
        users.updateUser(User.withUserDetails(users.loadUserByUsername(SUBJECT)).roles("V2_READ","V2_PREVIEW").build());
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD))).andExpect(status().isForbidden());
        verifyNoInteractions(jdbc);
    }
    @Test void draftStillRequiresPreview() throws Exception {
        users.updateUser(User.withUserDetails(users.loadUserByUsername(SUBJECT)).roles("V2_READ","V2_VISIT_READ").build());
        mvc.perform(get(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD))).andExpect(status().isForbidden());
    }
    @Test void noSessionGrantAndClientScopeHeadersCannotAuthorize() throws Exception {
        grants(pair("2","SYNTHETIC-B"));
        mvc.perform(get(VISITS).header("X-Patient-Id",PATIENT).header("X-Session-Id",SID)
            .with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD))).andExpect(status().isForbidden());
        verifyNoInteractions(jdbc);
    }
    @Test void crossPatientCannotEscapeParentScopeEvenWithUnexpectedJdbcRow() throws Exception {
        row.clear();row.putAll(values(true,false));row.put("P_PATIENT_ID","SYNTHETIC-B");
        mvc.perform(get(TASKS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("VISIT_NOT_FOUND"))
            .andExpect(jsonPath("$.items").doesNotExist());
    }
    @Test void crossSessionPatientPairCannotBeRecombined() throws Exception {
        row.clear();row.putAll(values(true,false));row.put("P_SESSION_ID",new java.math.BigDecimal("2"));
        mvc.perform(get(TASKS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.items").doesNotExist());
    }
    @ParameterizedTest @ValueSource(strings={"visits","tasks"})
    void nonexistentParentIs404(String kind) throws Exception {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenReturn(List.of());
        mvc.perform(get(kind.equals("tasks")?TASKS:VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isNotFound());
    }
    @Test void anonymousAndOtherAuthenticatedIdentityCannotUseGrantFile() throws Exception {
        mvc.perform(get(VISITS)).andExpect(status().isUnauthorized());
        mvc.perform(get(VISITS).with(user("unbound").roles("V2_READ","V2_VISIT_READ","V2_PREVIEW")))
            .andExpect(status().isForbidden());
        verifyNoInteractions(jdbc);
    }
    @Test void scopeDoesNotEnableWritesAndDoesNotAcceptPatientQuery() throws Exception {
        mvc.perform(get(VISITS).param("patientId",PATIENT).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/security/csrf").with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("FEATURE_DISABLED"));
        mvc.perform(post(VISITS).with(httpBasic(SUBJECT,V2TestIdentity.PASSWORD)).with(csrf()))
            .andExpect(status().isForbidden());
        verifyNoInteractions(jdbc);
    }
}
