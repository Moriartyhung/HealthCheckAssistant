package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.healthcheckassistant.v2.scheduling.contract.OfflineSchedulerContractFlow.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class OfflineSchedulingEndToEndTest {
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final AtomicReference<SyntheticSnapshotSource.Attestation> current = new AtomicReference<>();
    private final SyntheticSnapshotSource source = id -> Optional.ofNullable(current.get())
            .filter(attestation -> attestation.evidence().snapshotId().equals(id));
    private final OfflineSnapshotExporter exporter = new OfflineSnapshotExporter(
            CLOCK, source, SyntheticSelectionEvidence.unavailable());
    private final OfflineSchedulerContractFlow flow = new OfflineSchedulerContractFlow(
            CLOCK, SyntheticSelectionEvidence.unavailable());

    private ObjectNode input;
    private ObjectNode result;

    /** Test-side seam. The hand-authored adapter implements the same byte boundary as a future solver. */
    @FunctionalInterface
    private interface ResultProvider {
        byte[] resultFor(byte[] inputJson);
    }

    @BeforeEach
    void load() throws Exception {
        var root = SharedFixtureContractTest.ROOT;
        input = (ObjectNode) JSON.readTree(Files.readAllBytes(root.resolve("F01/normal.json")));
        result = (ObjectNode) JSON.readTree(Files.readAllBytes(root.resolve("F01/result-feasible.json")));
        assertEquals("SYNTHETIC", input.at("/payload/dataClass").asText());
        assertEquals("SYN-ILLUSTRATION-NOT-EXECUTED", result.at("/solver/engineVersion").asText());
        attestFixture();
    }

    @Test void f01AcceptedAndUnpublished() {
        expect("F01", ACCEPTED, "JAVA_VERIFICATION", null, handAuthoredResult());
        assertEquals("FEASIBLE", result.get("resultStatus").asText());
    }

    @Test void overlapRejected() {
        moveSecond(100, 205);
        expect("overlap", REJECTED, "JAVA_VERIFICATION", "VISIT_OVERLAP", handAuthoredResult());
    }

    @Test void capacityOverloadRejected() {
        var payload = (ObjectNode) input.get("payload");
        var visits = (ArrayNode) payload.get("visits");
        visits.add(((ObjectNode) visits.get(0)).deepCopy().put("visitId", "4").put("subjectRef", "SYN-SUBJECT-2"));
        row(payload, "/tasks/1").put("visitId", "4");
        for (var candidate : payload.get("candidates")) {
            if (candidate.get("taskId").asText().equals("41")) {
                ((ObjectNode) candidate).put("visitId", "4");
            }
        }
        ((ArrayNode) payload.get("constraints")).removeAll();
        row(result, "/assignments/1").put("visitId", "4").put("candidateId", "102")
                .put("offeringId", "8").put("checkpointId", "6").put("locationId", "10")
                .put("orderNo", "1");
        moveSecond(0, 105);
        pinPreparedInput();
        bindHandAuthoredResultToPreparedInput();
        expect("capacity", REJECTED, "JAVA_VERIFICATION", "STATION_CAPACITY_EXCEEDED", handAuthoredResult());
    }

    @Test void insufficientTravelRejected() {
        moveSecond(149, 254);
        expect("travel", REJECTED, "JAVA_VERIFICATION", "ADJACENT_TRAVEL_INSUFFICIENT", handAuthoredResult());
    }

    @Test void hardPrecedenceRejected() {
        row(input, "/payload/constraints/0").put("minLagSec", 56);
        pinPreparedInput();
        bindHandAuthoredResultToPreparedInput();
        expect("hard-precedence", REJECTED, "JAVA_VERIFICATION", "HARD_PRECEDENCE", handAuthoredResult());
    }

    @Test void previousResultRejectedAfterSnapshotRevisionChanges() {
        row(input, "/payload/session").put("stateRev", "8");
        row(input, "/payload/revisionVector").put("stateRev", "8");
        input.put("snapshotId", "SYN-SNAPSHOT-2");
        pinPreparedInput();
        expect("stale-result", REJECTED, "RESULT", "RESULT_BINDING_MISMATCH", handAuthoredResult());
    }

    @Test void expiredEvidenceBeforeExportRejected() {
        var evidence = current.get().evidence();
        current.set(new SyntheticSnapshotSource.Attestation(expiringAtNow(evidence), false));
        expect("expired-before-export", REJECTED, "EXPORT", "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY",
                request -> fail("An expired snapshot must not reach the result provider"));
    }

    @Test void expiredEvidenceAfterResultRejected() {
        var stub = handAuthoredResult();
        expect("expired-after-result", REJECTED, "SNAPSHOT_EVIDENCE", "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY", request -> {
            var evidence = current.get().evidence();
            current.set(new SyntheticSnapshotSource.Attestation(expiringAtNow(evidence), false));
            return stub.resultFor(request);
        });
    }

    @Test void revokedSourceAfterResultRejected() {
        var stub = handAuthoredResult();
        expect("revoked-after-result", REJECTED, "SNAPSHOT_EVIDENCE", "SNAPSHOT_EVIDENCE_REVOKED", request -> {
            current.set(new SyntheticSnapshotSource.Attestation(current.get().evidence(), true));
            return stub.resultFor(request);
        });
    }

    private record Summary(OfflineSchedulerContractFlow.Decision decision, String stage, String code) {}

    private Summary run(ResultProvider provider) throws Exception {
        var originalProjection = input.deepCopy();
        var projection = new SyntheticSnapshotProjection(input.get("correlationId").asText(),
                input.get("snapshotId").asText(), (ObjectNode) input.get("payload"));

        OfflineSnapshotExporter.Export exported;
        try {
            exported = exporter.export(projection);
        } catch (SchedulerContractException rejection) {
            assertEquals(originalProjection, input);
            return new Summary(REJECTED, "EXPORT", rejection.code());
        }
        byte[] exportedBytes = exported.inputJson();
        byte[] request = exportedBytes.clone();
        var response = provider.resultFor(request);
        var originalResponse = response.clone();
        assertArrayEquals(exportedBytes, request);
        assertArrayEquals(SchedulerContractHashes.canonical(originalProjection), exportedBytes);

        var attestation = source.current(projection.snapshotId()).orElseThrow();
        if (attestation.revoked()) {
            return new Summary(REJECTED, "SNAPSHOT_EVIDENCE", "SNAPSHOT_EVIDENCE_REVOKED");
        }

        var verdict = flow.evaluate(request, response, attestation.evidence());
        assertEquals(originalProjection, input);
        assertArrayEquals(exportedBytes, request);
        assertArrayEquals(originalResponse, response);
        if (verdict.decision() == ACCEPTED) {
            assertEquals("NOT_PUBLISHED", JSON.readTree(response).get("publishStatus").asText());
        }
        return new Summary(verdict.decision(), verdict.stage().name(), verdict.code());
    }

    private void expect(String name, OfflineSchedulerContractFlow.Decision decision, String stage, String code,
                        ResultProvider provider) {
        var actual = assertDoesNotThrow(() -> run(provider));
        assertEquals(new Summary(decision, stage, code), actual);
        System.out.printf("SYNTHETIC_HAND_AUTHORED %s %s %s %s%n",
                name, actual.decision(), actual.stage(), actual.code() == null ? "-" : actual.code());
    }

    private ResultProvider handAuthoredResult() {
        // Serialize the prepared fixture once. The adapter does not derive assignments from the request.
        byte[] prepared = SchedulerContractHashes.canonical(result);
        return request -> prepared.clone();
    }

    private void pinPreparedInput() {
        input.put("snapshotHash", SchedulerContractHashes.snapshotHash(input.get("payload")));
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
        attestFixture();
    }

    private void attestFixture() {
        var evidence = new SyntheticSnapshotEvidence(input.get("snapshotId").asText(),
                input.get("snapshotHash").asText(), input.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(input.get("payload")),
                NOW.minusSeconds(1), NOW.plusSeconds(1));
        current.set(new SyntheticSnapshotSource.Attestation(evidence, false));
    }

    private void bindHandAuthoredResultToPreparedInput() {
        result.set("snapshotHash", input.get("snapshotHash"));
        result.set("inputHash", input.get("inputHash"));
    }

    private static SyntheticSnapshotEvidence expiringAtNow(SyntheticSnapshotEvidence evidence) {
        return new SyntheticSnapshotEvidence(evidence.snapshotId(), evidence.snapshotHash(), evidence.inputHash(),
                evidence.baseRevisionHash(), NOW.minusSeconds(1), NOW);
    }

    private void moveSecond(long start, long end) {
        row(result, "/assignments/1").put("startSec", start).put("endSec", end);
    }

    private static ObjectNode row(ObjectNode tree, String path) {
        return (ObjectNode) tree.at(path);
    }
}
