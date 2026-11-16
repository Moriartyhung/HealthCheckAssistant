package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static com.healthcheckassistant.v2.scheduling.contract.OfflineSolverFlow.Status.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in cross-language test. All normal replies are produced by the pinned Python CLI. */
@EnabledIfSystemProperty(named = "scheduler.cpsat.python", matches = ".+")
class RealPythonCpsatIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration BUDGET = Duration.ofSeconds(25);
    private static final PythonSubprocessSolverAdapter.Limits LIMITS =
            new PythonSubprocessSolverAdapter.Limits(100_000, 100_000, 32_000);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    @TempDir Path temporary;
    private ObjectNode input;
    private Path python;
    private Path prototype;

    @BeforeEach void prepare() throws Exception {
        python = Path.of(System.getProperty("scheduler.cpsat.python"));
        prototype = Path.of(System.getProperty("scheduler.cpsat.prototype"));
        input = (ObjectNode) JSON.readTree(Files.readAllBytes(
                SharedFixtureContractTest.ROOT.resolve("F01/normal.json")));
        assertEquals("SYNTHETIC", input.at("/payload/dataClass").asText());
        assertTrue(Files.isRegularFile(python));
        assertTrue(Files.isRegularFile(prototype.resolve("src/hc_sched/v02/cli.py")));
    }

    @AfterEach void closeWorker() {
        worker.shutdownNow();
    }

    @Test void realCliF01RoundTrip() throws Exception {
        byte[] expected = SchedulerContractHashes.canonical(input);
        var response = new AtomicReference<byte[]>();
        var cli = cli();
        var outcome = execute((bytes, budget) -> {
            assertArrayEquals(expected, bytes);
            byte[] original = bytes.clone();
            var stdout = cli.solve(bytes, budget);
            assertArrayEquals(original, bytes);
            response.set(stdout.clone());
            return stdout;
        }, BUDGET);
        assertEquals(ACCEPTED, outcome.status(), outcome.code());
        assertArrayEquals(response.get(), outcome.resultJson());
        JsonNode result = result(outcome);
        assertEquals("OPTIMAL", result.path("resultStatus").asText());
        assertEquals("CP-SAT", result.at("/solver/engine").asText());
        assertEquals("9.15.6755", result.at("/solver/engineVersion").asText());
        assertEquals("PROVEN_OPTIMAL", result.at("/solver/terminationReason").asText());
        assertEquals("270", result.at("/solver/objectiveValue").asText());
        assertEquals("270", result.at("/solver/bestBound").asText());
        assertEquals(0, new java.math.BigDecimal(result.at("/solver/relativeGap").asText()).signum());
        assertEquals("PASSED", result.at("/pythonCheck/status").asText());
        assertTrue(result.at("/solver/diagnostics/wallTimeSec").isTextual());
        System.out.printf("CP-SAT F01 %s objective=%s bound=%s gap=%s wall=%s deterministic=%s Java=%s%n",
                result.path("resultStatus").asText(), result.at("/solver/objectiveValue").asText(),
                result.at("/solver/bestBound").asText(), result.at("/solver/relativeGap").asText(),
                result.at("/solver/diagnostics/wallTimeSec").asText(),
                result.at("/solver/diagnostics/deterministicTime").asText(), outcome.status());
    }

    @Test void realCpsatInfeasibleIsNotAccepted() throws Exception {
        // Each 105s task fits alone. The two tasks of this visit cannot both fit in 150s.
        ((ObjectNode) input.at("/payload/visits/0")).put("dueSec", 150);
        for (var candidate : input.at("/payload/candidates")) {
            ((ObjectNode) candidate).put("latestEndSec", 150);
        }
        refreshHashes();
        var outcome = execute(cli(), BUDGET);
        assertEquals(RESULT_REJECTED, outcome.status(), outcome.code());
        assertEquals("RESULT_NOT_ACCEPTED", outcome.code());
        var result = result(outcome);
        assertEquals("INFEASIBLE", result.at("/solver/solveStatus").asText());
        assertEquals("PROVEN_INFEASIBLE", result.at("/solver/terminationReason").asText());
        assertEquals("NOT_RUN", result.at("/pythonCheck/status").asText());
        assertTrue(result.path("assignments").isEmpty());
    }

    @Test void unknownAfterRealSolveInjectedThroughPythonRunner() throws Exception {
        var outcome = execute(probe("""
                def unknown(cp, model):
                    ran = run_cp_sat(cp, model)
                    return SolverRun("UNKNOWN", None, None, None, ran.wall_time, ran.deterministic_time)
                outcome = solve_bytes(data, runner=unknown)
                """), BUDGET);
        assertEquals(RESULT_REJECTED, outcome.status(), outcome.code());
        assertEquals("RESULT_NOT_ACCEPTED", outcome.code());
        assertEquals("UNKNOWN", result(outcome).path("resultStatus").asText());
        assertEquals("UNSPECIFIED", result(outcome).at("/solver/terminationReason").asText());
    }

    @Test void pythonCheckerRejectsTamperedRealSolution() throws Exception {
        var outcome = execute(probe("""
                def tamper(result):
                    second = sorted(result["assignments"], key=lambda a: int(a["orderNo"]))[1]
                    second["startSec"] -= 1
                    second["endSec"] -= 1
                outcome = solve_bytes(data, tamper=tamper)
                """), BUDGET);
        assertEquals(RESULT_REJECTED, outcome.status(), outcome.code());
        assertEquals("PYTHON_CHECK_FAILED", outcome.code());
        assertEquals("CHECK_FAILED", result(outcome).path("resultStatus").asText());
        assertEquals("FAILED", result(outcome).at("/pythonCheck/status").asText());
        assertTrue(result(outcome).path("assignments").isEmpty());
    }

    @Test void actualCliExitTwoIsAnExecutionError() {
        var cli = cli();
        var outcome = execute((bytes, budget) -> cli.solve(new byte[] {'{'}, budget), BUDGET);
        assertEquals(SOLVER_FAILED, outcome.status());
        assertEquals("SOLVER_NONZERO_EXIT", outcome.code());
        assertFalse(outcome.resultReturned());
    }

    @Test void deadlineDuringCliLaunchOrSolve() {
        var outcome = execute(cli(), Duration.ofMillis(1));
        assertEquals(SOLVER_TIMEOUT, outcome.status());
        assertFalse(outcome.resultReturned());
    }

    @Test void rejectsBrokenBindingAndIncompleteActualReply() throws Exception {
        byte[] actual = cli().solve(SchedulerContractHashes.canonical(input), BUDGET);
        ObjectNode baseline = (ObjectNode) JSON.readTree(actual);
        for (String hash : new String[] {"inputHash", "snapshotHash"}) {
            var bad = baseline.deepCopy().put(hash, "0".repeat(64));
            assertRejected(bad, "RESULT_BINDING_MISMATCH");
        }
        var wrongRun = baseline.deepCopy();
        ((ObjectNode) wrongRun.get("run")).put("runId", "901");
        assertRejected(wrongRun, "RESULT_BINDING_MISMATCH");
        var wrongRevision = baseline.deepCopy();
        ((ObjectNode) wrongRevision.get("run")).put("baseRevisionHash", "0".repeat(64));
        assertRejected(wrongRevision, "BASE_REVISION_HASH_MISMATCH");
        var incomplete = baseline.deepCopy();
        incomplete.remove("assignments");
        assertRejected(incomplete, "MISSING_FACT");
        var truncated = execute((bytes, budget) -> java.util.Arrays.copyOf(actual, actual.length - 1), BUDGET);
        assertEquals(INVALID_RESULT_JSON, truncated.status());
    }

    @Test void javaRechecksHardConstraintsOnRealReply() throws Exception {
        var rule = (ObjectNode) input.at("/payload/constraints/0");
        rule.put("minLagSec", 10);
        refreshHashes();
        var reply = (ObjectNode) JSON.readTree(cli().solve(SchedulerContractHashes.canonical(input), BUDGET));
        assertEquals("PASSED", reply.at("/pythonCheck/status").asText());
        var second = (ObjectNode) reply.at("/assignments/1");
        long start = reply.at("/assignments/0/endSec").asLong() + 9;
        second.put("startSec", start).put("endSec", start + 105);
        // Keep all bindings and PASSED. The claimed schedule is feasible in shape but violates HARD lag.
        reply.put("resultStatus", "FEASIBLE");
        ((ObjectNode) reply.get("solver")).put("solveStatus", "FEASIBLE").put("terminationReason", "UNSPECIFIED");
        assertRejected(reply, "HARD_PRECEDENCE");
    }

    private void assertRejected(ObjectNode response, String code) {
        byte[] prepared = SchedulerContractHashes.canonical(response);
        var outcome = execute((bytes, budget) -> prepared, BUDGET);
        assertEquals(RESULT_REJECTED, outcome.status(), outcome.code());
        assertEquals(code, outcome.code());
        assertArrayEquals(prepared, outcome.resultJson());
    }

    private JsonNode result(OfflineSolverFlow.Outcome outcome) throws Exception {
        var result = JSON.readTree(outcome.resultJson());
        assertEquals("NOT_PUBLISHED", result.path("publishStatus").asText());
        return result;
    }

    private SolverAdapter cli() {
        return PythonSubprocessSolverAdapter.module(python, prototype, "hc_sched.v02.cli", LIMITS);
    }

    private SolverAdapter probe(String injection) throws Exception {
        // A private Java-owned fault probe. The upstream Python tree remains byte-for-byte intact.
        Path script = temporary.resolve("bridge_probe.py");
        Files.writeString(script, """
                import json
                import sys
                from hc_sched.v02.solve import SolverRun, run_cp_sat, solve_bytes
                data = sys.stdin.buffer.read()
                """ + injection + """
                for diagnostic in outcome.diagnostics:
                    print(json.dumps(diagnostic, ensure_ascii=True), file=sys.stderr)
                if outcome.result is not None:
                    sys.stdout.buffer.write(json.dumps(outcome.result, ensure_ascii=False,
                        separators=(",", ":")).encode("utf-8"))
                sys.exit(outcome.exit_code)
                """);
        return PythonSubprocessSolverAdapter.script(python, temporary, script, LIMITS);
    }

    private void refreshHashes() {
        input.put("snapshotHash", SchedulerContractHashes.snapshotHash(input.get("payload")));
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
    }

    private OfflineSolverFlow.Outcome execute(SolverAdapter adapter, Duration budget) {
        var now = Instant.parse("2099-01-02T00:00:00Z");
        var payload = (ObjectNode) input.get("payload");
        var evidence = new SyntheticSnapshotEvidence(input.get("snapshotId").asText(),
                input.get("snapshotHash").asText(), input.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(payload), now.minusSeconds(1), now.plusSeconds(1));
        var flow = new OfflineSolverFlow(Clock.fixed(now, ZoneOffset.UTC),
                id -> id.equals(evidence.snapshotId())
                        ? Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)) : Optional.empty(),
                SyntheticSelectionEvidence.unavailable(), adapter, worker);
        return flow.solve(new SyntheticSnapshotProjection(input.get("correlationId").asText(),
                evidence.snapshotId(), payload), budget);
    }
}
