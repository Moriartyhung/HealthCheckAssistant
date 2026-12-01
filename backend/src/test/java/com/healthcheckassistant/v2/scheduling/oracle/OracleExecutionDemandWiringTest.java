package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.registration.DemandSource;
import com.healthcheckassistant.v2.registration.VisitRegistrationRequest.ExamRequirement;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Coverage;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Grant;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Manifest;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Scope;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.Decision;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.EntryRef;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.DemandVerification;
import com.healthcheckassistant.v2.visit.VisitReadScope;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 06D-6B: demand/selection reconciliation inside the evidence-gated execution read. All data and ports are
 * synthetic test doubles; none stands in for a formal authority. JDBC is a plain dynamic proxy (no Mockito).
 */
class OracleExecutionDemandWiringTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION = "9007199254740993";
    private static final String RULESET = "5";
    private static final Scope SCOPE = new Scope(SESSION, RULESET, "SYN-ORACLE-SCOPE");
    private static final Instant CAPTURE = Instant.parse("2026-11-21T00:00:40Z");
    private static final OffsetDateTime EPOCH = OffsetDateTime.parse("2026-11-21T08:00:00+08:00");
    private static final String PATIENT = "SYN-INTERNAL-VISIT";
    private static final String ALIAS = "SYN-SUBJECT";
    private static final String PRINCIPAL = "SYN-READER";
    private static final String FIRST = "9007199254740995";
    private static final String SECOND = "9007199254740996";
    private static final String REPEATED = "9007199254740997";
    private static final String ATTEMPT = "9007199254741991";
    private static final String CATALOG_HASH = "c".repeat(64);
    private static final OracleSchedulingReadRepository.Version VERSION =
            new OracleSchedulingReadRepository.Version(RULESET, "7", "9", "11", "13", "3");
    private static final Map<String, Authority> AUTHORITIES = Map.of(
            "scope", new Authority("SYN-SCOPE-AUTHORITY", "SYN-ISSUER"),
            "demands", new Authority("SYN-DEMAND-AUTHORITY", "SYN-APPROVER"),
            "executions", new Authority("SYN-EXECUTION-AUTHORITY", "SYN-OPERATIONS"));

    @Test void reconcilesTheSameTransactionFactsAndProjectsOnlySelectedActualOccupancy() {
        var f = new Fixture();
        var projection = f.gated().read(f.principal, SESSION, Mode.SYNTHETIC);

        assertTrue(projection.demandsReconciled());
        assertEquals(1, f.transactions, "Demand facts must come from the one read-only execution transaction");
        assertEquals(1, f.catalogReads);
        assertEquals(1, f.selectionReads);
        assertEquals(1, f.entryReads);

        var result = projection.applyTo(f.draft());
        var fixed = result.at("/payload/facts/fixedOccupancies");
        assertEquals(1, fixed.size());
        assertEquals(FIRST, fixed.get(0).path("taskId").textValue());
        assertEquals("ACTUAL", fixed.get(0).path("lockKind").textValue());
        assertEquals(20, fixed.get(0).path("startSec").intValue());
        assertEquals(55, fixed.get(0).path("endSec").intValue());
        assertFalse(result.toString().contains(PATIENT));
    }

    @Test void existingConstructorKeepsThePreviousBehaviourWithoutTouchingDemandPorts() {
        var f = new Fixture();
        var projection = f.ungated().read(f.principal, SESSION, Mode.SYNTHETIC);

        assertFalse(projection.demandsReconciled());
        assertEquals(0, f.catalogReads + f.selectionReads + f.entryReads);
        var fixed = projection.applyTo(f.draft()).at("/payload/facts/fixedOccupancies");
        assertEquals(1, fixed.size());
        assertEquals(FIRST, fixed.get(0).path("taskId").textValue());
    }

    @Test void demandVerificationIsRequiredWhenTheGatedConstructorIsUsed() {
        var f = new Fixture();
        assertThrows(NullPointerException.class, () -> new OracleExecutionSnapshotService(f.repository, f::scope,
                f::evidence, Clock.fixed(CAPTURE, ZoneOffset.UTC), AUTHORITIES, null));
    }

    @Test void rejectsMissingSelectionDecisionWithoutAnyProjection() {
        var f = new Fixture();
        f.decisions.remove(2);
        reject(f, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING", "demands");
    }

    @Test void rejectsAnUnapprovedChecklistAndAMissingEntryPort() {
        var unapproved = new Fixture();
        unapproved.catalogDenial = "SOURCE_NOT_APPROVED";
        reject(unapproved, "DATA_INCOMPLETE", "DEMAND_UNAPPROVED", "demands");
        assertEquals(0, unapproved.selectionReads);

        var noEntries = new Fixture();
        noEntries.entries = null;
        reject(noEntries, "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", "demands");
        assertEquals(0, noEntries.catalogReads);
    }

    @Test void rejectsTaskRowsThatNoLongerMatchTheChecklist() {
        var f = new Fixture();
        f.tasks.get(1).put("VARIANT_CODE", "ABDOMEN");
        f.pin();
        reject(f, "INPUT_INVALID", "TASK_DEMAND_MISMATCH", "demands");
    }

    @Test void rejectsAnAuthoritativeChecklistRevisionThatDiffersFromTheManifest() {
        var f = new Fixture();
        f.catalogRevision = "2";
        reject(f, "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", "demands");
    }

    @Test void rejectsAnExecutionProofBoundToAnotherDemandRevisionBeforeReading() {
        var f = new Fixture();
        f.executionDemandDependency = "2";
        f.pin();
        reject(f, "STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED", null);
        assertEquals(0, f.transactions);
        assertEquals(0, f.catalogReads);
    }

    @Test void rejectsAChangedSelectionCommitment() {
        var f = new Fixture();
        f.decisions.set(2, new Decision(f.checklist.get(2), REPEATED, "SELECTED", "SYN-ALTERED", "1"));
        reject(f, "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED", "demands");
    }

    @Test void neverTurnsANotSelectedOccurrenceIntoAnActualOccupancy() {
        var f = new Fixture();
        // Only the declined occurrence is running, with a complete estimate, so nothing else would refuse it.
        f.tasks.get(0).put("STATUS", "PENDING");
        f.attempts.clear();
        f.events.clear();
        f.estimates.clear();
        String declinedAttempt = "9007199254741992";
        f.tasks.get(2).put("STATUS", "IN_PROGRESS");
        f.attempts.add(f.attempt(declinedAttempt, REPEATED, "9", "62", "IN_PROGRESS"));
        f.events.add(f.event("53", declinedAttempt, REPEATED, "STARTED", time(25), time(26)));
        f.estimates.put(declinedAttempt, new OracleExecutionSnapshotService.Estimate(declinedAttempt, "62", time(35),
                time(60), CAPTURE.plusSeconds(20), "SYN-STATION-ESTIMATE", "SYN-METHOD"));
        f.pin();

        // Without the gate the pre-06D-6B projection would emit an ACTUAL slot for the declined occurrence.
        var ungated = f.ungated().read(f.principal, SESSION, Mode.SYNTHETIC);
        var fixed = ungated.applyTo(f.draft()).at("/payload/facts/fixedOccupancies");
        assertEquals(1, fixed.size());
        assertEquals(REPEATED, fixed.get(0).path("taskId").textValue());

        reject(f, "FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT", null);
        assertEquals(1, f.catalogReads, "Reconciliation itself passes; the projection refuses the declined task");
    }

    @Test void grantRevocationDuringTheReadOutranksADemandFailure() {
        var f = new Fixture();
        f.decisions.remove(2);
        f.onExecutionRead = () -> f.allow = false;
        reject(f, "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", null);
    }

    @Test void aDemandScopeDenialOutranksAConcurrentSourceVersionChange() {
        var f = new Fixture();
        f.entries = Map.of("SYN-OTHER-PATIENT", new EntryRef("synthetic-demand", 1));
        f.onExecutionRead = () -> f.executionRevisionLabel = "SYN-LIFECYCLE-NEXT";
        reject(f, "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH", "demands");
        assertEquals(0, f.catalogReads, "Scope denial must precede any catalog read");
    }

    @Test void aSourceChangeWhileReconcilingIsCaughtByThePostReadRecheck() {
        var f = new Fixture();
        f.onSelectionRead = () -> f.grantRevision = "2";
        reject(f, "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", null);

        var g = new Fixture();
        g.onSelectionRead = () -> g.executionRevisionLabel = "SYN-LIFECYCLE-NEXT";
        reject(g, "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", null);
    }

    @Test void draftMustCarryTheReconciledDecisionsRevisionAndCommitment() {
        var decision = new Fixture();
        var projection = decision.gated().read(decision.principal, SESSION, Mode.SYNTHETIC);
        var draft = decision.draft();
        ((ObjectNode) draft.at("/payload/facts/tasks/2")).put("selectionDecision", "SELECTED");
        var failure = assertThrows(SchedulerContractException.class, () -> projection.applyTo(draft));
        assertEquals("STALE_SNAPSHOT", failure.status());
        assertEquals("SOURCE_CONTENT_CHANGED", failure.code());

        var commitment = new Fixture();
        var second = commitment.gated().read(commitment.principal, SESSION, Mode.SYNTHETIC);
        var otherDraft = commitment.draft();
        for (var row : otherDraft.at("/payload/facts/sources")) {
            if ("demands".equals(row.path("kind").textValue())) ((ObjectNode) row).put("contentHash", "e".repeat(64));
        }
        failure = assertThrows(SchedulerContractException.class, () -> second.applyTo(otherDraft));
        assertEquals("SOURCE_CONTENT_CHANGED", failure.code());

        var revision = new Fixture();
        var third = revision.gated().read(revision.principal, SESSION, Mode.SYNTHETIC);
        var revisedDraft = revision.draft();
        ((ObjectNode) revisedDraft.at("/payload/facts/revisionVector")).put("demands", "2");
        failure = assertThrows(SchedulerContractException.class, () -> third.applyTo(revisedDraft));
        assertEquals("SOURCE_CONTENT_CHANGED", failure.code());
    }

    @Test void formalModeIsRefusedBeforeAnyReadEvenWithTheGate() {
        var f = new Fixture();
        var failure = assertThrows(SchedulerContractException.class,
                () -> f.gated().read(f.principal, SESSION, Mode.FORMAL));
        assertEquals("ACCESS_DENIED", failure.status());
        assertEquals(0, f.transactions + f.catalogReads + f.selectionReads + f.entryReads);
    }

    private static void reject(Fixture f, String status, String code, String path) {
        var failure = assertThrows(SchedulerContractException.class,
                () -> f.gated().read(f.principal, SESSION, Mode.SYNTHETIC));
        assertEquals(status, failure.status(), () -> "code=" + failure.code() + " path=" + failure.path());
        assertEquals(code, failure.code());
        if (path != null) assertEquals(path, failure.path());
    }

    /** Package-visible so 06D-6C draft projection tests reuse the same gated read. */
    static final class Fixture {
        final UsernamePasswordAuthenticationToken principal = UsernamePasswordAuthenticationToken.authenticated(
                PRINCIPAL, null, List.of(new SimpleGrantedAuthority("ROLE_V2_READ")));
        final Map<String, Object> session = row("SESSION_ID", n(SESSION), "RULESET_ID", n(RULESET),
                "SESSION_ROW_VERSION", n("7"), "STATE_REV", n("9"), "ACTIVE_CAL_REV", n("11"),
                "CALENDAR_ROW_VERSION", n("13"), "RULESET_ROW_VERSION", n("3"), "RULESET_STATUS", "APPROVED",
                "CALENDAR_STATUS", "PUBLISHED", "STARTS_AT", time(0), "ENDS_AT", time(180),
                "TIMEZONE_REGION", "Asia/Taipei", "VERSION_CODE", "SYN-R3");
        final Map<String, Object> visit = scoped("VISIT_ID", n("42"), "PATIENT_ID", PATIENT, "OCCURRENCE_NO", n("1"),
                "STATUS", "CHECKED_IN", "MOBILITY_PROFILE", "WALK", "RELEASE_AT", time(2), "DUE_AT", time(180));
        final List<Map<String, Object>> visitEvents = new ArrayList<>(List.of(
                row("VISIT_EVENT_ID", n("53"), "RULESET_ID", n(RULESET), "VISIT_ID", n("42"),
                        "EVENT_TYPE", "LOCATION_OBSERVED", "OCCURRED_AT", time(40), "LOCATION_ID", n("81"))));
        final List<Map<String, Object>> offerWindows = new ArrayList<>(List.of(
                window("61", "ALLOW", 0, 180), window("62", "ALLOW", 0, 180), window("62", "BLOCK", 80, 100)));
        final List<Map<String, Object>> travel = new ArrayList<>(List.of(edge("81", "82", 7, 7), edge("82", "81", 13, 13)));
        final List<Map<String, Object>> tasks = new ArrayList<>();
        final List<Map<String, Object>> attempts = new ArrayList<>();
        final List<Map<String, Object>> events = new ArrayList<>();
        final List<ExamRequirement> checklist = new ArrayList<>(List.of(
                new ExamRequirement("SYN-A", "1", "GENERAL", true, time(2), time(60)),
                new ExamRequirement("SYN-B", "1", "GENERAL", false, time(42), time(175)),
                new ExamRequirement("SYN-B", "2", "GENERAL", false, time(42), time(175))));
        final List<Decision> decisions = new ArrayList<>();
        final Map<String, OracleExecutionSnapshotService.Estimate> estimates = new HashMap<>();
        final OracleSchedulingReadRepository repository;
        Map<String, EntryRef> entries = Map.of(PATIENT, new EntryRef("synthetic-demand", 1));
        String catalogDenial;
        String catalogRevision = "1";
        String executionDemandDependency = "1";
        String executionRevisionLabel = "SYN-LIFECYCLE-executions";
        String grantRevision = "1";
        String executionDigest;
        String demandDigest;
        boolean allow = true;
        boolean transactionActive;
        Runnable onExecutionRead = () -> {};
        Runnable onSelectionRead = () -> {};
        int transactions;
        int catalogReads;
        int selectionReads;
        int entryReads;

        Fixture() {
            tasks.add(task(FIRST, "8", "1", "Y", "IN_PROGRESS", 2, 60));
            tasks.add(task(SECOND, "9", "1", "N", "PENDING", 42, 175));
            tasks.add(task(REPEATED, "9", "2", "N", "PENDING", 42, 175));
            attempts.add(attempt(ATTEMPT, FIRST, "8", "61", "IN_PROGRESS"));
            events.add(event("52", ATTEMPT, FIRST, "STARTED", time(20), time(21)));
            estimates.put(ATTEMPT, new OracleExecutionSnapshotService.Estimate(ATTEMPT, "61", time(35), time(55),
                    CAPTURE.plusSeconds(20), "SYN-STATION-ESTIMATE", "SYN-METHOD"));
            decisions.add(new Decision(checklist.get(0), FIRST, "SELECTED", "SYN-REQUIRED-1", "1"));
            decisions.add(new Decision(checklist.get(1), SECOND, "SELECTED", "SYN-SELECTED-1", "1"));
            decisions.add(new Decision(checklist.get(2), REPEATED, "NOT_SELECTED", "SYN-DECLINED-2", "1"));
            var jdbc = (NamedParameterJdbcOperations) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{NamedParameterJdbcOperations.class}, (proxy, method, args) -> {
                        if (!"queryForList".equals(method.getName()) || args == null || args.length != 2
                                || !(args[0] instanceof String sql)) {
                            throw new UnsupportedOperationException(method.getName());
                        }
                        return query(sql);
                    });
            repository = new OracleSchedulingReadRepository(jdbc, new TransactionOperations() {
                @Override public <T> T execute(TransactionCallback<T> action) {
                    assertFalse(transactionActive);
                    transactions++;
                    transactionActive = true;
                    try {
                        return action.doInTransaction(null);
                    } finally {
                        transactionActive = false;
                    }
                }
            }, sessionId -> Optional.empty(), OracleSchedulingSchema.HEALTH_CHECK_TEST);
            pin();
        }

        List<Map<String, Object>> query(String sql) {
            assertTrue(transactionActive, "Every Oracle read must happen inside the single read-only transaction");
            assertFalse(sql.contains("HEALTH_CHECK."), "Production schema must never be queried");
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_SESSION ")) return List.of(session);
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT ")) return List.of(visit);
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM ")) return tasks;
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_EXAM_DEF ")) {
                return List.of(row("RULESET_ID", n(RULESET), "EXAM_DEF_ID", n("8"), "EXAM_CODE", "SYN-A"),
                        row("RULESET_ID", n(RULESET), "EXAM_DEF_ID", n("9"), "EXAM_CODE", "SYN-B"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_OFFERING ")) {
                return List.of(offering("61", "8", "71"), offering("62", "9", "72"));
            }
            // Relations used only by the 06D-6C draft projection; the execution digest does not cover them.
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EVENT ")) return visitEvents;
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_CHECKPOINT ")) {
                return List.of(row("RULESET_ID", n(RULESET), "CHECKPOINT_ID", n("71"), "LOCATION_ID", n("81")),
                        row("RULESET_ID", n(RULESET), "CHECKPOINT_ID", n("72"), "LOCATION_ID", n("82")));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_CP_WINDOW ")) {
                return List.of(capacity("71", 0, 180, "1"), capacity("72", 0, 90, "1"), capacity("72", 90, 180, "2"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_OFFER_WINDOW ")) return offerWindows;
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_TRAVEL_TIME ")) return travel;
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_EXAM_RULE ")) {
                return List.of(row("RULESET_ID", n(RULESET), "FROM_EXAM_ID", n("8"), "TO_EXAM_ID", n("9"),
                        "RULE_TYPE", "PRECEDENCE", "STRENGTH", "HARD", "APPLIES_VARIANT", "ANY", "FROM_ANCHOR", "END",
                        "TO_ANCHOR", "START", "MIN_LAG_SEC", n("10"), "MAX_LAG_SEC", n("120")));
            }
            if (sql.contains("HC_SCHED_EXEC_EVENT_RO")) return events;
            if (sql.contains("HC_SCHED_EXEC_RO")) {
                onExecutionRead.run();
                return attempts;
            }
            return List.of();
        }

        /**
         * Sets one task's Oracle window (null clears it) and keeps the synthetic checklist and decision for that
         * occurrence consistent, as a re-approved synthetic demand would. Call {@link #pin()} afterwards.
         */
        void window(int index, String earliest, String latest) {
            var task = tasks.get(index);
            task.put("EARLIEST_START_AT", earliest);
            task.put("LATEST_END_AT", latest);
            var old = checklist.get(index);
            var replaced = new ExamRequirement(old.examCode(), old.occurrenceNo(), old.variantCode(), old.required(),
                    earliest, latest);
            checklist.set(index, replaced);
            var decision = decisions.get(index);
            decisions.set(index, new Decision(replaced, decision.taskId(), decision.decision(), decision.evidenceRef(),
                    decision.revision()));
        }

        /** Pins both commitments from the current synthetic rows, as the trusted test authority would. */
        void pin() {
            var committed = repository.readExecution(SESSION, VERSION, Map.of(PATIENT, ALIAS));
            assertTrue(committed.base().facts().isPresent(), () -> committed.base().issues().toString());
            executionDigest = OracleExecutionProjection.digest(committed, estimates, Map.of());
            demandDigest = commitment();
            transactions = 0;
        }

        String commitment() {
            var root = JSON.createObjectNode().put("catalogHash", CATALOG_HASH);
            var choices = root.putArray("choices");
            for (var d : decisions) {
                choices.addObject().put("taskId", d.taskId()).put("decision", d.decision())
                        .put("evidenceRef", d.evidenceRef()).put("revision", d.revision());
            }
            return SchedulerContractHashes.hash(root);
        }

        Optional<VisitReadScope> scope(java.security.Principal caller) {
            return caller == principal && allow
                    ? Optional.of(new VisitReadScope(PRINCIPAL, Map.of(SESSION, Set.of(PATIENT)))) : Optional.empty();
        }

        Optional<OracleExecutionSnapshotService.ReadEvidence> evidence(java.security.Principal caller, String purpose,
                                                                       String sessionId) {
            assertSame(principal, caller);
            assertEquals(OracleExecutionSnapshotService.PURPOSE, purpose);
            var grant = new Grant(SCOPE, PRINCIPAL, grantRevision, allow, CAPTURE.minusSeconds(5), CAPTURE.plusSeconds(25));
            var proofs = new LinkedHashMap<String, SourceEvidence>();
            proofs.put("scope", proof("scope", grantRevision, "a".repeat(64), 1, Map.of(), "SYN-LIFECYCLE-scope"));
            proofs.put("demands", proof("demands", "1", demandDigest, checklist.size(), Map.of("ruleset", "3"),
                    "SYN-LIFECYCLE-demands"));
            proofs.put("executions", proof("executions", "1", executionDigest, tasks.size(),
                    Map.of("demands", executionDemandDependency), executionRevisionLabel));
            return Optional.of(new OracleExecutionSnapshotService.ReadEvidence(new Manifest(grant, null, null, proofs),
                    VERSION, Map.of(PATIENT, ALIAS), estimates, Map.of()));
        }

        SourceEvidence proof(String kind, String revision, String digest, int count, Map<String, String> deps,
                             String lifecycle) {
            return new SourceEvidence(new FormalSchedulingSource.Evidence(revision,
                    FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, CAPTURE.minusSeconds(5), CAPTURE.plusSeconds(20)),
                    AUTHORITIES.get(kind), true, SCOPE, digest, deps, new Coverage("SYN-COVER", revision, true, count),
                    new Lifecycle(lifecycle, revision, null), "SYN-" + kind, "SYN-APPROVAL");
        }

        OracleDemandSelectionReconciler reconciler() {
            DemandSource catalog = new DemandSource() {
                @Override public Optional<Snapshot> resolve(Query query) {
                    return fail("The gate must use check() to keep the source diagnostic");
                }

                @Override public Resolution check(Query query) {
                    catalogReads++;
                    assertEquals("demand:synthetic-demand/r1/entry-0001", query.reference());
                    assertEquals(PATIENT, query.patientId());
                    if (catalogDenial != null) return new Resolution(null, catalogDenial, null);
                    return new Resolution(new Snapshot(query.reference(), catalogRevision, "d".repeat(64), SESSION,
                            RULESET, "SYN-R3", "3", PATIENT, true, checklist), null, CATALOG_HASH);
                }
            };
            return new OracleDemandSelectionReconciler(catalog, (sessionId, subject, revision) -> {
                selectionReads++;
                assertEquals(ALIAS, subject);
                onSelectionRead.run();
                return Optional.of(List.copyOf(decisions));
            });
        }

        OracleExecutionSnapshotService gated() {
            return new OracleExecutionSnapshotService(repository, this::scope, this::evidence,
                    Clock.fixed(CAPTURE, ZoneOffset.UTC), AUTHORITIES, new DemandVerification(reconciler(),
                    (caller, purpose, sessionId) -> {
                        entryReads++;
                        assertSame(principal, caller);
                        return Optional.ofNullable(entries);
                    }));
        }

        OracleExecutionProjection readGated() {
            return gated().read(principal, SESSION, Mode.SYNTHETIC);
        }

        OracleExecutionSnapshotService ungated() {
            return new OracleExecutionSnapshotService(repository, this::scope, this::evidence,
                    Clock.fixed(CAPTURE, ZoneOffset.UTC), AUTHORITIES);
        }

        /** Minimal synthetic Stage 05 draft carrying exactly the fields the projection checks. */
        ObjectNode draft() {
            var root = JSON.createObjectNode();
            var payload = root.putObject("payload");
            payload.putObject("baseline").put("baselineKind", "SYNTHETIC_REFERENCE").put("sessionId", SESSION);
            var facts = payload.putObject("facts").put("dataClass", "SYNTHETIC").put("sessionId", SESSION)
                    .put("rulesetRevision", "3").put("calendarRevision", "11").put("capturedAt", time(40));
            facts.putObject("time").put("epochAt", time(0)).put("timezoneRegion", "Asia/Taipei").put("horizonSec", 180);
            facts.putObject("revisionVector").put("scope", grantRevision).put("executions", "1").put("demands", "1");
            var sources = facts.putArray("sources");
            sources.addObject().put("kind", "executions").put("revision", "1").put("contentHash", executionDigest)
                    .put("sourceRef", "SYN-executions").put("revocationRef", executionRevisionLabel)
                    .put("sessionId", SESSION).put("complete", true);
            sources.addObject().put("kind", "demands").put("revision", "1").put("contentHash", demandDigest)
                    .put("sourceRef", "SYN-demands").put("revocationRef", "SYN-LIFECYCLE-demands")
                    .put("sessionId", SESSION).put("complete", true);
            facts.putArray("visits").addObject().put("visitId", "42").put("subjectRef", ALIAS);
            var rows = facts.putArray("tasks");
            for (var d : decisions) {
                var task = tasks.stream().filter(t -> d.taskId().equals(((BigDecimal) t.get("TASK_ID")).toPlainString()))
                        .findFirst().orElseThrow();
                rows.addObject().put("taskId", d.taskId()).put("visitId", "42")
                        .put("examDefId", ((BigDecimal) task.get("EXAM_DEF_ID")).toPlainString())
                        .put("occurrenceNo", ((BigDecimal) task.get("OCCURRENCE_NO")).intValue())
                        .put("status", (String) task.get("STATUS")).put("selectionDecision", d.decision());
            }
            facts.putObject("observations").putArray("visits");
            facts.putArray("fixedOccupancies");
            return root;
        }

        Map<String, Object> task(String id, String exam, String occurrence, String required, String status,
                                 int earliest, int latest) {
            return scoped("TASK_ID", n(id), "VISIT_ID", n("42"), "EXAM_DEF_ID", n(exam), "OCCURRENCE_NO", n(occurrence),
                    "VARIANT_CODE", "GENERAL", "REQUIRED", required, "STATUS", status, "ROW_VERSION", n("7"),
                    "EARLIEST_START_AT", time(earliest), "LATEST_END_AT", time(latest), "COMPLETED_AT", null);
        }

        Map<String, Object> offering(String id, String exam, String checkpoint) {
            return row("RULESET_ID", n(RULESET), "OFFERING_ID", n(id), "EXAM_DEF_ID", n(exam),
                    "CHECKPOINT_ID", n(checkpoint), "DURATION_SEC", n("20"), "RESOURCE_DEMAND", n("1"));
        }

        Map<String, Object> capacity(String checkpoint, int start, int end, String units) {
            var row = scoped("CHECKPOINT_ID", n(checkpoint), "OPENS_AT", time(start), "CLOSES_AT", time(end),
                    "CAPACITY", n(units));
            row.put("CAL_REV", n("11"));
            return row;
        }

        Map<String, Object> window(String offering, String kind, int start, int end) {
            var row = scoped("OFFERING_ID", n(offering), "WINDOW_KIND", kind, "OPENS_AT", time(start), "CLOSES_AT", time(end));
            row.put("CAL_REV", n("11"));
            return row;
        }

        Map<String, Object> edge(String from, String to, int min, int max) {
            return row("RULESET_ID", n(RULESET), "RECORD_KIND", "EDGE", "FROM_LOCATION_ID", n(from),
                    "TO_LOCATION_ID", n(to), "MOBILITY_PROFILE", "WALK", "MIN_SEC", n(String.valueOf(min)),
                    "MAX_SEC", n(String.valueOf(max)));
        }

        Map<String, Object> attempt(String id, String task, String exam, String offering, String status) {
            return scoped("EXECUTION_ID", n(id), "TASK_ID", n(task), "VISIT_ID", n("42"), "ATTEMPT_NO", n("1"),
                    "STATUS", status, "EXAM_DEF_ID", n(exam), "OFFERING_ID", n(offering), "STARTED_AT",
                    id.equals(ATTEMPT) ? time(20) : time(25), "ENDED_AT", null, "SOURCE_KIND", "LIVE",
                    "ROW_VERSION", n("7"));
        }

        Map<String, Object> event(String id, String attempt, String task, String kind, String occurred, String recorded) {
            return scoped("EVENT_ID", n(id), "EXECUTION_ID", n(attempt), "BOUND_EXECUTION_ID", n(attempt),
                    "TASK_ID", n(task), "VISIT_ID", n("42"), "EVENT_TYPE", kind, "OCCURRED_AT", occurred,
                    "RECORDED_AT", recorded, "SOURCE_KIND", "V2", "PAYLOAD_HASH", "a".repeat(64));
        }
    }

    private static Map<String, Object> scoped(Object... values) {
        var row = row(values);
        row.put("SESSION_ID", n(SESSION));
        row.put("RULESET_ID", n(RULESET));
        return row;
    }

    private static Map<String, Object> row(Object... values) {
        var row = new LinkedHashMap<String, Object>();
        for (int i = 0; i < values.length; i += 2) row.put((String) values[i], values[i + 1]);
        return row;
    }

    private static BigDecimal n(String value) { return new BigDecimal(value); }

    private static String time(int second) {
        return EPOCH.plusSeconds(second).format(DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx"));
    }
}
