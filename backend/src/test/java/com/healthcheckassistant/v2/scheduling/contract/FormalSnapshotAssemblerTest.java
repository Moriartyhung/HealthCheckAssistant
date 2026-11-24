package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.registration.DemandSource;
import com.healthcheckassistant.v2.registration.VisitRegistrationRequest.ExamRequirement;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FormalSnapshotAssemblerTest {
    private static final String SESSION = "9007199254740993";
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String PATIENT = "SYN-PATIENT";
    private ObjectNode fixture;
    private ObjectNode payload;
    private FormalSchedulingSource.Evidence sourceEvidence;
    private FormalSchedulingSource.Evidence observation;
    private String subject;
    private boolean rulesExpanded;
    private boolean demandConfirmed;

    @BeforeEach void setup() throws Exception {
        var root = SharedFixtureContractTest.ROOT;
        fixture = (ObjectNode) new ObjectMapper().readTree(Files.readAllBytes(root.resolve("F01/normal.json")));
        payload = (ObjectNode) fixture.get("payload").deepCopy();
        sourceEvidence = evidence("1", FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, NOW.plusSeconds(60));
        observation = sourceEvidence;
        subject = "SYN-SUBJECT-1";
        rulesExpanded = true;
        demandConfirmed = true;
    }

    @Test void matchesExistingGoldenSnapshotAndNeverSerializesPatient() {
        var result = assemble();
        assertArrayEquals(SchedulerContractHashes.canonical(fixture), result.inputJson());
        assertFalse(new String(result.inputJson(), java.nio.charset.StandardCharsets.UTF_8).contains(PATIENT));
    }

    @Test void rejectsSubjectMismatch() {
        subject = "SYN-WRONG";
        reject("ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
    }

    @Test void rejectsCrossSessionVisit() {
        ((ObjectNode) payload.at("/visits/0")).put("sessionId", "123");
        reject("ACCESS_DENIED", "SESSION_SCOPE_MISMATCH");
    }

    @Test void rejectsTaskDemandMismatch() {
        ((ObjectNode) payload.at("/tasks/0")).put("occurrenceNo", "4");
        reject("INPUT_INVALID", "TASK_DEMAND_MISMATCH");
    }

    @Test void rejectsUnapprovedDemand() {
        demandConfirmed = false;
        reject("DATA_INCOMPLETE", "DEMAND_UNAPPROVED");
    }

    @Test void rejectsMissingDemandSource() {
        var ex = assertThrows(SchedulerContractException.class, () -> assembler(
                session -> Optional.of(view()), query -> Optional.empty())
                .assemble(SESSION, FormalSnapshotAssembler.Mode.SYNTHETIC));
        assertEquals("DATA_INCOMPLETE", ex.status());
        assertEquals("DEMAND_UNAPPROVED", ex.code());
    }

    @Test void rejectsWrongPatientInDemand() {
        var ex = assertThrows(SchedulerContractException.class, () -> assembler(
                session -> Optional.of(view()), q -> demand("SYN-OTHER")).assemble(SESSION, FormalSnapshotAssembler.Mode.SYNTHETIC));
        assertEquals("DEMAND_SCOPE_MISMATCH", ex.code());
    }

    @Test void rejectsUnverifiedSelection() {
        ((ObjectNode) payload.at("/tasks/2")).put("selectionDecision", "SELECTED")
                .put("selectionEvidenceRef", "SYN-UNVERIFIED");
        reject("DATA_INCOMPLETE", "SELECTION_EVIDENCE_UNVERIFIED");
    }

    @Test void rejectsCapacityGap() {
        ((ObjectNode) payload.at("/capacityWindows/0")).put("startSec", 1);
        reject("DATA_INCOMPLETE", "CAPACITY_WINDOW_GAP");
    }

    @Test void rejectsMissingDirectedTravel() {
        ((com.fasterxml.jackson.databind.node.ArrayNode) payload.get("travelEdges")).removeAll();
        reject("DATA_INCOMPLETE", "TRAVEL_EDGE_MISSING");
    }

    @Test void rejectsRevokedSource() {
        sourceEvidence = evidence("1", FormalSchedulingSource.Approval.REVOKED, NOW.plusSeconds(60));
        reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
    }

    @Test void rejectsSourceChangeDuringExport() {
        var reads = new AtomicInteger();
        var ex = assertThrows(SchedulerContractException.class, () -> assembler(session -> {
            if (reads.incrementAndGet() == 2) {
                sourceEvidence = evidence("2", FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, NOW.plusSeconds(60));
            }
            return Optional.of(view());
        }, query -> demand(PATIENT)).assemble(SESSION, FormalSnapshotAssembler.Mode.SYNTHETIC));
        assertEquals("STALE_SNAPSHOT", ex.status());
        assertEquals("SOURCE_VERSION_CHANGED", ex.code());
    }

    @Test void rejectsExpiredObservationAtBoundary() {
        observation = evidence("1", FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, NOW);
        reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
    }

    @Test void rejectsUnexpandedRules() {
        rulesExpanded = false;
        reject("DATA_INCOMPLETE", "RULES_NOT_EXPANDED");
    }

    @Test void syntheticProofCannotAuthorizeFormalMode() {
        var ex = assertThrows(SchedulerContractException.class, () -> assembler(session -> Optional.of(view()),
                query -> demand(PATIENT)).assemble(SESSION, FormalSnapshotAssembler.Mode.FORMAL));
        assertEquals("ACCESS_DENIED", ex.status());
    }

    @Test void formalModeIsDeniedBeforeReadingAnySource() {
        var ex = assertThrows(SchedulerContractException.class, () -> assembler(session -> {
            fail("Formal mode must not read facts");
            return Optional.empty();
        }, query -> Optional.empty()).assemble(SESSION, FormalSnapshotAssembler.Mode.FORMAL));
        assertEquals("FORMAL_AUTHORIZATION_UNAVAILABLE", ex.code());
    }

    @Test void rejectsCrossSessionTask() {
        ((ObjectNode) payload.at("/tasks/0")).put("sessionId", "123");
        reject("ACCESS_DENIED", "SESSION_SCOPE_MISMATCH");
    }

    @Test void rejectsMissingDuration() {
        ((ObjectNode) payload.at("/offerings/0")).remove("durationSec");
        reject("DATA_INCOMPLETE", "MISSING_FACT");
    }

    @Test void rejectsDemandRevokedDuringExport() {
        var reads = new AtomicInteger();
        var ex = assertThrows(SchedulerContractException.class, () -> assembler(session -> Optional.of(view()),
                query -> reads.incrementAndGet() == 1 ? demand(PATIENT) : Optional.empty())
                .assemble(SESSION, FormalSnapshotAssembler.Mode.SYNTHETIC));
        assertEquals("STALE_SNAPSHOT", ex.status());
        assertEquals("DEMAND_VERSION_CHANGED", ex.code());
    }

    private OfflineSnapshotExporter.Export assemble() {
        return assembler(session -> Optional.of(view()), query -> demand(PATIENT))
                .assemble(SESSION, FormalSnapshotAssembler.Mode.SYNTHETIC);
    }

    private void reject(String status, String code) {
        var ex = assertThrows(SchedulerContractException.class, this::assemble);
        assertEquals(status, ex.status());
        assertEquals(code, ex.code());
    }

    private FormalSnapshotAssembler assembler(FormalSchedulingSource source, DemandSource demand) {
        var envelope = fixture.deepCopy();
        envelope.set("payload", payload);
        envelope.put("snapshotHash", SchedulerContractHashes.snapshotHash(payload));
        envelope.put("inputHash", SchedulerContractHashes.inputHash(envelope));
        var proof = new SyntheticSnapshotEvidence(fixture.path("snapshotId").asText(),
                envelope.path("snapshotHash").asText(), envelope.path("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(payload), NOW.minusSeconds(60), NOW.plusSeconds(60));
        var exporter = new OfflineSnapshotExporter(CLOCK,
                id -> Optional.of(new SyntheticSnapshotSource.Attestation(proof, false)),
                SyntheticSelectionEvidence.unavailable());
        return new FormalSnapshotAssembler(CLOCK, source, demand, exporter);
    }

    private FormalSchedulingSource.View view() {
        return new FormalSchedulingSource.View(
                new SyntheticSnapshotProjection(fixture.path("correlationId").asText(),
                        fixture.path("snapshotId").asText(), payload),
                sourceEvidence, rulesExpanded, Map.of("3", new FormalSchedulingSource.SubjectBinding(PATIENT, subject, "1")),
                Map.of("3", observation));
    }

    private Optional<DemandSource.Snapshot> demand(String patient) {
        return Optional.of(new DemandSource.Snapshot("SYN-DEMAND", "1",
                fixture.at("/payload/visits/0/demandSource/contentHash").asText(),
                SESSION, "2", "SYN-R1", "1", patient, demandConfirmed, List.of(
                    new ExamRequirement("SYN-EXAM", "1", "GENERAL", true, null, null),
                    new ExamRequirement("SYN-EXAM", "2", "GENERAL", true, null, null),
                    new ExamRequirement("SYN-EXAM", "3", "GENERAL", false, null, null))));
    }

    private static FormalSchedulingSource.Evidence evidence(String revision, FormalSchedulingSource.Approval approval,
                                                           Instant expires) {
        return new FormalSchedulingSource.Evidence(revision, approval, NOW.minusSeconds(60), expires);
    }
}
