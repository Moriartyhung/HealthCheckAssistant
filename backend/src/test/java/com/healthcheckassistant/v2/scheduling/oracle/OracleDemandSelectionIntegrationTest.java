package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.registration.CatalogDemandSource;
import com.healthcheckassistant.v2.registration.DemandCatalogAccess;
import com.healthcheckassistant.v2.registration.DemandImportHashes;
import com.healthcheckassistant.v2.registration.DemandImportModel.Catalog;
import com.healthcheckassistant.v2.registration.DemandImportModel.Entry;
import com.healthcheckassistant.v2.registration.DemandImportModel.Evidence;
import com.healthcheckassistant.v2.registration.DemandImportModel.Manifest;
import com.healthcheckassistant.v2.registration.DemandSource;
import com.healthcheckassistant.v2.registration.RegistrationContext;
import com.healthcheckassistant.v2.registration.RegistrationPolicy;
import com.healthcheckassistant.v2.registration.VisitRegistrationRequest.ExamRequirement;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource.Approval;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Coverage;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Scope;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.healthcheckassistant.v2.scheduling.oracle.OfflineOracleSnapshotIntegrationTest.*;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionTest.*;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.EXAMS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.TASKS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.VISITS;
import static org.junit.jupiter.api.Assertions.*;

class OracleDemandSelectionIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BATCH = "synthetic-task-demands";
    private static final String WIRE_SOURCE_REF = "SYN-DEMAND-CATALOG";
    private static final String REVOCATION_REF = "SYN-DEMAND-REVOCATION";
    private static final String SYNTHETIC_RAW_HASH = "a".repeat(64);
    private static final SolverAdapter NO_TRANSPORT = (bytes, budget) -> fail("Rejected demand reached Solver");

    @ParameterizedTest
    @ValueSource(strings = {"GENERAL", "ABDOMEN"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void schedulesExactlyThePendingSelectedOccurrence(String variant) throws IOException {
        var fixture = new DemandFixture(variant);
        var adapter = python();
        var result = fixture.sample.integrate((bytes, budget) -> {
            var request = JSON.readTree(bytes);
            var tasks = request.at("/payload/facts/tasks");
            assertEquals(fixture.digest, demandRow(request.at("/payload/facts")).path("contentHash").textValue());
            assertEquals(3, tasks.size());
            assertTask(tasks.get(0), FIRST, "8", 1, "GENERAL", true, "SELECTED");
            assertTask(tasks.get(1), SECOND, "9", 1, variant, false, "SELECTED");
            assertTask(tasks.get(2), REPEATED, "9", 2, "GENERAL", false, "NOT_SELECTED");
            assertFalse(new String(bytes, StandardCharsets.UTF_8).contains(PRIVATE_ID));
            var reply = adapter.solve(bytes, budget);
            var response = JSON.readTree(reply);
            assertEquals("CANDIDATE_READY", response.path("outcome").textValue());
            var assignments = response.path("assignments");
            assertEquals(1, assignments.size());
            assertEquals(SECOND, assignments.get(0).path("taskId").textValue());
            assertEquals(1, assignments.get(0).path("occurrenceNo").intValue());
            return reply;
        });

        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("SYNTHETIC", result.dataClass());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertNotNull(result.receipt());
        assertEquals(2, fixture.catalogReads, "Both CatalogDemandSource registry reads must occur");
    }

    @Test void rejectsMissingApprovalAndCoverageSeparately() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.sample.replaceProof("demands", "1", Approval.UNAPPROVED, CAPTURE.plusSeconds(20));
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "SOURCE_UNAPPROVED");
        fixture.sample.replaceProof("demands", "1", Approval.SYNTHETIC_TEST_ONLY, CAPTURE.plusSeconds(20));
        fixture.sample.evidence.put("demands", fixture.evidence(SCOPE, null));
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        fixture.sample.evidence.remove("demands");
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        assertEquals(0, fixture.catalogReads);
    }

    @Test void rejectsCatalogWithoutRegistryApproval() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.registry = new DemandCatalogAccess.View(fixture.registry.catalog(), DemandCatalogAccess.Status.VALIDATED,
                "1", fixture.registry.approvedCatalogHash());
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "DEMAND_UNAPPROVED");
        assertEquals(1, fixture.catalogReads);
    }

    @Test void rejectsUndecidedOptionalOccurrenceDespiteRequiredN() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.choices.remove(fixture.requirements.get(2));
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
        assertEquals(2, fixture.catalogReads);
    }

    @Test void rejectsRevokedDecisionWhileReadingAndOnRetry() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.sample.afterProjection = () -> fixture.revokeSelection(SECOND);

        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        assertEquals(2, fixture.catalogReads);
        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        assertEquals(2, fixture.catalogReads, "Revoked decision must stop the retry before reading the catalog");
    }

    @Test void rejectsExpiredDemandAtBoundary() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.sample.replaceProof("demands", "1", Approval.SYNTHETIC_TEST_ONLY, CAPTURE);
        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        assertEquals(0, fixture.catalogReads);
    }

    @Test void rejectsCatalogEditedAfterApprovalEvenWithRecomputedHashes() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        var original = fixture.registry;
        var edited = fixture.catalog("1", fixture.requirements.subList(0, 2));
        assertNotEquals(original.catalog().catalogHash(), edited.catalogHash());
        fixture.registry = new DemandCatalogAccess.View(edited, DemandCatalogAccess.Status.APPROVED,
                "1", original.approvedCatalogHash());

        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        assertEquals(1, fixture.catalogReads, "The existing adapter must reject before completing the registry recheck");
    }

    @Test void rejectsSelectionEditedAfterApproval() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        var declined = fixture.requirements.get(2);
        fixture.choices.put(declined, new Choice(REPEATED, "SELECTED", "SYN-ALTERED-DECISION", "1"));

        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        assertEquals(2, fixture.catalogReads);
    }

    @Test void rejectsDemandRevisionChangeDuringRead() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.sample.afterProjection = () -> {
            var refreshed = fixture.catalog("2", fixture.requirements);
            fixture.registry = new DemandCatalogAccess.View(refreshed, DemandCatalogAccess.Status.APPROVED,
                    "2", refreshed.catalogHash());
            fixture.sample.replaceProof("demands", refreshed.manifest().revision(), Approval.SYNTHETIC_TEST_ONLY,
                    CAPTURE.plusSeconds(20));
        };

        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        assertEquals("2", fixture.registry.catalog().manifest().revision());
        assertEquals(2, fixture.catalogReads);
    }

    @Test void deniesDemandBoundToAnotherSessionBeforeProjection() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        var other = new Scope("9007199254740994", SCOPE.rulesetId(), SCOPE.scopeRef());
        fixture.sample.evidence.put("demands", fixture.evidence(other, fixture.sample.evidence.get("demands").coverage()));

        reject(fixture.sample.integrate(NO_TRANSPORT), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        assertEquals(0, fixture.sample.projections);
        assertEquals(0, fixture.catalogReads);
    }

    @Test void deniesAnotherPatientsDemandBeforeCatalogLookup() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.requestPatient = "SYN-OTHER-PATIENT";
        reject(fixture.sample.integrate(NO_TRANSPORT), "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
        assertEquals(0, fixture.catalogReads);
    }

    @Test void refusesFormalModeEvenWhenSyntheticDemandIsComplete() throws IOException {
        var fixture = new DemandFixture("GENERAL");
        var result = fixture.sample.validator().integrate(SESSION, Mode.FORMAL,
                new DynamicReplanFlow(NO_TRANSPORT), Duration.ofSeconds(1));
        reject(result, "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertEquals(0, fixture.sample.projections);
        assertEquals(0, fixture.catalogReads);
    }

    @ParameterizedTest
    @ValueSource(strings = {"variant", "missing-occurrence", "duplicate-occurrence"})
    void rejectsOracleRowsThatDisagreeWithApprovedChecklist(String scenario) throws IOException {
        var fixture = new DemandFixture("GENERAL");
        fixture.sample.editTasks = tasks -> {
            switch (scenario) {
                case "variant" -> tasks.get(1).put("VARIANT_CODE", "ABDOMEN");
                case "missing-occurrence" -> tasks.remove(2);
                case "duplicate-occurrence" -> tasks.add(tasks.get(1));
                default -> fail("Unknown fixture case");
            }
        };

        reject(fixture.sample.integrate(NO_TRANSPORT), "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
        assertEquals(2, fixture.catalogReads);
    }

    private static void assertTask(JsonNode task, String id, String exam, int occurrence,
                                   String variant, boolean required, String selection) {
        assertEquals(id, task.path("taskId").textValue());
        assertEquals(exam, task.path("examDefId").textValue());
        assertEquals(occurrence, task.path("occurrenceNo").intValue());
        assertEquals(variant, task.path("variantCode").textValue());
        assertEquals(required, task.path("required").booleanValue());
        assertEquals(selection, task.path("selectionDecision").textValue());
    }

    private static ObjectNode demandRow(JsonNode facts) {
        for (var row : facts.path("sources")) {
            if ("demands".equals(row.path("kind").textValue())) return (ObjectNode) row;
        }
        return fail("Synthetic fixture is missing its demand source row");
    }

    private record Choice(String taskId, String decision, String evidenceRef, String revision) {}

    private static final class DemandFixture {
        final Sample sample = new Sample(VALID);
        final List<ExamRequirement> requirements;
        final Map<ExamRequirement, Choice> choices = new LinkedHashMap<>();
        final RegistrationPolicy policy = new RegistrationPolicy("SYN-DEMAND-POLICY",
                RegistrationPolicy.FirstLast.EXPLICIT_REQUIREMENTS_ONLY,
                Map.of("SYN-A", Set.of("GENERAL"), "SYN-B", Set.of("GENERAL", "ABDOMEN")), Set.of(), Set.of("WALK"));
        final RegistrationContext context = new RegistrationContext(SESSION, "5", "SYN-R3", "APPROVED", "LIVE",
                "OPEN", "3", "7", "9", "1", StandardCharsets.UTF_8,
                List.of(new RegistrationContext.ExamDefinition("5", "8", "SYN-A", "EXAM", "NORMAL"),
                        new RegistrationContext.ExamDefinition("5", "9", "SYN-B", "EXAM", "NORMAL")), List.of(), policy);
        final String digest;
        final CatalogDemandSource catalogSource;
        DemandCatalogAccess.View registry;
        String requestPatient = PRIVATE_ID;
        int catalogReads;

        DemandFixture(String variant) throws IOException {
            requirements = List.of(new ExamRequirement("SYN-A", "1", "GENERAL", true, time(2), time(60)),
                    new ExamRequirement("SYN-B", "1", variant, false, time(42), time(175)),
                    new ExamRequirement("SYN-B", "2", "GENERAL", false, time(42), time(175)));
            choices.put(requirements.get(0), new Choice(FIRST, "SELECTED", "SYN-REQUIRED-1", "1"));
            choices.put(requirements.get(1), new Choice(SECOND, "SELECTED", "SYN-SELECTED-1", "1"));
            choices.put(requirements.get(2), new Choice(REPEATED, "NOT_SELECTED", "SYN-DECLINED-2", "1"));
            var approved = catalog("1", requirements);
            registry = new DemandCatalogAccess.View(approved, DemandCatalogAccess.Status.APPROVED, "1", approved.catalogHash());
            catalogSource = new CatalogDemandSource((batch, revision) -> {
                catalogReads++;
                return BATCH.equals(batch) && revision.equals(registry.catalog().manifest().revision())
                        ? Optional.of(registry) : Optional.empty();
            }, () -> {
                var manifest = registry.catalog().manifest();
                return new Evidence(context, Set.of(PRIVATE_ID), true, BATCH, manifest.revision(),
                        manifest.supersedesRevision(), SYNTHETIC_RAW_HASH, manifest.sourceDocumentRef());
            });

            digest = evidenceDigest(approved.catalogHash());
            var coverage = new Coverage("SYN-COMPLETE-PERSONAL-LIST", "1", true, requirements.size());
            sample.authorities.put("demands", new Authority("SYN-DEMAND-AUTHORITY", "SYN-DEMAND-APPROVER"));
            sample.evidence.put("demands", evidence(SCOPE, coverage));
            sample.demandSelection = this::reconcile;
            sample.editTasks = tasks -> tasks.get(1).put("VARIANT_CODE", variant);
            sample.mutate = this::bindDemandEvidence;

            // Prepare commitments from the controlled synthetic scenario before exercising the read/refresh path.
            var committed = JSON.readTree(preparedSnapshot(sample.mutate,
                    session -> Optional.of(Map.of(PRIVATE_ID, SUBJECT_ALIAS)), params -> {}, PRIVATE_ID,
                    sample.editTasks, rows -> {
                        var decisions = new LinkedHashMap<String, String>();
                        choices.values().forEach(choice -> decisions.put(choice.taskId(), choice.decision()));
                        return decisions;
                    }));
            sample.pin = new Pin(committed.path("snapshotHash").textValue(), committed.path("inputHash").textValue());
        }

        void revokeSelection(String taskId) {
            assertTrue(choices.values().removeIf(choice -> taskId.equals(choice.taskId())));
            var prior = sample.evidence.get("demands");
            sample.replaceProof("demands", prior.proof().revision(), Approval.REVOKED, prior.proof().expiresAt());
            var revoked = sample.evidence.get("demands");
            sample.evidence.put("demands", new SourceEvidence(revoked.proof(), revoked.authority(), true,
                    revoked.scope(), revoked.digest(), revoked.dependencies(), revoked.coverage(),
                    new Lifecycle(REVOCATION_REF, "2", "SYN-SELECTED-1-REVOKED"),
                    revoked.sourceRef(), revoked.approvalRef()));
        }

        Catalog catalog(String revision, List<ExamRequirement> entries) {
            var manifest = new Manifest(1, BATCH, revision, "1".equals(revision) ? null : "1", SESSION, "5", "SYN-R3",
                    "3", policy.reference(), "SYN-APPROVED-CHECKLIST", "demands.csv", SYNTHETIC_RAW_HASH);
            var reference = catalogReference(revision);
            var content = DemandImportHashes.entryHash(manifest, PRIVATE_ID, "1", entries);
            var indexed = Map.of(reference, new Entry(reference, PRIVATE_ID, "1", content, entries, List.of()));
            var policyHash = DemandImportHashes.policyHash(policy);
            return new Catalog(manifest, SYNTHETIC_RAW_HASH, SYNTHETIC_RAW_HASH, policyHash,
                    DemandImportHashes.catalogHash(manifest, SYNTHETIC_RAW_HASH, SYNTHETIC_RAW_HASH, policyHash, indexed), indexed);
        }

        private String catalogReference(String revision) {
            return "demand:" + BATCH + "/r" + revision + "/entry-0001";
        }

        SourceEvidence evidence(Scope scope, Coverage coverage) {
            var template = sample.evidence.get("demands");
            var lifecycle = new Lifecycle(REVOCATION_REF, template.proof().revision(), null);
            return new SourceEvidence(template.proof(), sample.authorities.get("demands"), true, scope, digest,
                    template.dependencies(), coverage, lifecycle, WIRE_SOURCE_REF, "SYN-DEMAND-APPROVAL");
        }

        private String evidenceDigest(String catalogHash) {
            var commitment = JSON.createObjectNode().put("catalogHash", catalogHash);
            commitment.set("choices", JSON.valueToTree(List.copyOf(choices.values())));
            return SchedulerContractHashes.hash(commitment);
        }

        void bindDemandEvidence(ObjectNode draft) {
            var proof = sample.evidence.get("demands");
            demandRow(draft.at("/payload/facts")).put("sourceRef", proof.sourceRef()).put("contentHash", proof.digest())
                    .put("revocationRef", proof.lifecycle().ref());
        }

        Map<String, String> reconcile(OracleSchedulingReadRepository.Facts facts) {
            var visit = facts.rows().get(VISITS).get(0);
            if (sample.authorizedAlias(requestPatient).filter(alias -> alias.equals(visit.get("SUBJECT_REF"))).isEmpty()) {
                throw rejectDemand("ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
            }
            var pinned = sample.evidence.get("demands");
            var query = new DemandSource.Query(catalogReference(pinned.proof().revision()), id(visit, "SESSION_ID"),
                    facts.version().rulesetId(),
                    (String) facts.session().get("VERSION_CODE"), requestPatient);
            var snapshot = catalogSource.resolve(query).orElseThrow(() ->
                    registry.approvedCatalogHash().equals(registry.catalog().catalogHash())
                            ? rejectDemand("DATA_INCOMPLETE", "DEMAND_UNAPPROVED")
                            : rejectDemand("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED"));
            assertTrue(snapshot.confirmed());
            assertEquals("1", id(visit, "OCCURRENCE_NO"));
            assertEquals(pinned.proof().revision(), snapshot.revision());
            assertEquals(facts.version().rulesetRowVersion(), snapshot.rulesetRowVersion());

            var examCodes = new LinkedHashMap<String, String>();
            facts.rows().get(EXAMS).forEach(row -> examCodes.put(id(row, "EXAM_DEF_ID"), (String) row.get("EXAM_CODE")));
            var unmatched = new HashSet<>(snapshot.requirements());
            var selection = new LinkedHashMap<String, String>();
            for (var task : facts.rows().get(TASKS)) {
                String taskId = id(task, "TASK_ID");
                var requirement = new ExamRequirement(examCodes.get(id(task, "EXAM_DEF_ID")),
                        id(task, "OCCURRENCE_NO"), (String) task.get("VARIANT_CODE"), "Y".equals(task.get("REQUIRED")),
                        (String) task.get("EARLIEST_START_AT"), (String) task.get("LATEST_END_AT"));
                if (!unmatched.remove(requirement) || !id(visit, "VISIT_ID").equals(id(task, "VISIT_ID"))) {
                    throw rejectDemand("INPUT_INVALID", "TASK_DEMAND_MISMATCH");
                }
                var choice = choices.get(requirement);
                if (choice == null || choice.evidenceRef().isBlank() || !choice.revision().equals(snapshot.revision())) {
                    throw rejectDemand("DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
                }
                if (!taskId.equals(choice.taskId()) || selection.putIfAbsent(taskId, choice.decision()) != null) {
                    throw rejectDemand("INPUT_INVALID", "TASK_DEMAND_MISMATCH");
                }
            }
            if (!unmatched.isEmpty()) throw rejectDemand("INPUT_INVALID", "TASK_DEMAND_MISMATCH");
            if (!pinned.digest().equals(evidenceDigest(registry.approvedCatalogHash()))) {
                throw rejectDemand("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
            }
            return selection;
        }

        private SchedulerContractException rejectDemand(String status, String code) {
            return new SchedulerContractException(status, code, "demands");
        }
    }
}
