package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Coverage;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Grant;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Manifest;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.visit.VisitReadScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.support.TransactionOperations;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static com.healthcheckassistant.v2.scheduling.oracle.OfflineOracleSnapshotIntegrationTest.*;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OracleExecutionSnapshotServiceTest {
    @Test void executionReadCannotUseTheProductionSchema() {
        var jdbc = mock(NamedParameterJdbcOperations.class);
        var repository = new OracleSchedulingReadRepository(jdbc, TransactionOperations.withoutTransaction(),
                session -> Optional.empty(), OracleSchedulingSchema.HEALTH_CHECK);
        var read = repository.readExecution("42", new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "13", "3"),
                Map.of("SYN-PATIENT", "SYN-ALIAS"));
        assertEquals("ACCESS_DENIED", read.base().status());
        verifyNoInteractions(jdbc);
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ATTEMPT = "9007199254741991";
    private static final String PRIOR = "9007199254741990";
    private static final String PATIENT = PRIVATE_ID;
    private static final String PRINCIPAL = "SYN-READER";
    private static final Map<String, String> ALIASES = Map.of(PATIENT, SUBJECT_ALIAS);
    private static final OracleSchedulingReadRepository.Version VERSION =
            new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "13", "3");
    private static final Map<String, Authority> AUTHORITIES = Map.of(
            "scope", new Authority("SYN-SCOPE-AUTHORITY", "SYN-ISSUER"),
            "demands", new Authority("SYN-DEMAND-AUTHORITY", "SYN-APPROVER"),
            "executions", new Authority("SYN-EXECUTION-AUTHORITY", "SYN-OPERATIONS"));

    @Test void oneReadOnlyTransactionRetainsAttemptOccurrenceAndEventSource() {
        var fixture = new Fixture("COMPLETED");
        fixture.attempts.add(fixture.attempt(PRIOR, SECOND, "1", "ABORTED", time(8), time(15)));
        fixture.attempts.add(fixture.attempt("9007199254741992", REPEATED, "1", "ABORTED", null, time(17)));
        fixture.events.add(fixture.event("55", PRIOR, SECOND, "STARTED", time(8), time(9)));
        fixture.events.add(fixture.event("56", PRIOR, SECOND, "ABORTED", time(15), time(16)));
        fixture.events.add(fixture.event("57", "9007199254741992", REPEATED, "ABORTED", time(17), time(18)));
        fixture.attempts.add(fixture.attempt("9007199254741993", SECOND, "2", "ABORTED", null, time(19)));
        fixture.events.add(fixture.event("58", "9007199254741993", SECOND, "ABORTED", time(19), time(19)));

        var read = fixture.repository.readExecution(SESSION, VERSION, ALIASES);
        assertEquals(1, fixture.transactions);
        assertEquals(List.of("1", "1", "2", "1"), read.attempts().stream().map(a -> a.occurrence()).toList());
        assertEquals(List.of("1", "1", "1", "2"), read.attempts().stream().map(a -> a.attemptNo()).toList());
        assertEquals(ATTEMPT, read.attempts().get(0).id());
        assertEquals("7", read.attempts().get(0).rowVersion());
        assertEquals("61", read.attempts().get(0).offeringId());
        assertEquals(time(20), read.attempts().get(0).startedAt());
        assertEquals("V2", read.events().get(0).sourceKind());
        assertEquals(time(40), read.events().get(0).recordedAt());
        assertEquals(time(20), read.events().get(1).occurredAt());
        assertEquals(time(21), read.events().get(1).recordedAt());
        assertFalse(read.toString().contains(PATIENT));
    }

    @Test void projectsCompletedHistoryAndLeavesPendingWithoutAnActualSlot() throws IOException {
        var fixture = new Fixture("COMPLETED");
        var draft = fixture.draft();
        var result = fixture.read().applyTo(draft);
        var history = result.at("/payload/facts/observations/tasks");
        assertEquals(1, history.size());
        assertEquals(ATTEMPT, history.get(0).path("attemptId").textValue());
        assertEquals(20, history.get(0).path("actualStartSec").intValue());
        assertEquals(40, history.get(0).path("actualEndSec").intValue());
        assertTrue(history.get(0).path("expectedEndSec").isNull());
        assertEquals(0, result.at("/payload/facts/fixedOccupancies").size());
        assertNotEquals(history, draft.at("/payload/facts/observations/tasks"));
        assertEquals(2, fixture.scopeReads);
        assertEquals(2, fixture.authorityReads);
    }

    @Test void validatesAnAbortedAttemptBeforeProjectingTheNextAttemptOnTheSameOccurrence() throws IOException {
        var fixture = new Fixture("COMPLETED");
        var completed = fixture.attempt(FIRST, "2", "COMPLETED", time(20), time(40));
        fixture.attempts.set(0, completed);
        fixture.attempts.add(fixture.attempt(PRIOR, FIRST, "1", "ABORTED", time(7), time(12)));
        fixture.events.add(fixture.event("61", PRIOR, FIRST, "STARTED", time(7), time(7)));
        fixture.events.add(fixture.event("62", PRIOR, FIRST, "ABORTED", time(12), time(12)));
        fixture.pin();
        assertEquals(ATTEMPT, fixture.read().applyTo(fixture.draft())
                .at("/payload/facts/observations/tasks/0/attemptId").textValue());
    }

    @Test void rejectsFormalAndCrossSessionBeforeReadingAndUsesTrustedResolver() {
        var fixture = new Fixture("COMPLETED");
        failWith("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE",
                () -> fixture.service.read(fixture.principal, SESSION, Mode.FORMAL));
        failWith("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE",
                () -> fixture.service.read(fixture.principal, "43", Mode.SYNTHETIC));
        failWith("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE",
                () -> fixture.service.read(UsernamePasswordAuthenticationToken.unauthenticated(PRINCIPAL, null),
                        SESSION, Mode.SYNTHETIC));
        fixture.aliases = Map.of("SYN-OTHER-PATIENT", SUBJECT_ALIAS);
        failWith("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE", fixture::read);
        assertEquals(0, fixture.transactions);
        verifyNoInteractions(fixture.jdbc);
    }

    @Test void rejectsUnscopedPatientAndExecutionRowsDespiteSqlBinds() {
        var fixture = new Fixture("COMPLETED");
        fixture.visit.put("PATIENT_ID", "SYN-OTHER-PATIENT");
        failWith("ACCESS_DENIED", "VISIT_SCOPE_MISMATCH", fixture::read);
        fixture.visit.put("PATIENT_ID", PATIENT);
        fixture.attempts.get(0).put("SESSION_ID", n("43"));
        failWith("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", fixture::read);
        fixture.attempts.get(0).put("SESSION_ID", n(SESSION));
        fixture.events.get(0).put("TASK_ID", n(SECOND));
        failWith("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", fixture::read);
    }

    @ParameterizedTest
    @CsvSource({"revoke,ACCESS_DENIED,FORMAL_SCOPE_CHANGED", "reissue,ACCESS_DENIED,FORMAL_SCOPE_CHANGED",
            "version,STALE_SNAPSHOT,SOURCE_VERSION_CHANGED", "revoke-execution,STALE_SNAPSHOT,SOURCE_EVIDENCE_INACTIVE"})
    void discardsAReadWhenLiveProofChanges(String change, String status, String code) {
        var fixture = new Fixture("COMPLETED");
        fixture.onExecutionRead = () -> {
            switch (change) {
                case "revoke" -> fixture.allow = false;
                case "reissue" -> {
                    fixture.grantRevision = "2";
                    fixture.proofs.put("scope", fixture.proof("scope", "2", "a".repeat(64), 1, Map.of()));
                }
                case "version" -> fixture.proofs.put("executions", fixture.proof("executions", "2", "a".repeat(64),
                        3, Map.of("demands", "1")));
                case "revoke-execution" -> fixture.revokeExecution();
                default -> fail("Unexpected mutation");
            }
        };
        failWith(status, code, fixture::read);
    }

    @Test void preservesAuthorizationPriorityOverJdbcErrors() {
        var fixture = new Fixture("COMPLETED");
        fixture.onExecutionRead = () -> {
            fixture.allow = false;
            throw new BadSqlGrammarException("test error", "redacted", new SQLException("unavailable", "", 942));
        };
        failWith("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", fixture::read);
        fixture.allow = true;
        fixture.onExecutionRead = () -> {
            throw new BadSqlGrammarException("test error", "redacted", new SQLException("unavailable", "", 1031));
        };
        failWith("DATA_INCOMPLETE", "EXECUTION_READ_UNAVAILABLE", fixture::read);
    }

    @Test void rejectsMissingProofCoverageAndStaleDemandDependency() {
        var fixture = new Fixture("COMPLETED");
        var execution = fixture.proofs.remove("executions");
        failWith("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", fixture::read);
        fixture.proofs.put("executions", fixture.proof("executions", "1", execution.digest(), 2, Map.of("demands", "1")));
        failWith("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED", fixture::read);
        fixture.proofs.put("executions", execution);
        fixture.proofs.put("demands", fixture.proof("demands", "2", "a".repeat(64), 3, Map.of()));
        failWith("STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED", fixture::read);
    }

    @Test void rejectsChangesWithoutTheCorrespondingExecutionCommitment() {
        var fixture = new Fixture("COMPLETED");
        fixture.attempts.get(0).put("ROW_VERSION", n("8"));
        failWith("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED", fixture::read);
        fixture.attempts.get(0).put("ROW_VERSION", n("7"));
        fixture.session.put("SESSION_ROW_VERSION", n("8"));
        failWith("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", fixture::read);
    }

    @ParameterizedTest
    @CsvSource({
            "start,DATA_INCOMPLETE,EXECUTION_HISTORY_MISSING",
            "time,DATA_INCOMPLETE,EXECUTION_HISTORY_MISSING",
            "order,DATA_INCOMPLETE,EXECUTION_HISTORY_INVALID",
            "legacy-event,DATA_INCOMPLETE,EXECUTION_HISTORY_MISSING",
            "multiple,FIXED_ASSIGNMENT_CONFLICT,FIXED_FACTS_CONFLICT",
            "event-state,FIXED_ASSIGNMENT_CONFLICT,FIXED_FACTS_CONFLICT",
            "no-estimate,DATA_INCOMPLETE,EXECUTION_ESTIMATE_MISSING",
            "expired-estimate,STALE_SNAPSHOT,EXECUTION_ESTIMATE_INACTIVE",
            "estimate-outlived-by-proof,DATA_INCOMPLETE,EXECUTION_ESTIMATE_MISSING",
            "missing-estimate-method,DATA_INCOMPLETE,EXECUTION_ESTIMATE_MISSING"
    })
    void rejectsUnsupportedOrConflictingExecutionFacts(String variant, String status, String code) {
        var fixture = new Fixture(List.of("no-estimate", "expired-estimate", "event-state",
                "estimate-outlived-by-proof", "missing-estimate-method").contains(variant)
                ? "IN_PROGRESS" : "COMPLETED");
        switch (variant) {
            case "start" -> fixture.attempts.get(0).put("STARTED_AT", null);
            case "time" -> fixture.tasks.get(0).put("COMPLETED_AT", time(39));
            case "order" -> fixture.events.get(1).put("RECORDED_AT", time(19));
            case "legacy-event" -> fixture.events.get(1).put("SOURCE_KIND", "LEGACY_WS2");
            case "multiple" -> fixture.attempts.add(fixture.attempt(PRIOR, FIRST, "2", "IN_PROGRESS", time(25), null));
            case "event-state" -> fixture.events.add(fixture.event("62", ATTEMPT, FIRST, "TASK_COMPLETED", time(40), time(40)));
            case "no-estimate" -> fixture.estimates.clear();
            case "expired-estimate" -> fixture.estimates.put(ATTEMPT, fixture.estimate(time(40)));
            case "estimate-outlived-by-proof" -> fixture.estimates.put(ATTEMPT,
                    new OracleExecutionSnapshotService.Estimate(ATTEMPT, "61", time(35), time(55),
                            CAPTURE.plusSeconds(4), "SYN-STATION-ESTIMATE", "SYN-METHOD"));
            case "missing-estimate-method" -> fixture.estimates.put(ATTEMPT,
                    new OracleExecutionSnapshotService.Estimate(ATTEMPT, "61", time(35), time(55),
                            CAPTURE.plusSeconds(20), "SYN-STATION-ESTIMATE", null));
            default -> fail("Unexpected fixture case");
        }
        fixture.pin();
        failWith(status, code, fixture::read);
    }

    @Test void retainsJdbcFractionButRefusesLossyWireProjection() {
        var fixture = new Fixture("COMPLETED");
        String fractional = "2026-11-21T08:00:20.000001+08:00";
        fixture.attempts.get(0).put("STARTED_AT", fractional);
        fixture.events.get(1).put("OCCURRED_AT", fractional);
        assertEquals(fractional, fixture.repository.readExecution(SESSION, VERSION, ALIASES).attempts().get(0).startedAt());
        fixture.pin();
        var rejected = assertThrows(SchedulerContractException.class, fixture::read);
        assertEquals("TIME_PRECISION_UNSUPPORTED", rejected.code());
    }

    @Test void queueKeepsItsPolicyGateAndCancellationRequiresSeparateAuthority() throws IOException {
        var queued = new Fixture("QUEUED");
        failWith("POLICY_UNRESOLVED", "QUEUED_POLICY_UNRESOLVED", queued::read);

        var cancelled = new Fixture("CANCELLED");
        failWith("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING", cancelled::read);
        cancelled.terminations.put(FIRST,
                new OracleExecutionSnapshotService.Termination("CANCELLED", time(35), "SYN-AUTHORIZED", "SYN-CANCEL"));
        cancelled.pin();
        var row = cancelled.read().applyTo(cancelled.draft()).at("/payload/facts/observations/tasks/0");
        assertTrue(row.path("actualStartSec").isNull());
        assertEquals("SYN-AUTHORIZED", row.path("reason").textValue());
    }

    @Test void rejectsProjectingOntoADifferentVisitOrAnOldStage05Draft() throws IOException {
        var fixture = new Fixture("IN_PROGRESS");
        var projected = fixture.read();
        var draft = fixture.draft();
        ((ObjectNode) draft.at("/payload/facts/visits/0")).put("subjectRef", "SYN-OTHER");
        failWith("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", () -> projected.applyTo(draft));
        var stale = fixture.draft();
        ((ObjectNode) stale.at("/payload/facts/revisionVector")).put("executions", "SYN-OLD");
        failWith("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED", () -> projected.applyTo(stale));
        var newerGrant = fixture.draft();
        ((ObjectNode) newerGrant.at("/payload/facts/revisionVector")).put("scope", "2");
        failWith("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", () -> projected.applyTo(newerGrant));
    }

    @Test void refusesUnboundV2EventsAndConflictingDraftOccupancies() throws IOException {
        var fixture = new Fixture("IN_PROGRESS");
        var draft = fixture.draft();
        draft.withObject("/payload/facts").putArray("fixedOccupancies").addObject()
                .put("taskId", FIRST).put("offeringId", "61").put("startSec", 20).put("endSec", 54).put("lockKind", "ACTUAL");
        var projected = fixture.read();
        failWith("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT", () -> projected.applyTo(draft));

        fixture.events.get(0).put("BOUND_EXECUTION_ID", null);
        failWith("DATA_INCOMPLETE", "EXECUTION_EVENT_UNBOUND", fixture::read);
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void feedsReadProjectionThroughExistingFullValidatorAndSolver() throws IOException {
        var fixture = new Fixture("IN_PROGRESS");
        var executionProof = fixture.proofs.get("executions");
        var sample = new Sample(VALID);
        sample.authorities.put("executions", executionProof.authority());
        sample.evidence.put("executions", executionProof);
        sample.mutate = draft -> draft.setAll(fixture.read().applyTo(fixture.bindDraft(draft)));
        var committed = JSON.readTree(sample.project(params -> {}));
        sample.pin = new Pin(committed.path("snapshotHash").textValue(), committed.path("inputHash").textValue());
        var adapter = python();
        var result = sample.integrate((bytes, budget) -> {
            var facts = JSON.readTree(bytes).at("/payload/facts");
            assertEquals(55, facts.at("/observations/tasks/0/expectedEndSec").intValue());
            assertTrue(facts.at("/observations/tasks/0/actualEndSec").isNull());
            assertEquals("ACTUAL", facts.at("/fixedOccupancies/0/lockKind").textValue());
            var reply = adapter.solve(bytes, budget);
            var assignments = JSON.readTree(reply).path("assignments");
            assertEquals(20, assignments.get(0).path("startSec").intValue());
            assertEquals(55, assignments.get(0).path("endSec").intValue());
            assertTrue(assignments.get(1).path("startSec").intValue() >= 65);
            return reply;
        });
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("SYNTHETIC", result.dataClass());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
    }

    private static void failWith(String status, String code, org.junit.jupiter.api.function.Executable execute) {
        var failure = assertThrows(SchedulerContractException.class, execute);
        assertEquals(status, failure.status());
        assertEquals(code, failure.code());
    }

    private static final class Fixture {
        final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
        final Map<String, Object> session = row("SESSION_ID", n(SESSION), "RULESET_ID", n("5"),
                "SESSION_ROW_VERSION", n("7"), "STATE_REV", n("9"), "ACTIVE_CAL_REV", n("11"),
                "CALENDAR_ROW_VERSION", n("13"), "RULESET_ROW_VERSION", n("3"), "RULESET_STATUS", "APPROVED",
                "CALENDAR_STATUS", "PUBLISHED", "STARTS_AT", time(0), "ENDS_AT", time(180), "TIMEZONE_REGION", "Asia/Taipei");
        final Map<String, Object> visit = scoped("PATIENT_ID", PATIENT);
        final List<Map<String, Object>> tasks = new ArrayList<>();
        final List<Map<String, Object>> attempts = new ArrayList<>();
        final List<Map<String, Object>> events = new ArrayList<>();
        final Map<String, SourceEvidence> proofs = new HashMap<>();
        final Map<String, OracleExecutionSnapshotService.Estimate> estimates = new HashMap<>();
        final Map<String, OracleExecutionSnapshotService.Termination> terminations = new HashMap<>();
        final UsernamePasswordAuthenticationToken principal = UsernamePasswordAuthenticationToken.authenticated(
                PRINCIPAL, null, List.of(new SimpleGrantedAuthority("ROLE_V2_READ")));
        final OracleSchedulingReadRepository repository;
        final OracleExecutionSnapshotService service;
        final String state;
        boolean allow = true;
        String grantRevision = "1";
        Map<String, String> aliases = ALIASES;
        Runnable onExecutionRead = () -> {};
        int transactions;
        int scopeReads;
        int authorityReads;
        boolean transactionActive;

        Fixture(String state) {
            this.state = state;
            tasks.add(task(FIRST, "8", "1", state, "COMPLETED".equals(state) ? time(40) : null));
            tasks.add(task(SECOND, "9", "1", "PENDING", null));
            tasks.add(task(REPEATED, "9", "2", "PENDING", null));
            if ("COMPLETED".equals(state)) {
                attempts.add(attempt(FIRST, "1", state, time(20), time(40)));
                events.add(event("51", ATTEMPT, FIRST, "TASK_COMPLETED", time(40), time(40)));
                events.add(event("52", ATTEMPT, FIRST, "STARTED", time(20), time(21)));
            } else if ("IN_PROGRESS".equals(state)) {
                attempts.add(attempt(FIRST, "1", state, time(20), null));
                events.add(event("52", ATTEMPT, FIRST, "STARTED", time(20), time(21)));
                estimates.put(ATTEMPT, estimate(time(55)));
            } else if ("QUEUED".equals(state)) {
                var queued = attempt(FIRST, "1", state, null, null);
                queued.put("QUEUED_AT", time(15));
                attempts.add(queued);
                events.add(event("52", ATTEMPT, FIRST, "QUEUED", time(15), time(16)));
            }
            when(jdbc.queryForList(anyString(), anyMap())).thenAnswer(call -> {
                assertTrue(transactionActive);
                String sql = call.getArgument(0);
                Map<String, Object> parameters = call.getArgument(1);
                assertFalse(sql.contains("HEALTH_CHECK."));
                assertEquals(n(SESSION), parameters.get("session"));
                if (sql.contains("FROM HEALTH_CHECK_TEST.HC_SESSION ")) return List.of(session);
                if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT ")) return List.of(visit);
                if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM ")) return tasks;
                if (sql.contains("FROM HEALTH_CHECK_TEST.HC_OFFERING ")) {
                    return List.of(row("RULESET_ID", n("5"), "EXAM_DEF_ID", n("8"), "OFFERING_ID", n("61")));
                }
                if (sql.contains("FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC")) {
                    assertTrue(sql.contains("v.PATIENT_ID IN (:patients)"));
                    assertTrue(sql.contains("e.SESSION_ID = v.SESSION_ID"));
                    assertTrue(sql.contains("e.RULESET_ID = v.RULESET_ID"));
                    assertEquals(List.of(PATIENT), parameters.get("patients"));
                    assertEquals(n("5"), parameters.get("ruleset"));
                    if (sql.contains("HC_SCHED_EXEC_EVENT_RO")) {
                        assertTrue(sql.contains("FF6TZH:TZM"));
                        return events;
                    }
                    onExecutionRead.run();
                    return attempts;
                }
                return List.of();
            });
            repository = new OracleSchedulingReadRepository(jdbc, new TransactionOperations() {
                @Override public <T> T execute(TransactionCallback<T> action) {
                    assertFalse(transactionActive);
                    transactions++;
                    transactionActive = true;
                    try {
                        return action.doInTransaction(mock(TransactionStatus.class));
                    } finally {
                        transactionActive = false;
                    }
                }
            }, sessionId -> Optional.empty(), OracleSchedulingSchema.HEALTH_CHECK_TEST);
            service = new OracleExecutionSnapshotService(repository, caller -> {
                scopeReads++;
                return caller == principal && allow
                        ? Optional.of(new VisitReadScope(PRINCIPAL, Map.of(SESSION, Set.of(PATIENT)))) : Optional.empty();
            }, (caller, purpose, sessionId) -> {
                authorityReads++;
                assertSame(principal, caller);
                assertEquals(SESSION, sessionId);
                assertEquals(OracleExecutionSnapshotService.PURPOSE, purpose);
                var grant = new Grant(SCOPE, PRINCIPAL, grantRevision, allow, CAPTURE.minusSeconds(5), CAPTURE.plusSeconds(25));
                return Optional.of(new OracleExecutionSnapshotService.ReadEvidence(new Manifest(grant, null, null, proofs),
                        VERSION, aliases, estimates, terminations));
            }, Clock.fixed(CAPTURE, ZoneOffset.UTC), AUTHORITIES);
            proofs.put("scope", proof("scope", "1", "a".repeat(64), 1, Map.of()));
            proofs.put("demands", proof("demands", "1", "a".repeat(64), 3, Map.of()));
            pin();
        }

        void pin() {
            var committed = repository.readExecution(SESSION, VERSION, ALIASES);
            assertTrue(committed.base().facts().isPresent(), () -> committed.base().issues().toString());
            proofs.put("executions", proof("executions", "1",
                    OracleExecutionProjection.digest(committed, estimates, terminations), 3, Map.of("demands", "1")));
            clearInvocations(jdbc);
            transactions = 0;
        }

        OracleExecutionProjection read() { return service.read(principal, SESSION, Mode.SYNTHETIC); }

        ObjectNode draft() throws IOException {
            var raw = (ObjectNode) JSON.readTree(preparedSnapshot(draft -> {}));
            return bindDraft(raw);
        }

        ObjectNode bindDraft(ObjectNode draft) {
            var f = (ObjectNode) draft.at("/payload/facts");
            ((ObjectNode) f.at("/tasks/0")).put("status", state);
            var proof = proofs.get("executions");
            for (var row : f.path("sources")) {
                if ("executions".equals(row.path("kind").textValue())) {
                    ((ObjectNode) row).put("sourceRef", proof.sourceRef()).put("contentHash", proof.digest())
                            .put("revocationRef", proof.lifecycle().ref());
                }
            }
            return draft;
        }

        SourceEvidence proof(String kind, String revision, String digest, int count, Map<String, String> deps) {
            return new SourceEvidence(new FormalSchedulingSource.Evidence(revision,
                    FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, CAPTURE.minusSeconds(5), CAPTURE.plusSeconds(20)),
                    AUTHORITIES.get(kind), true, SCOPE, digest, deps, new Coverage("SYN-COVER", revision, true, count),
                    new Lifecycle("SYN-LIFECYCLE-" + kind, revision, null), "SYN-" + kind, "SYN-APPROVAL");
        }

        void revokeExecution() {
            var old = proofs.get("executions");
            var revoked = new FormalSchedulingSource.Evidence("1", FormalSchedulingSource.Approval.REVOKED,
                    old.proof().validFrom(), old.proof().expiresAt());
            proofs.put("executions", new SourceEvidence(revoked, old.authority(), true, SCOPE, old.digest(),
                    old.dependencies(), old.coverage(), new Lifecycle(old.lifecycle().ref(), "2", "SYN-REVOKED"),
                    old.sourceRef(), old.approvalRef()));
        }

        OracleExecutionSnapshotService.Estimate estimate(String end) {
            return new OracleExecutionSnapshotService.Estimate(ATTEMPT, "61", time(35), end,
                    CAPTURE.plusSeconds(20), "SYN-STATION-ESTIMATE", "SYN-METHOD");
        }

        Map<String, Object> task(String id, String exam, String occurrence, String status, String completed) {
            return scoped("TASK_ID", n(id), "EXAM_DEF_ID", n(exam), "OCCURRENCE_NO", n(occurrence),
                    "STATUS", status, "ROW_VERSION", n("7"), "COMPLETED_AT", completed);
        }

        Map<String, Object> attempt(String task, String sequence, String status, String start, String end) {
            return attempt(ATTEMPT, task, sequence, status, start, end);
        }

        Map<String, Object> attempt(String id, String task, String sequence, String status, String start, String end) {
            boolean first = FIRST.equals(task);
            return scoped("EXECUTION_ID", n(id), "TASK_ID", n(task), "ATTEMPT_NO", n(sequence), "STATUS", status,
                    "EXAM_DEF_ID", n(first ? "8" : "9"), "OFFERING_ID", n(first ? "61" : "62"),
                    "STARTED_AT", start, "ENDED_AT", end, "SOURCE_KIND", "LIVE", "ROW_VERSION", n("7"));
        }

        Map<String, Object> event(String id, String attempt, String task, String kind, String occurred, String recorded) {
            return scoped("EVENT_ID", n(id), "EXECUTION_ID", n(attempt), "BOUND_EXECUTION_ID", n(attempt),
                    "TASK_ID", n(task), "EVENT_TYPE", kind, "OCCURRED_AT", occurred, "RECORDED_AT", recorded,
                    "SOURCE_KIND", "V2", "PAYLOAD_HASH", "a".repeat(64));
        }
    }

    private static Map<String, Object> scoped(Object... values) {
        var row = row(values);
        row.put("SESSION_ID", n(SESSION));
        row.put("RULESET_ID", n("5"));
        row.put("VISIT_ID", n("42"));
        return row;
    }

    private static Map<String, Object> row(Object... values) {
        var row = new LinkedHashMap<String, Object>();
        for (int i = 0; i < values.length; i += 2) row.put((String) values[i], values[i + 1]);
        return row;
    }

    private static BigDecimal n(String value) { return new BigDecimal(value); }
}
