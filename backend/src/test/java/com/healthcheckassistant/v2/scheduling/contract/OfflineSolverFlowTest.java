package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.healthcheckassistant.v2.scheduling.contract.OfflineSolverFlow.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class OfflineSolverFlowTest {
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Duration BUDGET = Duration.ofSeconds(5);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicReference<SyntheticSnapshotSource.Attestation> current = new AtomicReference<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private ObjectNode input;
    private ObjectNode result;
    private byte[] rawResult;

    @BeforeEach
    void loadFixture() throws IOException {
        var directory = SharedFixtureContractTest.ROOT;
        input = (ObjectNode) mapper.readTree(Files.readAllBytes(directory.resolve("F01/normal.json")));
        rawResult = Files.readAllBytes(directory.resolve("F01/result-feasible.json"));
        result = (ObjectNode) mapper.readTree(rawResult);
        assertEquals("SYNTHETIC", input.at("/payload/dataClass").asText());
        assertEquals("SYN-ILLUSTRATION-NOT-EXECUTED", result.at("/solver/engineVersion").asText());
        pinInput();
    }

    @AfterEach
    void stopWorker() {
        executor.shutdownNow();
    }

    @Test void f01IsIndependentlyAcceptedAndStillUnpublished() throws Exception {
        byte[] expectedInput = SchedulerContractHashes.canonical(input);
        var stub = new SyntheticHandAuthoredSolverStub(rawResult);
        var outcome = execute((json, budget) -> {
            assertArrayEquals(expectedInput, json);
            assertEquals(BUDGET, budget);
            json[0] = 0; // A caller-provided implementation only holds a defensive copy.
            return stub.solve(json, budget);
        });
        assertEquals(ACCEPTED, outcome.status());
        assertEquals(OfflineSchedulerContractFlow.Decision.ACCEPTED, outcome.verdict().decision());
        var returned = outcome.resultJson();
        assertArrayEquals(rawResult, returned);
        returned[0] = 0;
        assertArrayEquals(rawResult, outcome.resultJson());
        var parsed = mapper.readTree(outcome.resultJson());
        assertEquals("FEASIBLE", parsed.get("resultStatus").asText());
        assertEquals("NOT_PUBLISHED", parsed.get("publishStatus").asText());
    }

    @Test void unsupportedResultVersion() {
        result.put("contractVersion", "unknown");
        check(execute(stub()), UNSUPPORTED_RESULT_CONTRACT, "UNSUPPORTED_CONTRACT", true);
    }

    @Test void resultBoundToWrongRun() {
        row(result, "/run").put("runId", "901");
        check(execute(stub()), RESULT_REJECTED, "RESULT_BINDING_MISMATCH", true);
    }

    @Test void wrongInputHashInResult() {
        result.put("inputHash", "0".repeat(64));
        check(execute(stub()), RESULT_REJECTED, "RESULT_BINDING_MISMATCH", true);
    }

    @Test void malformedResultJsonRetainedExactly() {
        byte[] broken = utf8("{");
        var outcome = execute(new SyntheticHandAuthoredSolverStub(broken));
        check(outcome, INVALID_RESULT_JSON, "INVALID_JSON", true);
        assertArrayEquals(broken, outcome.resultJson());
    }

    @Test void solverReturnsNoResponse() {
        check(execute((bytes, budget) -> null), EMPTY_RESPONSE, "SOLVER_EMPTY_RESPONSE", false);
    }

    @Test void solverReturnsOnlyJsonWhitespace() {
        byte[] whitespace = utf8(" \t\r\n");
        var outcome = execute(new SyntheticHandAuthoredSolverStub(whitespace));
        check(outcome, EMPTY_RESPONSE, "SOLVER_EMPTY_RESPONSE", true);
        assertArrayEquals(whitespace, outcome.resultJson());
    }

    @Test void solverUnavailable() {
        check(execute((bytes, budget) -> { throw new SolverAdapter.Unavailable(); }),
                SOLVER_UNAVAILABLE, "SOLVER_UNAVAILABLE", false);
    }

    @Test void transportFailure() {
        check(execute((bytes, budget) -> { throw new IOException("transport detail"); }),
                SOLVER_FAILED, "SOLVER_TRANSPORT_FAILED", false);
    }

    @Test void executionFailure() {
        check(execute((bytes, budget) -> { throw new IllegalStateException("execution detail"); }),
                SOLVER_FAILED, "SOLVER_EXECUTION_FAILED", false);
    }

    @Test void adapterSignalsTimeout() {
        check(execute((bytes, budget) -> { throw new TimeoutException(); }),
                SOLVER_TIMEOUT, "SOLVER_TIMEOUT", false);
    }

    @Test void coordinatorBoundsWaitForAdapterThatDoesNotReturn() {
        var latch = new CountDownLatch(1);
        var flow = flow((bytes, budget) -> {
            latch.await();
            return rawResult;
        });
        var outcome = flow.solve(projection(), Duration.ofMillis(25));
        check(outcome, SOLVER_TIMEOUT, "SOLVER_TIMEOUT", false);
    }

    @Test void feasibleAndPythonPassedButHardConstraintFails() {
        row(input, "/payload/constraints/0").put("minLagSec", 56);
        pinInput();
        result.set("snapshotHash", input.get("snapshotHash"));
        result.set("inputHash", input.get("inputHash"));
        var outcome = execute(stub());
        check(outcome, RESULT_REJECTED, "HARD_PRECEDENCE", true);
        assertEquals(OfflineSchedulerContractFlow.Stage.JAVA_VERIFICATION, outcome.verdict().stage());
    }

    @Test void stubCannotPreAcceptResult() {
        result.put("acceptanceStatus", "ACCEPTED");
        check(execute(stub()), RESULT_REJECTED, "RESULT_NOT_ACCEPTED", true);
    }

    @Test void stubCannotPublishResult() {
        result.put("publishStatus", "PUBLISHED");
        check(execute(stub()), RESULT_REJECTED, "RESULT_NOT_ACCEPTED", true);
    }

    @Test void revokedEvidenceAfterSolverBlocksAcceptance() {
        check(execute((bytes, budget) -> {
            current.updateAndGet(old -> new SyntheticSnapshotSource.Attestation(old.evidence(), true));
            return rawResult;
        }), SNAPSHOT_REJECTED, "SNAPSHOT_EVIDENCE_REVOKED", true);
    }

    @Test void expiredEvidenceBlocksAcceptance() {
        check(execute((bytes, budget) -> {
            var old = current.get().evidence();
            current.set(new SyntheticSnapshotSource.Attestation(new SyntheticSnapshotEvidence(
                    old.snapshotId(), old.snapshotHash(), old.inputHash(), old.baseRevisionHash(),
                    old.validFrom(), NOW), false));
            return rawResult;
        }), SNAPSHOT_REJECTED, "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY", true);
    }

    @Test void missingTrustedEvidenceStopsBeforeCallingStub() {
        current.set(null);
        check(execute((bytes, budget) -> fail("Solver must not run without attestation")),
                SNAPSHOT_REJECTED, "SNAPSHOT_EVIDENCE_MISSING", false);
    }

    private OfflineSolverFlow.Outcome execute(SolverAdapter adapter) {
        return flow(adapter).solve(projection(), BUDGET);
    }

    private OfflineSolverFlow flow(SolverAdapter adapter) {
        return new OfflineSolverFlow(CLOCK, id -> Optional.ofNullable(current.get())
                .filter(a -> a.evidence().snapshotId().equals(id)),
                SyntheticSelectionEvidence.unavailable(), adapter, executor);
    }

    private SyntheticSnapshotProjection projection() {
        return new SyntheticSnapshotProjection(input.get("correlationId").asText(),
                input.get("snapshotId").asText(), row(input, "/payload"));
    }

    private void pinInput() {
        var payload = input.get("payload");
        input.put("snapshotHash", SchedulerContractHashes.snapshotHash(payload));
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
        current.set(new SyntheticSnapshotSource.Attestation(new SyntheticSnapshotEvidence(
                input.get("snapshotId").asText(), input.get("snapshotHash").asText(), input.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(payload), NOW.minusSeconds(1), NOW.plusSeconds(1)), false));
    }

    private SolverAdapter stub() {
        return new SyntheticHandAuthoredSolverStub(SchedulerContractHashes.canonical(result));
    }

    private static ObjectNode row(ObjectNode root, String path) {
        return (ObjectNode) root.at(path);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void check(OfflineSolverFlow.Outcome outcome, OfflineSolverFlow.Status status,
                              String code, boolean returned) {
        assertEquals(status, outcome.status());
        assertEquals(code, outcome.code());
        assertEquals(returned, outcome.resultReturned());
    }
}
