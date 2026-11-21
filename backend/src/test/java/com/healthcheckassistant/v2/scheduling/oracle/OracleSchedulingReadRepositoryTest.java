package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OracleSchedulingReadRepositoryTest {
    private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
    private final OracleSchedulingReadRepository.Version version =
            new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "13", "3");

    @Test void deniesMissingIdentityBeforeAnySql() {
        assertEquals("ACCESS_DENIED", repository(false).read("101", version).status());
        verifyNoInteractions(jdbc);
    }

    @Test void rejectsMalformedSessionBeforeAnySql() {
        assertEquals("INPUT_INVALID", repository(true).read("101 OR 1=1", version).status());
        verifyNoInteractions(jdbc);
    }

    @Test void returnsScopedRowsWithoutPublishAuthority() {
        stub("HC_SESSION s", List.of(header("101", "APPROVED")));
        stub("HC_VISIT v", List.of(Map.of("VISIT_ID", new BigDecimal("42"), "SESSION_ID", new BigDecimal("101"),
                "RULESET_ID", new BigDecimal("5"), "PATIENT_ID", "INTERNAL")));
        var result = repository(true).read("101", version);
        assertEquals("DATA_INCOMPLETE", result.status());
        var facts = result.facts().orElseThrow();
        assertEquals(version, facts.version());
        var visit = facts.rows().get(OracleSchedulingReadRepository.Relation.VISITS).get(0);
        assertEquals("ALIAS", visit.get("SUBJECT_REF"));
        assertFalse(visit.containsKey("PATIENT_ID"));
        assertTrue(result.issues().contains("FORMAL_SOURCE_APPROVAL_UNVERIFIED"));
        verify(jdbc, atLeastOnce()).queryForList(argThat(sql -> sql.startsWith("SELECT ")
                && sql.contains("v.PATIENT_ID IN (:patients)")), argThat((Map<String, ?> p) ->
                List.of("INTERNAL").equals(p.get("patients"))));
        assertTrue(mockingDetails(jdbc).getInvocations().stream().allMatch(call ->
                call.getMethod().getName().equals("queryForList")
                && ((String) call.getArgument(0)).startsWith("SELECT ")
                && !((String) call.getArgument(0)).matches("(?is).*\\b(INSERT|UPDATE|DELETE|MERGE)\\b.*")));
    }

    @Test void rejectsCrossSessionHeader() {
        stub("HC_SESSION s", List.of(header("102", "APPROVED")));
        assertEquals("ACCESS_DENIED", repository(true).read("101", version).status());
    }

    @Test void rejectsCrossSessionVisit() {
        stub("HC_SESSION s", List.of(header("101", "APPROVED")));
        stub("HC_VISIT v", List.of(Map.of("SESSION_ID", new BigDecimal("102"), "RULESET_ID", new BigDecimal("5"))));
        var result = repository(true).read("101", version);
        assertEquals("ACCESS_DENIED", result.status());
        assertTrue(result.facts().isEmpty());
    }

    @Test void rejectsStaleVersion() {
        stub("HC_SESSION s", List.of(header("101", "APPROVED")));
        var stale = new OracleSchedulingReadRepository.Version("5", "6", "9", "11", "13", "3");
        assertEquals("STALE_SNAPSHOT", repository(true).read("101", stale).status());
    }

    @Test void rejectsUnapprovedRuleset() {
        stub("HC_SESSION s", List.of(header("101", "DRAFT")));
        var result = repository(true).read("101", version);
        assertTrue(result.issues().contains("RULESET_UNAPPROVED"));
        assertTrue(result.facts().isEmpty());
    }

    @Test void reportsMissingSession() {
        assertTrue(repository(true).read("101", version).issues().contains("SESSION_MISSING"));
    }

    @Test void validatesSchemaAgainstExplicitProfile() {
        assertEquals("HEALTH_CHECK_TEST", OracleSchedulingSchema.forEnvironment(
                "scheduler-oracle-test", "HEALTH_CHECK_TEST").name());
        assertEquals("HEALTH_CHECK", OracleSchedulingSchema.forEnvironment(
                "scheduler-oracle-production", "HEALTH_CHECK").name());
        for (String invalid : new String[]{null, "", "OTHER", "HEALTH_CHECK", "HEALTH_CHECK_TEST; DROP TABLE X"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> OracleSchedulingSchema.forEnvironment("scheduler-oracle-test", invalid));
        }
    }

    @Test void testSchemaAppliesToAllTablesIncludingJoins() {
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK_TEST.HC_SESSION"), anyMap()))
                .thenReturn(List.of(header("101", "APPROVED")));
        var repo = new OracleSchedulingReadRepository(jdbc, TransactionOperations.withoutTransaction(),
                session -> Optional.of(Map.of("INTERNAL", "ALIAS")), OracleSchedulingSchema.HEALTH_CHECK_TEST);
        assertTrue(repo.read("101", version).facts().isPresent());
        var calls = mockingDetails(jdbc).getInvocations();
        assertEquals(12, calls.size());
        assertTrue(calls.stream().allMatch(call -> {
            String sql = call.getArgument(0);
            return sql.startsWith("SELECT ") && sql.contains("HEALTH_CHECK_TEST.") && !sql.contains("HEALTH_CHECK.");
        }));
    }

    @Test void deniesRevokedScopeEvenWhenNoFactsAreReturned() {
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var repository = new OracleSchedulingReadRepository(jdbc, TransactionOperations.withoutTransaction(),
                session -> reads.getAndIncrement() == 0 ? Optional.of(Map.of("INTERNAL", "ALIAS")) : Optional.empty(),
                OracleSchedulingSchema.HEALTH_CHECK_TEST);
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK_TEST.HC_SESSION"), anyMap()))
                .thenReturn(List.of(header("101", "DRAFT")));

        var result = repository.read("101", version);

        assertEquals("ACCESS_DENIED", result.status());
        assertEquals(List.of("FORMAL_SCOPE_CHANGED"), result.issues());
        assertTrue(result.facts().isEmpty());
    }

    @Test void rejectsUnscopedPatient() {
        stub("HC_SESSION s", List.of(header("101", "APPROVED")));
        stub("HC_VISIT v", List.of(Map.of("VISIT_ID", new BigDecimal("42"), "SESSION_ID", new BigDecimal("101"),
                "RULESET_ID", new BigDecimal("5"), "PATIENT_ID", "SYN-OUT-OF-SCOPE")));
        var result = repository(true).read("101", version);
        assertEquals("ACCESS_DENIED", result.status());
        assertEquals(List.of("VISIT_SCOPE_MISMATCH"), result.issues());
        assertTrue(result.facts().isEmpty());
    }

    @Test void rejectsRevokedScopeAfterReadingFacts() {
        stub("HC_SESSION s", List.of(header("101", "APPROVED")));
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var repository = new OracleSchedulingReadRepository(jdbc, TransactionOperations.withoutTransaction(),
                session -> reads.getAndIncrement() == 0 ? Optional.of(Map.of("INTERNAL", "ALIAS")) : Optional.empty(),
                OracleSchedulingSchema.HEALTH_CHECK);

        var result = repository.read("101", version);

        assertEquals("ACCESS_DENIED", result.status());
        assertEquals(List.of("FORMAL_SCOPE_CHANGED"), result.issues());
        assertTrue(result.facts().isEmpty());
    }

    @Test void rejectsOldRulesetAndCalendarRevisions() {
        stub("HC_SESSION s", List.of(header("101", "APPROVED")));
        var repository = repository(true);
        var obsoleteVersions = List.of(
                new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "13", "2"),
                new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "12", "3"),
                new OracleSchedulingReadRepository.Version("5", "7", "9", "10", "13", "3"));
        for (var obsolete : obsoleteVersions) {
            var result = repository.read("101", obsolete);
            assertEquals("STALE_SNAPSHOT", result.status());
            assertEquals(List.of("SOURCE_VERSION_CHANGED"), result.issues());
            assertTrue(result.facts().isEmpty());
        }
    }

    private OracleSchedulingReadRepository repository(boolean allowed) {
        return new OracleSchedulingReadRepository(jdbc, TransactionOperations.withoutTransaction(),
                session -> allowed ? Optional.of(Map.of("INTERNAL", "ALIAS")) : Optional.empty(), OracleSchedulingSchema.HEALTH_CHECK);
    }

    private void stub(String table, List<Map<String, Object>> rows) {
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK." + table), anyMap())).thenReturn(rows);
    }

    private static Map<String, Object> header(String sessionId, String status) {
        return Map.of("SESSION_ID", new BigDecimal(sessionId), "RULESET_ID", new BigDecimal("5"),
                "SESSION_ROW_VERSION", new BigDecimal("7"), "STATE_REV", new BigDecimal("9"),
                "ACTIVE_CAL_REV", new BigDecimal("11"), "CALENDAR_ROW_VERSION", new BigDecimal("13"),
                "RULESET_STATUS", status, "CALENDAR_STATUS", "PUBLISHED", "RULESET_ROW_VERSION", new BigDecimal("3"));
    }
}
