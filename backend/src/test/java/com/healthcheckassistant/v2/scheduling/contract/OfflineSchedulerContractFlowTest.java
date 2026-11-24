package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static com.healthcheckassistant.v2.scheduling.contract.OfflineSchedulerContractFlow.Decision.*;
import static com.healthcheckassistant.v2.scheduling.contract.OfflineSchedulerContractFlow.Stage.*;

class OfflineSchedulerContractFlowTest {
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private final OfflineSchedulerContractFlow flow = new OfflineSchedulerContractFlow(
            Clock.fixed(NOW, ZoneOffset.UTC), SyntheticSelectionEvidence.unavailable());
    private ObjectNode input;
    private ObjectNode result;
    private SyntheticSnapshotEvidence trusted;

    @BeforeEach
    void load() throws Exception {
        var root = SharedFixtureContractTest.ROOT;
        input = (ObjectNode) mapper.readTree(Files.readAllBytes(root.resolve("F01/normal.json")));
        result = (ObjectNode) mapper.readTree(Files.readAllBytes(root.resolve("F01/result-feasible.json")));
        trusted = attest(NOW.minusSeconds(1), NOW.plusSeconds(1));
    }

    @Test void acceptsF01AndPreservesOriginalBytesAndStatuses() throws Exception {
        byte[] in = bytes(input);
        byte[] out = bytes(result);
        byte[] originalIn = in.clone();
        byte[] originalOut = out.clone();
        assertEquals(ACCEPTED, flow.evaluate(in, out, trusted).decision());
        assertArrayEquals(originalIn, in);
        assertArrayEquals(originalOut, out);
        var unchanged = mapper.readTree(out);
        assertEquals("FEASIBLE", unchanged.get("resultStatus").asText());
        assertEquals("FEASIBLE", unchanged.at("/solver/solveStatus").asText());
        assertEquals("NOT_PUBLISHED", unchanged.get("publishStatus").asText());
    }

    @Test void invalidInputJson() throws Exception {
        reject(flow.evaluate("{".getBytes(StandardCharsets.UTF_8), bytes(result), null), INPUT, "INVALID_JSON");
    }

    @Test void invalidResultJson() throws Exception {
        reject(flow.evaluate(bytes(input), "[".getBytes(StandardCharsets.UTF_8), trusted), RESULT, "INVALID_JSON");
    }

    @Test void inputHashMismatch() throws Exception {
        input.put("inputHash", "0".repeat(64));
        reject(evaluate(), INPUT, "INPUT_HASH_MISMATCH");
    }

    @Test void wrongSnapshot() throws Exception {
        result.put("snapshotId", "SYN-OTHER-SNAPSHOT");
        reject(evaluate(), RESULT, "RESULT_BINDING_MISMATCH");
    }

    @Test void wrongBaseRevision() throws Exception {
        row(result, "/run").put("baseRevisionHash", "0".repeat(64));
        reject(evaluate(), RESULT, "BASE_REVISION_HASH_MISMATCH");
    }

    @Test void wrongRun() throws Exception {
        row(result, "/run").put("runId", "999");
        reject(evaluate(), RESULT, "RESULT_BINDING_MISMATCH");
    }

    @Test void invalidCandidate() throws Exception {
        row(input, "/payload/candidates/0").put("earliestSec", 1);
        rebindFixture();
        reject(evaluate(), CANDIDATES, "CANDIDATE_BOUNDS_INVALID");
    }

    @Test void pythonPassedButHardFailed() throws Exception {
        row(input, "/payload/constraints/0").put("minLagSec", 56);
        rebindFixture();
        reject(evaluate(), JAVA_VERIFICATION, "HARD_PRECEDENCE");
    }

    @Test void pythonPassedButCapacityExceededAcrossVisits() throws Exception {
        array(input, "/payload/visits").add(row(input, "/payload/visits/0").deepCopy()
                .put("visitId", "4").put("subjectRef", "SYN-SUBJECT-2"));
        row(input, "/payload/tasks/1").put("visitId", "4");
        for (var candidate : input.at("/payload/candidates")) {
            if (candidate.get("taskId").asText().equals("41")) {
                ((ObjectNode) candidate).put("visitId", "4");
            }
        }
        array(input, "/payload/constraints").removeAll();
        row(result, "/assignments/1").put("visitId", "4").put("candidateId", "102")
                .put("offeringId", "8").put("checkpointId", "6").put("locationId", "10")
                .put("orderNo", "1").put("startSec", 0).put("endSec", 105);
        rebindFixture();
        reject(evaluate(), JAVA_VERIFICATION, "STATION_CAPACITY_EXCEEDED");
    }

    @Test void pythonCheckerFailure() throws Exception {
        row(result, "/pythonCheck").put("status", "FAILED");
        reject(evaluate(), JAVA_VERIFICATION, "PYTHON_CHECK_FAILED");
    }

