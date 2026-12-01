package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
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
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.Estimate;
import com.healthcheckassistant.v2.visit.VisitReadScope;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage 06D-5D-2, threshold 6 (5D-3): the seven synthetic rows written by 5D-2 R2 in {@code HEALTH_CHECK_TEST} session
 * 904400501, read through the <b>production</b> path only: the approved Reader {@code HC_SCHED_TEST_RO}, the production
 * read-only transaction ({@link OracleSchedulingReadRepository#readOnlyTransaction}), the repository's execution read,
 * {@link OracleExecutionSnapshotService} with the 06D-6B demand gate, and {@link OracleExecutionProjection}.
 *
 * <p>Opt-in only: {@code -Dhc.execution-reader-it=R2-904400501}. READ ONLY: no write statement exists in this class; the
 * Reader has no write privilege (checked first). Every trusted input (grant, scope, demand checklist, selection,
 * execution estimate {@code EST-SYN-501-R1}) is a SYNTHETIC_TEST_ONLY test authority from
 * {@code v2_1_synthetic_source_spec_for_review.md}; none stands in for a formal source. Time is a fixed synthetic clock
 * (2035-01-15, +08:00), never the system clock.</p>
 *
 * <p>Scope: patient SYN02F4C-P01 (visit 904400601, tasks 904400701 / 904400702) of session 904400501 only.</p>
 */
@EnabledIfSystemProperty(named = "hc.execution-reader-it", matches = "R2-904400501")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OracleExecutionReaderOracleIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String SESSION = "904400501";
    static final String RULESET = "904400101";
    static final String PATIENT = "SYN02F4C-P01";
    static final String ALIAS = "synthetic-subject-1";
    static final String VISIT = "904400601";
    static final String BASE_TASK = "904400701";
    static final String FOLLOW_TASK = "904400702";
    static final String DONE = "904450101";
    static final String LIVE = "904450102";
    static final String READER = "HC_SCHED_TEST_RO";
    /** 904400501 after 5D-2 R2: session row 8, STATE_REV 10, calendar 2 (row 2), ruleset row 3. */
    static final OracleSchedulingReadRepository.Version VERSION =
            new OracleSchedulingReadRepository.Version(RULESET, "8", "10", "2", "2", "3");
    static final Scope SCOPE = new Scope(SESSION, RULESET, "SYN-SCOPE-501");
    static final String PRINCIPAL = "SYN-READER-501";
    static final String CATALOG_HASH = "c".repeat(64);
    static final Map<String, Authority> AUTHORITIES = Map.of(
            "scope", new Authority("SYN-SCOPE-AUTHORITY", "SYN-ISSUER"),
            "demands", new Authority("SYN-DEMAND-AUTHORITY", "SYN-APPROVER"),
            "executions", new Authority("SYN-EXECUTION-AUTHORITY", "SYN-OPERATIONS"));
    /** Synthetic clock and EST-SYN-501-R1 (observed 08:22, expected end 08:30, valid until 08:24, half-open). */
    static final Instant CAPTURE = at("08:22:00");
    static final Instant LAST_VALID = at("08:23:59");
    static final Instant ESTIMATE_END = at("08:24:00");
    static final Estimate ESTIMATE = new Estimate(LIVE, "904400313", text("08:22:00"), text("08:30:00"), ESTIMATE_END,
            "SYN-SITE-ESTIMATE:EST-SYN-501-R1", "SYNTHETIC_FIXED");
    static final List<ExamRequirement> CHECKLIST = List.of(
            new ExamRequirement("SYN-BASE", "1", "GENERAL", true, null, null),
            new ExamRequirement("SYN-FOLLOW", "1", "GENERAL", true, text("08:17:00"), text("09:45:00")));
    static final List<Decision> DECISIONS = List.of(
            new Decision(CHECKLIST.get(0), BASE_TASK, "SELECTED", "SYN-SELECTION-701", "1"),
            new Decision(CHECKLIST.get(1), FOLLOW_TASK, "SELECTED", "SYN-SELECTION-702", "1"));

    private final UsernamePasswordAuthenticationToken principal = UsernamePasswordAuthenticationToken.authenticated(
            PRINCIPAL, null, List.of(new SimpleGrantedAuthority("ROLE_V2_READ")));
    private DataSource dataSource;
    private OracleSchedulingReadRepository repository;
    private String fingerprintBefore;
    private String executionDigest;
    private String demandDigest;
    private boolean passed;

    // ------------------------------------------------------------------ 1, 2: database, schema, Reader, read-only

    @Test @Order(1)
    void readerSessionIsTheApprovedReadOnlyAccountOnTheTestDatabase() {
        dataSource = OracleSchedulingLiveIT.readerDataSource(new StandardEnvironment());
        var jdbc = new NamedParameterJdbcTemplate(dataSource).getJdbcOperations();
        OracleSchedulingReadRepository.readOnlyTransaction(dataSource).executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly(), "read-only transaction");
            OracleSchedulingLiveIT.verifySession(jdbc);
            assertEquals("1755570891", jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','CON_DBID') FROM DUAL", String.class));
            assertEquals(List.of("CREATE SESSION"), jdbc.queryForList("SELECT PRIVILEGE FROM SESSION_PRIVS", String.class));
            assertTrue(jdbc.queryForList("SELECT ROLE FROM SESSION_ROLES", String.class).isEmpty());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ALL_COL_PRIVS_RECD WHERE OWNER IN ('HEALTH_CHECK','HEALTH_CHECK_TEST')", Integer.class));
            // 14 tables and the two execution Views, READ only, not grantable; nothing on HEALTH_CHECK.
            var grants = jdbc.queryForList("""
                    SELECT TABLE_SCHEMA || '.' || TABLE_NAME || ':' || PRIVILEGE || ':' || GRANTABLE FROM ALL_TAB_PRIVS
                    WHERE TABLE_SCHEMA IN ('HEALTH_CHECK','HEALTH_CHECK_TEST') AND GRANTEE = USER ORDER BY 1""", String.class);
            assertEquals(16, grants.size(), grants::toString);
            assertTrue(grants.stream().allMatch(g -> g.startsWith("HEALTH_CHECK_TEST.") && g.endsWith(":READ:NO")), grants::toString);
            assertTrue(grants.contains("HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO:READ:NO"));
            assertTrue(grants.contains("HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO:READ:NO"));
            fingerprintBefore = fingerprint(jdbc);
            status.setRollbackOnly();
        });
        System.out.println("PASS: Reader " + READER + ", DBID 1755570891, read-only transaction, 16 READ grants only");
        System.out.println("FINGERPRINT_BEFORE|" + fingerprintBefore);
        repository = new OracleSchedulingReadRepository(dataSource, OracleSchedulingSchema.HEALTH_CHECK_TEST);
        passed = true;
    }

    // ------------------------------------------------------------------ 3, 5, 6: production execution read, P01 only

    @Test @Order(2)
    void productionReaderReturnsTheTwoAttemptsAndThreeBoundEventsOf904400501() {
        assertTrue(passed);
        passed = false;
        var read = repository.readExecution(SESSION, VERSION, Map.of(PATIENT, ALIAS));
        var facts = read.base().facts().orElseThrow(() -> new AssertionError("no facts: " + read.base().issues()));
        assertEquals(VERSION, facts.version());
        var visits = facts.rows().get(OracleSchedulingReadRepository.Relation.VISITS);
        assertEquals(1, visits.size());
        assertEquals(VISIT, OracleSchedulingReadRepository.number(visits.get(0), "VISIT_ID"));
        assertEquals(ALIAS, visits.get(0).get("SUBJECT_REF"));
        assertFalse(visits.get(0).containsKey("PATIENT_ID"), "patient identifier must be masked");
        var tasks = facts.rows().get(OracleSchedulingReadRepository.Relation.TASKS);
        assertEquals(List.of(BASE_TASK, FOLLOW_TASK), tasks.stream().map(t -> OracleSchedulingReadRepository.number(t, "TASK_ID")).sorted().toList());
        for (var t : tasks) {
            String id = OracleSchedulingReadRepository.number(t, "TASK_ID");
            assertEquals(BASE_TASK.equals(id) ? "COMPLETED" : "IN_PROGRESS", t.get("STATUS"));
            assertEquals(BASE_TASK.equals(id) ? "3" : "1", OracleSchedulingReadRepository.number(t, "ROW_VERSION"));
        }

        var attempts = read.attempts().stream().sorted((a, b) -> a.id().compareTo(b.id())).toList();
        assertEquals(2, attempts.size());
        var done = attempts.get(0);
        assertEquals(List.of(DONE, BASE_TASK, VISIT, "904400301", "1", "904400311", "1", "COMPLETED", "LIVE", "2"),
                List.of(done.id(), done.taskId(), done.visitId(), done.examId(), done.occurrence(), done.offeringId(),
                        done.attemptNo(), done.status(), done.sourceKind(), done.rowVersion()));
        assertEquals(text("08:11:00"), done.startedAt());
        assertEquals(text("08:16:00"), done.endedAt());
        assertNull(done.queuedAt());
        var live = attempts.get(1);
        assertEquals(List.of(LIVE, FOLLOW_TASK, VISIT, "904400302", "1", "904400313", "1", "IN_PROGRESS", "LIVE", "1"),
                List.of(live.id(), live.taskId(), live.visitId(), live.examId(), live.occurrence(), live.offeringId(),
                        live.attemptNo(), live.status(), live.sourceKind(), live.rowVersion()));
        assertEquals(text("08:20:00"), live.startedAt());
        assertNull(live.endedAt());

        var events = read.events().stream().sorted((a, b) -> a.id().compareTo(b.id())).toList();
        assertEquals(3, events.size());
        assertEvent(events.get(0), "904450201", BASE_TASK, DONE, "TASK_COMPLETED", "08:16:00");
        assertEvent(events.get(1), "904450202", BASE_TASK, DONE, "STARTED", "08:11:00");
        assertEvent(events.get(2), "904450203", FOLLOW_TASK, LIVE, "STARTED", "08:20:00");

        // The synthetic execution authority commits to exactly this content (06D-5B contract).
        executionDigest = OracleExecutionProjection.digest(read, Map.of(LIVE, ESTIMATE), Map.of());
        demandDigest = commitment();
        System.out.println("PASS: JDBC_READER attempts=2 events=3 tasks=2 version=" + VERSION.sessionRowVersion() + "/" + VERSION.stateRev());
        passed = true;
    }

    // ------------------------------------------------------------------ 7, 8, 9: gated service, ACTUAL [1200,1800)

    @Test @Order(3)
    void gatedServiceProjectsActual1200To1800WhileTheEstimateIsValid() {
        assertTrue(passed);
        passed = false;
        for (var now : List.of(CAPTURE, LAST_VALID)) {
            var projection = service(now, now.minusSeconds(60), ESTIMATE_END).read(principal, SESSION, Mode.SYNTHETIC);
            assertTrue(projection.demandsReconciled());
            var result = projection.applyTo(draft(now));
            var fixed = result.at("/payload/facts/fixedOccupancies");
            assertEquals(1, fixed.size(), fixed::toString);
            var slot = fixed.get(0);
            assertEquals(List.of(FOLLOW_TASK, "904400313", "ACTUAL"),
                    List.of(slot.path("taskId").textValue(), slot.path("offeringId").textValue(), slot.path("lockKind").textValue()));
            assertEquals(1200, slot.path("startSec").intValue());
            assertEquals(1800, slot.path("endSec").intValue());
            var history = result.at("/payload/facts/observations/tasks");
            assertEquals(2, history.size());
            var base = history.get(0).path("taskId").textValue().equals(BASE_TASK) ? history.get(0) : history.get(1);
            var follow = base == history.get(0) ? history.get(1) : history.get(0);
            assertEquals(List.of(660, 960, 960), List.of(base.path("actualStartSec").intValue(), base.path("actualEndSec").intValue(),
                    base.path("observedAtSec").intValue()));
            assertEquals(List.of(1200, 1800, 1320), List.of(follow.path("actualStartSec").intValue(),
                    follow.path("expectedEndSec").intValue(), follow.path("observedAtSec").intValue()));
            assertTrue(follow.path("actualEndSec").isNull());
            assertFalse(result.toString().contains(PATIENT), "patient identifier must not reach the draft");
            System.out.println("PASS: clock " + now + " ACTUAL|" + FOLLOW_TASK + "|904400313|[1200,1800)");
        }
        passed = true;
    }

    @Test @Order(4)
    void anExpiredEstimateIsRefusedByTheExistingContract() {
        assertTrue(passed);
        passed = false;
        // Same estimate; the execution proof is reissued so only the estimate's own validity decides (08:24 is excluded).
        var failure = assertThrows(SchedulerContractException.class, () -> service(ESTIMATE_END, ESTIMATE_END.minusSeconds(60),
                ESTIMATE_END.plusSeconds(120)).read(principal, SESSION, Mode.SYNTHETIC));
        assertEquals("STALE_SNAPSHOT", failure.status());
        assertEquals("EXECUTION_ESTIMATE_INACTIVE", failure.code());
        var formal = assertThrows(SchedulerContractException.class,
                () -> service(CAPTURE, CAPTURE.minusSeconds(60), ESTIMATE_END).read(principal, SESSION, Mode.FORMAL));
        assertEquals("ACCESS_DENIED", formal.status());
        System.out.println("PASS: clock " + ESTIMATE_END + " STALE_SNAPSHOT/EXECUTION_ESTIMATE_INACTIVE; FORMAL mode ACCESS_DENIED");
        passed = true;
    }

    /** The complete Stage 05 draft projection on the same gated read. The outcome is recorded, never assumed. */
    @Test @Order(5)
    void completeStage05DraftProjectionOutcomeIsRecorded() {
        assertTrue(passed);
        passed = false;
        var projection = service(CAPTURE, CAPTURE.minusSeconds(60), ESTIMATE_END).read(principal, SESSION, Mode.SYNTHETIC);
        try {
            var draft = OracleStage05DraftProjection.project(projection, supplement());
            var fixed = draft.at("/payload/facts/fixedOccupancies");
            assertEquals(1, fixed.size());
            assertEquals(1200, fixed.get(0).path("startSec").intValue());
            assertEquals(1800, fixed.get(0).path("endSec").intValue());
            System.out.println("STAGE05_FULL_DRAFT|PASS|ACTUAL|" + FOLLOW_TASK + "|[1200,1800)");
        } catch (SchedulerContractException refused) {
            // A data or policy refusal from the 02F4C facts, not a template or authorization problem.
            assertTrue(Set.of("DATA_INCOMPLETE", "POLICY_UNRESOLVED").contains(refused.status()), refused::toString);
            assertNotEquals("SNAPSHOT_EVIDENCE_MISSING", refused.code());
            System.out.println("STAGE05_FULL_DRAFT|REFUSED|" + refused.status() + "|" + refused.code() + "|" + refused.path());
        }
        passed = true;
    }

    // ------------------------------------------------------------------ 10: nothing changed

    @Test @Order(6)
    void oracleRowsAreUnchanged() {
        assertTrue(passed);
        var jdbc = new NamedParameterJdbcTemplate(dataSource).getJdbcOperations();
        String after = OracleSchedulingReadRepository.readOnlyTransaction(dataSource).execute(status -> {
            status.setRollbackOnly();
            return fingerprint(jdbc);
        });
        System.out.println("FINGERPRINT_AFTER|" + after);
        assertEquals(fingerprintBefore, after);
        System.out.println("PASS: Reader-visible 904400501 rows unchanged");
    }

    // ------------------------------------------------------------------ synthetic test authority (SYNTHETIC_TEST_ONLY)

    private OracleExecutionSnapshotService service(Instant now, Instant proofFrom, Instant proofUntil) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        return new OracleExecutionSnapshotService(repository,
                caller -> caller == principal ? Optional.of(new VisitReadScope(PRINCIPAL, Map.of(SESSION, Set.of(PATIENT)))) : Optional.empty(),
                (caller, purpose, sessionId) -> {
                    assertSame(principal, caller);
                    assertEquals(SESSION, sessionId);
                    var grant = new Grant(SCOPE, PRINCIPAL, "1", true, proofFrom, now.plusSeconds(480));
                    var proofs = new LinkedHashMap<String, SourceEvidence>();
                    proofs.put("scope", proof("scope", "a".repeat(64), 1, Map.of(), proofFrom, proofUntil));
                    proofs.put("demands", proof("demands", demandDigest, CHECKLIST.size(), Map.of("ruleset", "3"), proofFrom, proofUntil));
                    proofs.put("executions", proof("executions", executionDigest, 2, Map.of("demands", "1"), proofFrom, proofUntil));
                    return Optional.of(new OracleExecutionSnapshotService.ReadEvidence(new Manifest(grant, null, null, proofs),
                            VERSION, Map.of(PATIENT, ALIAS), Map.of(LIVE, ESTIMATE), Map.of()));
                },
                clock, AUTHORITIES, new DemandVerification(reconciler(),
                (caller, purpose, sessionId) -> Optional.of(Map.of(PATIENT, new EntryRef("SUPP-SYN-501", 1)))));
    }

    private static SourceEvidence proof(String kind, String digest, int count, Map<String, String> deps, Instant from, Instant until) {
        return new SourceEvidence(new FormalSchedulingSource.Evidence("1", FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, from, until),
                AUTHORITIES.get(kind), true, SCOPE, digest, deps, new Coverage("SYN-COVER-501", "1", true, count),
                new Lifecycle("SYN-LIFECYCLE-" + kind, "1", null), "SYN-" + kind, "SYN-APPROVAL-501");
    }

    private static OracleDemandSelectionReconciler reconciler() {
        DemandSource catalog = new DemandSource() {
            @Override public Optional<Snapshot> resolve(Query query) { return fail("the gate uses check()"); }

            @Override public Resolution check(Query query) {
                assertEquals("demand:SUPP-SYN-501/r1/entry-0001", query.reference());
                assertEquals(PATIENT, query.patientId());
                return new Resolution(new Snapshot(query.reference(), "1", "d".repeat(64), SESSION, RULESET,
                        query.versionCode(), "3", PATIENT, true, CHECKLIST), null, CATALOG_HASH);
            }
        };
        return new OracleDemandSelectionReconciler(catalog, (sessionId, subject, revision) -> {
            assertEquals(ALIAS, subject);
            return Optional.of(DECISIONS);
        });
    }

    private static String commitment() {
        var root = JSON.createObjectNode().put("catalogHash", CATALOG_HASH);
        var choices = root.putArray("choices");
        for (var d : DECISIONS) {
            choices.addObject().put("taskId", d.taskId()).put("decision", d.decision())
                    .put("evidenceRef", d.evidenceRef()).put("revision", d.revision());
        }
        return SchedulerContractHashes.hash(root);
    }

    /** Minimal synthetic Stage 05 envelope carrying exactly the fields applyTo verifies (as the 06D-6B tests). */
    private ObjectNode draft(Instant capture) {
        var root = JSON.createObjectNode();
        var payload = root.putObject("payload");
        payload.putObject("baseline").put("baselineKind", "SYNTHETIC_REFERENCE").put("sessionId", SESSION);
        var facts = payload.putObject("facts").put("dataClass", "SYNTHETIC").put("sessionId", SESSION)
                .put("rulesetRevision", VERSION.rulesetRowVersion()).put("calendarRevision", VERSION.calendarRev())
                .put("capturedAt", OffsetDateTime.ofInstant(capture, ZoneOffset.ofHours(8))
                        .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx")));
        facts.putObject("time").put("epochAt", text("08:00:00")).put("timezoneRegion", "Asia/Taipei").put("horizonSec", 7200);
        facts.putObject("revisionVector").put("scope", "1").put("executions", "1").put("demands", "1");
        var sources = facts.putArray("sources");
        sources.addObject().put("kind", "executions").put("revision", "1").put("contentHash", executionDigest)
                .put("sourceRef", "SYN-executions").put("revocationRef", "SYN-LIFECYCLE-executions")
                .put("sessionId", SESSION).put("complete", true);
        sources.addObject().put("kind", "demands").put("revision", "1").put("contentHash", demandDigest)
                .put("sourceRef", "SYN-demands").put("revocationRef", "SYN-LIFECYCLE-demands")
                .put("sessionId", SESSION).put("complete", true);
        facts.putArray("visits").addObject().put("visitId", VISIT).put("subjectRef", ALIAS);
        var tasks = facts.putArray("tasks");
        tasks.addObject().put("taskId", BASE_TASK).put("visitId", VISIT).put("examDefId", "904400301")
                .put("occurrenceNo", 1).put("status", "COMPLETED").put("selectionDecision", "SELECTED");
        tasks.addObject().put("taskId", FOLLOW_TASK).put("visitId", VISIT).put("examDefId", "904400302")
                .put("occurrenceNo", 1).put("status", "IN_PROGRESS").put("selectionDecision", "SELECTED");
        facts.putObject("observations").putArray("visits");
        facts.putArray("fixedOccupancies");
        return root;
    }

    /** SYNTHETIC_TEST_ONLY Supplement SUPP-SYN-501-R1 / BASELINE-SYN-501-R1 for P01 (spec sections 2 and 3). */
    private static OracleStage05DraftProjection.Supplement supplement() {
        var template = JSON.createObjectNode();
        var payload = template.putObject("payload");
        payload.putObject("baseline").put("baselineKind", "SYNTHETIC_REFERENCE").put("runId", "SYN-501-BASE-1");
        var facts = payload.putObject("facts").put("dataClass", "SYNTHETIC");
        facts.putObject("revisionVector");
        facts.putArray("sources");
        payload.putObject("objectivePolicy");
        ArrayNode baseline = JSON.createArrayNode();
        baseline.addObject().put("taskId", BASE_TASK).put("offeringId", "904400311").put("startSec", 660).put("endSec", 960);
        baseline.addObject().put("taskId", FOLLOW_TASK).put("offeringId", "904400313").put("startSec", 1200).put("endSec", 1800);
        OracleStage05DraftProjection.RuleExpansion rules = (rows, tasks) -> {
            var constraints = JSON.createArrayNode();
            constraints.addObject().put("fromTaskId", BASE_TASK).put("toTaskId", FOLLOW_TASK).put("fromAnchor", "END")
                    .put("toAnchor", "START").put("minLagSec", 60).put("strength", "HARD");
            return constraints;
        };
        return new OracleStage05DraftProjection.Supplement(template, rules, (visit, observed) -> observed, baseline,
                Map.of(VISIT, 7200));
    }

    private static void assertEvent(OracleSchedulingReadRepository.ExecutionEvent event, String id, String task,
                                    String attempt, String type, String time) {
        assertEquals(List.of(id, task, attempt, type, "V2"),
                List.of(event.id(), event.taskId(), event.attemptId(), event.type(), event.sourceKind()));
        assertEquals(text(time), event.occurredAt());
        assertEquals(text(time), event.recordedAt());
        assertTrue(event.payloadHash() != null && event.payloadHash().matches("[0-9A-F]{64}"));
    }

    /** Reader-visible state of 904400501 (session header, P01 tasks, both Views), compared before and after. */
    private static String fingerprint(JdbcOperations jdbc) {
        var parts = new java.util.ArrayList<String>();
        parts.addAll(jdbc.queryForList("""
                SELECT SESSION_ID || '|' || STATUS || '|' || ROW_VERSION || '|' || STATE_REV || '|' || ACTIVE_CAL_REV || '|'
                       || TO_CHAR(UPDATED_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM')
                FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 904400501""", String.class));
        parts.addAll(jdbc.queryForList("""
                SELECT TASK_ID || '|' || STATUS || '|' || ROW_VERSION || '|' || TO_CHAR(COMPLETED_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM')
                FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM WHERE SESSION_ID = 904400501 ORDER BY TASK_ID""", String.class));
        parts.addAll(jdbc.queryForList("""
                SELECT EXECUTION_ID || '|' || STATUS || '|' || ROW_VERSION || '|' || TO_CHAR(STARTED_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM')
                       || '|' || TO_CHAR(ENDED_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM')
                FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO WHERE SESSION_ID = 904400501 ORDER BY EXECUTION_ID""", String.class));
        parts.addAll(jdbc.queryForList("""
                SELECT EVENT_ID || '|' || EXECUTION_ID || '|' || EVENT_TYPE || '|' || PAYLOAD_HASH
                FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO WHERE SESSION_ID = 904400501 ORDER BY EVENT_ID""", String.class));
        return SchedulerContractHashes.hash(JSON.valueToTree(parts)) + "|rows=" + parts.size();
    }

    private static Instant at(String hhmmss) { return OffsetDateTime.parse("2035-01-15T" + hhmmss + "+08:00").toInstant(); }

    private static String text(String hhmmss) { return "2035-01-15T" + hhmmss + ".000000+08:00"; }
}
