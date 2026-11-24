package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OfflineSnapshotExporterTest {
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ObjectMapper mapper = new ObjectMapper();
    private ObjectNode fixture;
    private ObjectNode result;
    private ObjectNode payload;

    @BeforeEach
    void load() throws Exception {
        var root = SharedFixtureContractTest.ROOT;
        fixture = (ObjectNode) mapper.readTree(Files.readAllBytes(root.resolve("F01/normal.json")));
        result = (ObjectNode) mapper.readTree(Files.readAllBytes(root.resolve("F01/result-feasible.json")));
        payload = ((ObjectNode) fixture.get("payload")).deepCopy();
    }

    @Test void fixtureGoldenHashesAndOfflineAcceptance() {
        var evidence = originalEvidence();
        var exported = exporter(evidence).export(projection());
        assertEquals(fixture.get("snapshotHash").asText(), exported.snapshotHash());
        assertEquals(fixture.get("inputHash").asText(), exported.inputHash());
        assertEquals(result.at("/run/baseRevisionHash").asText(), exported.baseRevisionHash());
        assertArrayEquals(SchedulerContractHashes.canonical(fixture), exported.inputJson());
        var flow = new OfflineSchedulerContractFlow(CLOCK, SyntheticSelectionEvidence.unavailable());
        var verdict = flow.evaluate(exported.inputJson(), SchedulerContractHashes.canonical(result), evidence);
        assertEquals(OfflineSchedulerContractFlow.Decision.ACCEPTED, verdict.decision());
    }

    @Test void deterministicBytesForSameProjection() {
        var exporter = exporter(originalEvidence());
        var projection = projection();
        assertArrayEquals(exporter.export(projection).inputJson(), exporter.export(projection).inputJson());
    }

    @Test void solverOptionsOnlyChangeInputHash() {
        var original = exporter(originalEvidence()).export(projection());
        ((ObjectNode) payload.at("/run/solverLimits")).put("wallTimeSec", 11);
        var changed = exporter(pinPreparedVariant()).export(projection());
        assertEquals(original.snapshotHash(), changed.snapshotHash());
        assertEquals(original.baseRevisionHash(), changed.baseRevisionHash());
        assertNotEquals(original.inputHash(), changed.inputHash());
    }

    @Test void sourceFactsAndRowVersionRemainVisible() {
        var original = exporter(originalEvidence()).export(projection());
        ((ObjectNode) payload.at("/tasks/0")).put("rowVersion", "2");
        var changed = exporter(pinPreparedVariant()).export(projection());
        assertNotEquals(original.snapshotHash(), changed.snapshotHash());
        var parsed = new StrictSchedulerJsonReader().readInput(changed.inputJson());
        assertEquals("2", parsed.payload().at("/tasks/0/rowVersion").asText());
        assertEquals(fixture.at("/payload/visits/0/demandSource"), parsed.payload().at("/visits/0/demandSource"));
    }

    @Test void revisionVectorMustMatchSourceRows() {
        ((ObjectNode) payload.get("revisionVector")).put("rulesetRowVersion", "2");
        reject(exporter(pinPreparedVariant()), "INPUT_INVALID", "PARENT_MISMATCH");
    }

    @Test void rulesetMustBeApproved() {
        ((ObjectNode) payload.get("ruleset")).put("status", "DRAFT");
        reject(exporter(pinPreparedVariant()), "DATA_INCOMPLETE", "SOURCE_UNAPPROVED");
    }

    @Test void calendarMustBePublished() {
        ((ObjectNode) payload.get("calendar")).put("status", "DRAFT");
        reject(exporter(pinPreparedVariant()), "DATA_INCOMPLETE", "SOURCE_UNAPPROVED");
    }

    @Test void missingDemandRevisionIsIncomplete() {
        ((ObjectNode) payload.at("/visits/0/demandSource")).remove("revision");
        reject(exporter(originalEvidence()), "DATA_INCOMPLETE", "MISSING_FACT");
    }

    @Test void missingTaskSourceKindIsIncomplete() {
        ((ObjectNode) payload.at("/tasks/0")).remove("sourceKind");
        reject(exporter(originalEvidence()), "DATA_INCOMPLETE", "MISSING_FACT");
    }

    @Test void missingSelectedOptionalApprovalIsIncomplete() {
        ((ObjectNode) payload.at("/tasks/2")).put("selectionDecision", "SELECTED")
                .put("selectionEvidenceRef", "SYN-UNVERIFIED");
        reject(exporter(pinPreparedVariant()), "DATA_INCOMPLETE", "SELECTION_EVIDENCE_UNVERIFIED");
    }

    @Test void missingCapacityIsIncomplete() {
        ((ObjectNode) payload.at("/capacityWindows/0")).remove("capacity");
        reject(exporter(originalEvidence()), "DATA_INCOMPLETE", "MISSING_FACT");
    }

    @Test void missingTravelIsIncomplete() {
        ((ArrayNode) payload.get("travelEdges")).removeAll();
        reject(exporter(pinPreparedVariant()), "DATA_INCOMPLETE", "TRAVEL_EDGE_MISSING");
    }

    @Test void preservesTaskIdentityOccurrenceAndExplicitSelectionWithoutAddingRows() {
        var exported = exporter(originalEvidence()).export(projection());
        var projected = new StrictSchedulerJsonReader().readInput(exported.inputJson()).payload();
        assertEquals(payload.get("tasks"), projected.get("tasks"));
        assertEquals(payload.get("candidates"), projected.get("candidates"));
        assertEquals(payload.get("exams"), projected.get("exams"));
        assertEquals(payload.get("constraints"), projected.get("constraints"));
        assertEquals("UNDECIDED", projected.at("/tasks/2/selectionDecision").asText());
    }

    @Test void missingEvidenceCannotBeInferredFromWireMetadata() {
        reject(new OfflineSnapshotExporter(CLOCK, id -> Optional.empty(), SyntheticSelectionEvidence.unavailable()),
                "DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING");
    }

    @Test void expiredEvidenceIsRejected() {
        var old = originalEvidence();
        var expired = new SyntheticSnapshotEvidence(old.snapshotId(), old.snapshotHash(), old.inputHash(),
                old.baseRevisionHash(), NOW.minusSeconds(1), NOW);
        reject(exporter(expired), "STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY");
    }

    @Test void revokedAttestationIsRejected() {
        var revoked = new SyntheticSnapshotSource.Attestation(originalEvidence(), true);
        reject(new OfflineSnapshotExporter(CLOCK, id -> Optional.of(revoked), SyntheticSelectionEvidence.unavailable()),
                "STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_REVOKED");
    }

    @Test void revocationBetweenReadsBlocksExport() {
        var evidence = originalEvidence();
        var reads = new AtomicInteger();
        var exporter = new OfflineSnapshotExporter(CLOCK,
                id -> Optional.of(new SyntheticSnapshotSource.Attestation(evidence, reads.incrementAndGet() > 1)),
                SyntheticSelectionEvidence.unavailable());
        reject(exporter, "STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_REVOKED");
        assertEquals(2, reads.get());
    }

    @Test void changedSourceIdentityCannotReuseOldAttestation() {
        ((ObjectNode) payload.at("/visits/0/demandSource")).put("reference", "SYN-DIFFERENT");
        reject(exporter(originalEvidence()), "INPUT_INVALID", "SNAPSHOT_EVIDENCE_MISMATCH");
    }

    @Test void projectionAndExportDoNotExposeMutableBackingData() {
        var immutable = projection();
        payload.remove("tasks");
        immutable.payload().remove("tasks");
        var exported = exporter(originalEvidence()).export(immutable);
        byte[] copy = exported.inputJson();
        copy[0] = 0;
        assertEquals('{', (char) exported.inputJson()[0]);
    }

    @Test void rejectsNonSyntheticInput() {
        payload.put("dataClass", "PRODUCTION");
        reject(exporter(pinPreparedVariant()), "INPUT_INVALID", "NON_SYNTHETIC_DATA_REJECTED");
    }

    private SyntheticSnapshotProjection projection() {
        return new SyntheticSnapshotProjection(fixture.get("correlationId").asText(),
                fixture.get("snapshotId").asText(), payload);
    }

    private SyntheticSnapshotEvidence originalEvidence() {
        return evidence(fixture, result.at("/run/baseRevisionHash").asText());
    }

    // The test harness prepares and explicitly attests known synthetic variants.
    private SyntheticSnapshotEvidence pinPreparedVariant() {
        var variant = fixture.deepCopy();
        variant.set("payload", payload);
        variant.put("snapshotHash", SchedulerContractHashes.snapshotHash(payload));
        variant.put("inputHash", SchedulerContractHashes.inputHash(variant));
        return evidence(variant, SchedulerContractHashes.baseRevisionHash(payload));
    }

    private SyntheticSnapshotEvidence evidence(ObjectNode envelope, String baseRevisionHash) {
        return new SyntheticSnapshotEvidence(envelope.get("snapshotId").asText(),
                envelope.get("snapshotHash").asText(), envelope.get("inputHash").asText(),
                baseRevisionHash, NOW.minusSeconds(1), NOW.plusSeconds(1));
    }

    private OfflineSnapshotExporter exporter(SyntheticSnapshotEvidence evidence) {
        return new OfflineSnapshotExporter(CLOCK, id -> id.equals(evidence.snapshotId())
                ? Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)) : Optional.empty(),
                SyntheticSelectionEvidence.unavailable());
    }

    private void reject(OfflineSnapshotExporter exporter, String status, String code) {
        var rejection = assertThrows(SchedulerContractException.class, () -> exporter.export(projection()));
        assertEquals(status, rejection.status());
        assertEquals(code, rejection.code());
    }
}