    @Test void unknownWithAssignments() throws Exception {
        result.put("resultStatus", "UNKNOWN");
        row(result, "/solver").put("solveStatus", "UNKNOWN");
        reject(evaluate(), RESULT, "RESULT_NOT_ACCEPTED");
    }

    @Test void missingEvidenceEvenWithApprovedWireMetadata() throws Exception {
        reject(flow.evaluate(bytes(input), bytes(result), null), SNAPSHOT_EVIDENCE, "SNAPSHOT_EVIDENCE_MISSING");
    }

    @Test void evidenceExpiresAtExactBoundary() throws Exception {
        trusted = attest(NOW.minusSeconds(1), NOW);
        reject(evaluate(), SNAPSHOT_EVIDENCE, "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY");
    }

    @Test void futureEvidenceRejected() throws Exception {
        trusted = attest(NOW.plusSeconds(1), NOW.plusSeconds(2));
        reject(evaluate(), SNAPSHOT_EVIDENCE, "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY");
    }

    @Test void recomputedHashesCannotReuseEvidenceFromOriginalRun() throws Exception {
        row(input, "/payload/run").put("runId", "901");
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
        reject(evaluate(), SNAPSHOT_EVIDENCE, "SNAPSHOT_EVIDENCE_MISMATCH");
    }

    @Test void wrongAttestedRevisionRejected() throws Exception {
        trusted = new SyntheticSnapshotEvidence(trusted.snapshotId(), trusted.snapshotHash(), trusted.inputHash(),
                "0".repeat(64), trusted.validFrom(), trusted.expiresAt());
        reject(evaluate(), SNAPSHOT_EVIDENCE, "SNAPSHOT_EVIDENCE_MISMATCH");
    }

    @Test void unknownInputVersion() throws Exception {
        input.put("contractVersion", "unknown");
        reject(evaluate(), INPUT, "UNSUPPORTED_CONTRACT");
    }

    @Test void unknownCapability() throws Exception {
        array(input, "/payload/run/requiredCapabilities").add("SYN-UNKNOWN");
        reject(evaluate(), INPUT, "UNSUPPORTED_CAPABILITY");
    }

    @Test void unsupportedExecutionMode() throws Exception {
        row(input, "/payload").put("executionMode", "RESCHEDULE");
        reject(evaluate(), INPUT, "UNSUPPORTED_CAPABILITY");
    }

    @Test void rejectsNonSyntheticInput() throws Exception {
        row(input, "/payload").put("dataClass", "PRODUCTION");
        reject(evaluate(), INPUT, "NON_SYNTHETIC_DATA_REJECTED");
    }

    @Test void unknownResultField() throws Exception {
        result.put("extra", "rejected");
        reject(evaluate(), RESULT, "UNKNOWN_FIELD");
    }

    @Test void unknownResultStatus() throws Exception {
        result.put("resultStatus", "UNSUPPORTED");
        reject(evaluate(), RESULT, "VALUE_INVALID");
    }

    @Test void foreignDiagnosticShape() throws Exception {
        row(result, "/solver/diagnostics").putObject("terminationEvidence");
        var verdict = evaluate();
        assertEquals(REJECTED, verdict.decision());
        assertEquals(RESULT, verdict.stage());
    }

    private SyntheticSnapshotEvidence attest(Instant validFrom, Instant expiresAt) {
        return new SyntheticSnapshotEvidence(input.get("snapshotId").asText(), input.get("snapshotHash").asText(),
                input.get("inputHash").asText(), SchedulerContractHashes.baseRevisionHash(input.get("payload")),
                validFrom, expiresAt);
    }

    private void rebindFixture() {
        input.put("snapshotHash", SchedulerContractHashes.snapshotHash(input.get("payload")));
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
        result.set("snapshotHash", input.get("snapshotHash"));
        result.set("inputHash", input.get("inputHash"));
        // This test creates and attests known synthetic facts. Real callers must not attest arbitrary submitted JSON.
        trusted = attest(NOW.minusSeconds(1), NOW.plusSeconds(1));
    }

    private OfflineSchedulerContractFlow.Verdict evaluate() throws Exception {
        return flow.evaluate(bytes(input), bytes(result), trusted);
    }

    private static void reject(OfflineSchedulerContractFlow.Verdict verdict,
                               OfflineSchedulerContractFlow.Stage stage, String code) {
        assertEquals(REJECTED, verdict.decision());
        assertEquals(stage, verdict.stage());
        assertEquals(code, verdict.code());
    }

    private byte[] bytes(ObjectNode tree) throws Exception {
        return mapper.writeValueAsBytes(tree);
    }

    private static ObjectNode row(ObjectNode tree, String path) {
        return (ObjectNode) tree.at(path);
    }

    private static ArrayNode array(ObjectNode tree, String path) {
        return (ArrayNode) tree.at(path);
    }
}
