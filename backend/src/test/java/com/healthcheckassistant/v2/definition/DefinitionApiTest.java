package com.healthcheckassistant.v2.definition;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.userdetails.User;
import com.healthcheckassistant.v2.security.V2TestIdentity;
import com.healthcheckassistant.v2.security.V2TestEnvironmentInitializer;
import org.springframework.test.context.ContextConfiguration;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.dao.DataAccessResourceFailureException;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;

// No DataSource exists in this context: even an accidental unmocked path cannot reach Oracle.
@SpringBootTest(properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers=V2TestEnvironmentInitializer.class)
class DefinitionApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean JdbcTemplate jdbc;
    @Autowired InMemoryUserDetailsManager users;
    @Autowired PasswordEncoder encoder;
    @DynamicPropertySource static void localIdentity(DynamicPropertyRegistry registry) { V2TestIdentity.register(registry); }

    static RequestPostProcessor reader(boolean preview) {
        return httpBasic(preview ? V2TestIdentity.USERNAME : "reader-fixture",V2TestIdentity.PASSWORD);
    }
    @BeforeEach void fixture() throws Exception {
        TeacherFixture.install(jdbc);
        if (!users.userExists("reader-fixture")) users.createUser(User.withUsername("reader-fixture")
                .password(encoder.encode(V2TestIdentity.PASSWORD)).roles("V2_READ").build());
        if (!users.userExists("preview-only-fixture")) users.createUser(User.withUsername("preview-only-fixture")
                .password(encoder.encode(V2TestIdentity.PASSWORD)).roles("V2_PREVIEW").build());
    }

    @Test void anonymousRequestIs401BeforeAnyDatabaseAccess() throws Exception {
        mvc.perform(get("/api/v2/rulesets")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.requestId").isString());
        verifyNoInteractions(jdbc);
    }

    @Test void forgedIdentityHeadersDoNotGrantAccess() throws Exception {
        mvc.perform(get("/api/v2/rulesets").header("X-User", "admin").header("X-Roles", "V2_PREVIEW"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(jdbc);
    }

    @Test void principalWithoutReadRoleIsForbidden() throws Exception {
        mvc.perform(get("/api/v2/rulesets").with(httpBasic("preview-only-fixture",V2TestIdentity.PASSWORD)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(jdbc);
    }

    @Test void approvedDefaultNeverFallsBackToDraft() throws Exception {
        mvc.perform(get("/api/v2/rulesets").with(reader(false)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items", hasSize(0))).andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test void draftListRequiresExplicitPreviewRole() throws Exception {
        mvc.perform(get("/api/v2/rulesets").param("status", "DRAFT").with(reader(false)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/rulesets").param("status", "DRAFT").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.items[0].rulesetId").value(TeacherFixture.RID))
                .andExpect(jsonPath("$.items[0].previewOnly").value(true));
    }

    @Test void draftDetailIsExplicitlyUnusableAndPreservesUnknowns() throws Exception {
        mvc.perform(get("/api/v2/rulesets/" + TeacherFixture.VERSION).with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.rulesetId").value(TeacherFixture.RID))
                .andExpect(jsonPath("$.defaultStartLocal").value("08:00"))
                .andExpect(jsonPath("$.approvedAt").value(nullValue()))
                .andExpect(jsonPath("$.tokenTtlSec").value(nullValue()))
                .andExpect(jsonPath("$.arrivalOrderPenalty").value(nullValue()))
                .andExpect(jsonPath("$.rowVersion").value("0"))
                .andExpect(jsonPath("$.previewOnly").value(true))
                .andExpect(jsonPath("$.operationallyUsable").value(false))
                .andExpect(jsonPath("$.schedulingReady").value(false));
    }

    @ParameterizedTest @CsvSource({"exam-definitions,28", "checkpoints,43", "locations,5", "offerings,43", "exam-rules,28", "travel-times,4"})
    void frozenTeacherCountsAndDraftContext(String resource, int count) throws Exception {
        mvc.perform(get("/api/v2/rulesets/" + TeacherFixture.VERSION + "/" + resource).with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(count))
                .andExpect(jsonPath("$.items", hasSize(count)))
                .andExpect(jsonPath("$.versionCode").value(TeacherFixture.VERSION))
                .andExpect(jsonPath("$.rulesetStatus").value("DRAFT"))
                .andExpect(jsonPath("$.previewOnly").value(true));
    }

    @Test void sourceSemanticsPetMriAndTravelHintsArePreserved() throws Exception {
        var prefix = "/api/v2/rulesets/" + TeacherFixture.VERSION;
        mvc.perform(get(prefix + "/checkpoints").param("locationKnown", "false").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].checkpointCode").value("801"))
                .andExpect(jsonPath("$.items[0].location").value(nullValue()));
        mvc.perform(get(prefix + "/exam-rules").param("strength", "HARD").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2));
        mvc.perform(get(prefix + "/exam-rules").param("strength", "SOFT").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(26))
                .andExpect(jsonPath("$.items[?(@.ruleCode == 'FASTING_PRIORITY_MRI')].appliesVariant", contains("ABDOMEN")));
        mvc.perform(get(prefix + "/travel-times").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[*].recordKind", everyItem(is("HINT"))))
                .andExpect(jsonPath("$.items[*].minSec", everyItem(is(300))));
        mvc.perform(get(prefix + "/travel-times").param("recordKind", "EDGE").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(0)));
    }

    @ParameterizedTest @ValueSource(strings={"", "/exam-definitions", "/locations", "/checkpoints", "/offerings", "/exam-rules", "/travel-times"})
    void missingParentIsConsistent404(String suffix) throws Exception {
        mvc.perform(get("/api/v2/rulesets/ABSENT" + suffix).with(reader(true)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RULESET_NOT_FOUND"))
                .andExpect(jsonPath("$.details", hasSize(0)));
    }

    @ParameterizedTest @ValueSource(strings={"?status=PUBLISHED", "?status=", "?unknown=x", "?status=DRAFT&status=APPROVED"})
    void invalidListInputsAre400(String query) throws Exception {
        mvc.perform(get("/api/v2/rulesets" + query).with(reader(true)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @ParameterizedTest @ValueSource(strings={"exam-definitions?kind=BOGUS", "exam-definitions?flowRole=BOGUS", "checkpoints?locationKnown=yes", "checkpoints?locationKnown=false&locationCode=HC_10F", "offerings?examCode=", "exam-rules?strength=hard", "exam-rules?ruleType=BOGUS", "travel-times?recordKind=BOGUS"})
    void invalidChildInputsAre400(String resource) throws Exception {
        mvc.perform(get("/api/v2/rulesets/" + TeacherFixture.VERSION + "/" + resource).with(reader(true)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("請求參數不正確"));
    }

    @Test void directDraftResourceCannotBypassPreviewPermission() throws Exception {
        mvc.perform(get("/api/v2/rulesets/" + TeacherFixture.VERSION + "/offerings").with(reader(false)))
                .andExpect(status().isForbidden());
    }

    @Test void successfulFiltersSelectRequestedServiceLocationOfferingAndRule() throws Exception {
        var prefix = "/api/v2/rulesets/" + TeacherFixture.VERSION;
        mvc.perform(get(prefix + "/exam-definitions").param("kind","SERVICE").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3));
        mvc.perform(get(prefix + "/checkpoints").param("locationCode","HC_10F").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(33));
        mvc.perform(get(prefix + "/offerings").param("examCode","MRI").param("checkpointCode","501").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get(prefix + "/exam-rules").param("examCode","MRI").with(reader(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].appliesVariant").value("ABDOMEN"));
    }

    @Test void sqlFailureIsSanitizedAndV1StillUsesItsExistingContract() throws Exception {
        reset(jdbc);
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class)))
                .thenThrow(new DataAccessResourceFailureException("jdbc:oracle password secret SQL"));
        mvc.perform(get("/api/v2/rulesets").with(reader(true)))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("password"))));
        mvc.perform(get("/api/patients/P001/exams"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("{\"message\":\"服務暫時無法使用\"}", true));
    }
}
