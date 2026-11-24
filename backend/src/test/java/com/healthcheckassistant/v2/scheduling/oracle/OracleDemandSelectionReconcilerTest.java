package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.registration.DemandSource;
import com.healthcheckassistant.v2.registration.VisitRegistrationRequest.ExamRequirement;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Coverage;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Scope;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.Decision;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.EntryRef;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.Request;
import com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Facts;
import com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation;
import com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Version;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit coverage for the production demand/selection reconciler. All data is synthetic; the trusted ports are
 * in-memory test doubles and do not stand in for a formal authority.
 */
class OracleDemandSelectionReconcilerTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION = "9007199254740993";
    private static final String RULESET = "5";
    private static final String CATALOG_HASH = "b".repeat(64);
    private static final String MANIFEST = "synthetic-reconcile";
    private static final Instant NOW = Instant.parse("2026-11-21T00:00:40Z");

    @Test void reconcilesTwoVisitsInVisitThenChecklistOrderAndCommitsTheExactChoices() {
        var f = new Fixture();
        var result = f.reconciler().reconcile(f.facts(), f.request());

        assertEquals("4", result.demandRevision());
        assertEquals(f.expectedDigest(), result.digest());
        assertEquals(List.of("101", "102", "201"), List.copyOf(result.selection().keySet()));
        assertEquals("SELECTED", result.selection().get("101"));
        assertEquals("NOT_SELECTED", result.selection().get("102"));
        assertEquals(3, result.requirementCount());
        assertEquals(2, f.catalogReads);
        assertEquals(List.of("demand:" + MANIFEST + "/r4/entry-0001", "demand:" + MANIFEST + "/r4/entry-0002"),
                f.references);
        assertFalse(result.toString().contains("SYN-PATIENT"));
    }

    @Test void deniesAPatientOutsideTheGrantBeforeAnySourceRead() {
        var f = new Fixture();
        f.aliases.remove("SYN-PATIENT-B");
        reject(f, "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
        assertEquals(0, f.catalogReads);
        assertEquals(0, f.selectionReads);
    }

    @Test void deniesPinnedEvidenceForAnotherSessionBeforeAnySourceRead() {
        var f = new Fixture();
        f.pinnedScope = new Scope("9007199254740994", RULESET, "SYN-SCOPE");
        reject(f, "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        assertEquals(0, f.catalogReads);
    }

    @Test void refusesUnrequestedVisitsAndRequestedPatientsWithoutAVisit() {
        var f = new Fixture();
        f.entries.remove("SYN-PATIENT-B");
        reject(f, "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");

        var g = new Fixture();
        g.visits.remove(1);
        reject(g, "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        assertEquals(0, f.catalogReads + g.catalogReads);
    }

    @ParameterizedTest
    @CsvSource({
            "SOURCE_NOT_APPROVED, DATA_INCOMPLETE, DEMAND_UNAPPROVED",
            "SOURCE_REVOKED, STALE_SNAPSHOT, SOURCE_EVIDENCE_INACTIVE",
            "SOURCE_SUPERSEDED, STALE_SNAPSHOT, SOURCE_VERSION_CHANGED",
            "SOURCE_GENERATION_CHANGED, STALE_SNAPSHOT, SOURCE_VERSION_CHANGED",
            "SOURCE_EVIDENCE_CHANGED, STALE_SNAPSHOT, SOURCE_VERSION_CHANGED",
            "HASH_MISMATCH, STALE_SNAPSHOT, SOURCE_CONTENT_CHANGED",
            "SOURCE_EVIDENCE_MISMATCH, STALE_SNAPSHOT, SOURCE_CONTENT_CHANGED",
            "SOURCE_CONTEXT_MISMATCH, ACCESS_DENIED, SOURCE_SCOPE_MISMATCH",
            "DEMAND_SOURCE_MISMATCH, ACCESS_DENIED, SOURCE_SCOPE_MISMATCH",
            "PATIENT_NOT_FOUND, DATA_INCOMPLETE, SOURCE_EVIDENCE_MISSING",
            "DEMAND_SOURCE_UNAVAILABLE, DATA_INCOMPLETE, SOURCE_EVIDENCE_MISSING",
            "TARGET_CONTEXT_UNVERIFIED, DATA_INCOMPLETE, SOURCE_EVIDENCE_MISSING"})
    void mapsExistingCatalogDenialsOntoStageSixDiagnostics(String sourceCode, String status, String code) {
        var f = new Fixture();
        f.denial = sourceCode;
        reject(f, status, code);
        assertEquals(1, f.catalogReads);
        assertEquals(0, f.selectionReads);
    }

    @Test void plainDemandSourceWithoutAnApprovedHashStaysFailClosed() {
        var f = new Fixture();
        DemandSource plain = query -> Optional.of(f.snapshot(query, f.checklists.get(query.patientId())));
        var reconciler = new OracleDemandSelectionReconciler(plain, f::decisions);
        var failure = assertThrows(SchedulerContractException.class, () -> reconciler.reconcile(f.facts(), f.request()));
        assertEquals("DATA_INCOMPLETE", failure.status());
        assertEquals("SOURCE_EVIDENCE_MISSING", failure.code());
        assertEquals("demands", failure.path());
    }

    @Test void rejectsSourceRevisionScopeOrRulesetDriftAgainstThePin() {
        var revision = new Fixture();
        revision.snapshotRevision = "5";
        reject(revision, "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");

        var ruleset = new Fixture();
        ruleset.snapshotRulesetRowVersion = "4";
        reject(ruleset, "STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED");

        var unconfirmed = new Fixture();
        unconfirmed.confirmed = false;
        reject(unconfirmed, "DATA_INCOMPLETE", "DEMAND_UNAPPROVED");

        var otherCatalog = new Fixture();
        otherCatalog.hashFor.put("SYN-PATIENT-B", "c".repeat(64));
        reject(otherCatalog, "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
    }

    @Test void rejectsTaskRowsThatDoNotMatchTheApprovedChecklist() {
        var variant = new Fixture();
        variant.tasks.get(0).put("VARIANT_CODE", "ABDOMEN");
        reject(variant, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

        var missing = new Fixture();
        missing.tasks.remove(1);
        reject(missing, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

        var duplicate = new Fixture();
        duplicate.tasks.add(new HashMap<>(duplicate.tasks.get(0)));
        reject(duplicate, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

        var orphan = new Fixture();
        orphan.tasks.add(orphan.task("999", "77", "8", "1", "GENERAL", "Y"));
        reject(orphan, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

        var secondOccurrence = new Fixture();
        secondOccurrence.visits.get(0).put("OCCURRENCE_NO", n("2"));
        reject(secondOccurrence, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
    }

    @Test void requiresAnExplicitDecisionForEveryOccurrenceIncludingOptionalOnes() {
        var undecided = new Fixture();
        undecided.decisions.get("SYN-SUBJECT-A").remove(1);
        reject(undecided, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");

        var unavailable = new Fixture();
        unavailable.decisions.remove("SYN-SUBJECT-B");
        reject(unavailable, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");

        var oldRevision = new Fixture();
        oldRevision.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), d.taskId(), d.decision(),
                d.evidenceRef(), "3"));
        reject(oldRevision, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");

        var blank = new Fixture();
        blank.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), d.taskId(), d.decision(), " ",
                d.revision()));
        reject(blank, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");

        var unknown = new Fixture();
        unknown.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), d.taskId(), "UNDECIDED",
                d.evidenceRef(), d.revision()));
        reject(unknown, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
    }

    @Test void rejectsNullDecisionEvenWithCurrentEvidence() {
        var f = new Fixture();
        f.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), d.taskId(), null,
                d.evidenceRef(), d.revision()));
        reject(f, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
    }

    @Test void rejectsExplicitDecisionWithoutAnEvidenceReference() {
        var f = new Fixture();
        f.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), d.taskId(), d.decision(),
                null, d.revision()));
        reject(f, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
    }

    @Test void acceptsAnExplicitOptionalSelectionWithPinnedEvidence() {
        var f = new Fixture();
        f.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), d.taskId(), "SELECTED",
                "SYN-SELECTED-A2", d.revision()));
        f.pinnedDigest = f.expectedDigest();

        var result = f.reconciler().reconcile(f.facts(), f.request());

        assertEquals(Map.of("101", "SELECTED", "102", "SELECTED", "201", "SELECTED"), result.selection());
        assertEquals(f.pinnedDigest, result.digest());
    }

    @Test void rejectsDecisionsThatContradictTheChecklistOrTasks() {
        var declinedRequired = new Fixture();
        declinedRequired.replaceDecision("SYN-SUBJECT-A", 0, d -> new Decision(d.requirement(), d.taskId(),
                "NOT_SELECTED", d.evidenceRef(), d.revision()));
        reject(declinedRequired, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

        var wrongTask = new Fixture();
        wrongTask.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), "201", d.decision(),
                d.evidenceRef(), d.revision()));
        reject(wrongTask, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

        var extra = new Fixture();
        extra.decisions.get("SYN-SUBJECT-A").add(new Decision(new ExamRequirement("SYN-Z", "1", "GENERAL", false,
                time(0), time(9)), "103", "SELECTED", "SYN-EXTRA", "4"));
        reject(extra, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
    }

    @Test void rejectsAChangedDecisionThatNoLongerMatchesThePinnedCommitment() {
        var f = new Fixture();
        f.replaceDecision("SYN-SUBJECT-A", 1, d -> new Decision(d.requirement(), d.taskId(), "SELECTED",
                "SYN-ALTERED", d.revision()));
        reject(f, "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
    }

    @Test void requiresTheCoverageCountToEqualTheReconciledChecklist() {
        var f = new Fixture();
        f.coverageCount = 2;
        reject(f, "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
    }

    @Test void requiresPinnedRevisionAndDigest() {
        var f = new Fixture();
        f.pinnedDigest = "not-a-digest";
        reject(f, "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        assertEquals(0, f.catalogReads);
    }

    private static void reject(Fixture f, String status, String code) {
        var failure = assertThrows(SchedulerContractException.class, () -> f.reconciler().reconcile(f.facts(), f.request()));
        assertEquals(status, failure.status(), () -> "code=" + failure.code());
        assertEquals(code, failure.code());
        assertEquals("demands", failure.path());
    }

    private static final class Fixture {
        final Map<String, String> aliases = new HashMap<>(Map.of("SYN-PATIENT-A", "SYN-SUBJECT-A",
                "SYN-PATIENT-B", "SYN-SUBJECT-B"));
        final Map<String, EntryRef> entries = new LinkedHashMap<>(Map.of(
                "SYN-PATIENT-A", new EntryRef(MANIFEST, 1), "SYN-PATIENT-B", new EntryRef(MANIFEST, 2)));
        final Map<String, List<ExamRequirement>> checklists = Map.of(
                "SYN-PATIENT-A", List.of(new ExamRequirement("SYN-A", "1", "GENERAL", true, time(2), time(60)),
                        new ExamRequirement("SYN-B", "1", "GENERAL", false, time(42), time(175))),
                "SYN-PATIENT-B", List.of(new ExamRequirement("SYN-A", "1", "GENERAL", true, time(2), time(90))));
        final List<Map<String, Object>> visits = new ArrayList<>();
        final List<Map<String, Object>> tasks = new ArrayList<>();
        final Map<String, List<Decision>> decisions = new HashMap<>();
        final Map<String, String> hashFor = new HashMap<>();
        final List<String> references = new ArrayList<>();
        Scope pinnedScope = new Scope(SESSION, RULESET, "SYN-SCOPE");
        String pinnedDigest;
        int coverageCount = 3;
        String denial;
        String snapshotRevision = "4";
        String snapshotRulesetRowVersion = "3";
        boolean confirmed = true;
        int catalogReads;
        int selectionReads;

        Fixture() {
            visits.add(visit("11", "SYN-SUBJECT-A"));
            visits.add(visit("12", "SYN-SUBJECT-B"));
            tasks.add(task("101", "11", "8", "1", "GENERAL", "Y", 2, 60));
            tasks.add(task("102", "11", "9", "1", "GENERAL", "N", 42, 175));
            tasks.add(task("201", "12", "8", "1", "GENERAL", "Y", 2, 90));
            var a = checklists.get("SYN-PATIENT-A");
            decisions.put("SYN-SUBJECT-A", new ArrayList<>(List.of(
                    new Decision(a.get(0), "101", "SELECTED", "SYN-REQUIRED-A1", "4"),
                    new Decision(a.get(1), "102", "NOT_SELECTED", "SYN-DECLINED-A2", "4"))));
            decisions.put("SYN-SUBJECT-B", new ArrayList<>(List.of(
                    new Decision(checklists.get("SYN-PATIENT-B").get(0), "201", "SELECTED", "SYN-REQUIRED-B1", "4"))));
            pinnedDigest = expectedDigest();
        }

        /** Independent recomputation of the documented commitment formula. */
        String expectedDigest() {
            var commitment = JSON.createObjectNode().put("catalogHash", CATALOG_HASH);
            var choices = new ArrayList<Map<String, String>>();
            for (String subject : List.of("SYN-SUBJECT-A", "SYN-SUBJECT-B")) {
                for (var d : decisions.get(subject)) {
                    var choice = new LinkedHashMap<String, String>();
                    choice.put("taskId", d.taskId());
                    choice.put("decision", d.decision());
                    choice.put("evidenceRef", d.evidenceRef());
                    choice.put("revision", d.revision());
                    choices.add(choice);
                }
            }
            commitment.set("choices", JSON.valueToTree(choices));
            return SchedulerContractHashes.hash(commitment);
        }

        void replaceDecision(String subject, int index, java.util.function.UnaryOperator<Decision> change) {
            var list = decisions.get(subject);
            list.set(index, change.apply(list.get(index)));
        }

        Optional<List<Decision>> decisions(String sessionId, String subjectRef, String revision) {
            selectionReads++;
            assertEquals(SESSION, sessionId);
            assertEquals("4", revision);
            return Optional.ofNullable(decisions.get(subjectRef)).map(List::copyOf);
        }

        DemandSource.Snapshot snapshot(DemandSource.Query query, List<ExamRequirement> checklist) {
            return new DemandSource.Snapshot(query.reference(), snapshotRevision, "d".repeat(64), query.sessionId(),
                    query.rulesetId(), query.versionCode(), snapshotRulesetRowVersion, query.patientId(), confirmed,
                    checklist);
        }

        OracleDemandSelectionReconciler reconciler() {
            DemandSource source = new DemandSource() {
                @Override public Optional<Snapshot> resolve(Query query) {
                    return fail("The reconciler must use check() to keep the source diagnostic");
                }

                @Override public Resolution check(Query query) {
                    catalogReads++;
                    references.add(query.reference());
                    assertEquals(SESSION, query.sessionId());
                    assertEquals(RULESET, query.rulesetId());
                    assertEquals("SYN-R3", query.versionCode());
                    if (denial != null) return new Resolution(null, denial, null);
                    return new Resolution(snapshot(query, checklists.get(query.patientId())), null,
                            hashFor.getOrDefault(query.patientId(), CATALOG_HASH));
                }
            };
            return new OracleDemandSelectionReconciler(source, this::decisions);
        }

        Request request() {
            var pinned = new SourceEvidence(new FormalSchedulingSource.Evidence("4",
                    FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, NOW.minusSeconds(5), NOW.plusSeconds(20)),
                    new Authority("SYN-DEMAND-AUTHORITY", "SYN-DEMAND-APPROVER"), true, pinnedScope, pinnedDigest,
                    Map.of("ruleset", "3"), new Coverage("SYN-COVER", "1", true, coverageCount),
                    new Lifecycle("SYN-DEMAND-REVOCATION", "4", null), "SYN-DEMAND-CATALOG", "SYN-DEMAND-APPROVAL");
            return new Request(aliases, entries, pinned);
        }

        Facts facts() {
            var rows = new EnumMap<Relation, List<Map<String, Object>>>(Relation.class);
            for (var relation : Relation.values()) rows.put(relation, List.of());
            rows.put(Relation.VISITS, visits);
            rows.put(Relation.TASKS, tasks);
            rows.put(Relation.EXAMS, List.of(row("RULESET_ID", n(RULESET), "EXAM_DEF_ID", n("8"), "EXAM_CODE", "SYN-A"),
                    row("RULESET_ID", n(RULESET), "EXAM_DEF_ID", n("9"), "EXAM_CODE", "SYN-B")));
            var session = row("SESSION_ID", n(SESSION), "RULESET_ID", n(RULESET), "VERSION_CODE", "SYN-R3");
            return new Facts(new Version(RULESET, "7", "9", "11", "13", "3"), session, rows);
        }

        Map<String, Object> visit(String id, String subject) {
            return row("VISIT_ID", n(id), "SESSION_ID", n(SESSION), "RULESET_ID", n(RULESET), "SUBJECT_REF", subject,
                    "OCCURRENCE_NO", n("1"));
        }

        Map<String, Object> task(String id, String visit, String exam, String occurrence, String variant, String required) {
            return task(id, visit, exam, occurrence, variant, required, 2, 60);
        }

        Map<String, Object> task(String id, String visit, String exam, String occurrence, String variant,
                                 String required, int earliest, int latest) {
            return row("TASK_ID", n(id), "VISIT_ID", n(visit), "SESSION_ID", n(SESSION), "RULESET_ID", n(RULESET),
                    "EXAM_DEF_ID", n(exam), "OCCURRENCE_NO", n(occurrence), "VARIANT_CODE", variant,
                    "REQUIRED", required, "EARLIEST_START_AT", time(earliest), "LATEST_END_AT", time(latest));
        }
    }

    private static Map<String, Object> row(Object... pairs) {
        var row = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) row.put((String) pairs[i], pairs[i + 1]);
        return row;
    }

    private static BigDecimal n(String value) { return new BigDecimal(value); }

    private static String time(int second) {
        return "2026-11-21T08:00:" + String.format("%02d", second % 60) + "." + String.format("%06d", second) + "+08:00";
    }
}
