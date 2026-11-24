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

    @Test void realSolveWithInconsistentReportedObjectiveIsRejected() throws Exception {
        var outcome = execute(probe("""
                def mismatched_objective(cp, model):
                    run = run_cp_sat(cp, model)
                    run.objective_value += 2
                    return run
                outcome = solve_bytes(data, runner=mismatched_objective)
                """), BUDGET);
        assertEquals(RESULT_REJECTED, outcome.status(), outcome.code());
        assertEquals("PYTHON_CHECK_FAILED", outcome.code());
        var reply = result(outcome);
        assertEquals("CHECK_FAILED", reply.path("resultStatus").asText());
        assertEquals("OPTIMAL", reply.at("/solver/solveStatus").asText());
        assertTrue(reply.path("assignments").isEmpty());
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

    @Test void realCpsatFivePeople() throws Exception {
        cohort(5);
        solveCohort(5);
    }

    @Test void realCpsatTwentyPeople() throws Exception {
        cohort(20);
        solveCohort(20);
    }

    @Test void demoFixtureHasKnownOptimumAndJavaRechecksWindow() throws Exception {
        loadDemo();
        var outcome = execute(demoSolver(), BUDGET, demoSelection());
        assertEquals(ACCEPTED, outcome.status(), outcome.code());
        var reply = (ObjectNode) result(outcome);
        assertEquals("OPTIMAL", reply.path("resultStatus").asText());
        assertEquals("405", reply.at("/solver/objectiveValue").asText());
        assertEquals("405", reply.at("/solver/bestBound").asText());
        assertEquals("PASSED", reply.at("/pythonCheck/status").asText());
        assertEquals(3, reply.path("assignments").size());
        assertDemoAssignment(reply, "40", "6", 0, 105);
        assertDemoAssignment(reply, "41", "7", 150, 255);
        assertDemoAssignment(reply, "43", "6", 105, 210);
        assertEquals("42", reply.at("/omissions/0/taskId").asText());

        // Keep the original bindings and PASSED claim while exceeding station 6's closing time.
        move(assignment(reply, "43"), 106);
        var rejected = execute((bytes, budget) -> SchedulerContractHashes.canonical(reply), BUDGET, demoSelection());
        assertEquals(RESULT_REJECTED, rejected.status());
        assertEquals("ASSIGNMENT_WINDOW", rejected.code());
    }

    @Test void demoFixtureWithoutVerifiedSelectionNeverCallsSolver() throws Exception {
        loadDemo();
        var outcome = execute((bytes, budget) -> fail("Unverified selection reached CP-SAT"), BUDGET);
        assertEquals(SNAPSHOT_REJECTED, outcome.status());
        assertEquals("SELECTION_EVIDENCE_UNVERIFIED", outcome.code());
        assertFalse(outcome.resultReturned());
    }

    private void loadDemo() throws Exception {
        try (var fixture = getClass().getResourceAsStream("/scheduler-demo/synthetic-initial-demo.json")) {
            assertNotNull(fixture);
            input = (ObjectNode) JSON.readTree(fixture);
        }
    }

    private static SyntheticSelectionEvidence demoSelection() {
        return (task, ref) -> "41".equals(task) && "SYN-DEMO-SELECT-41-R1".equals(ref);
    }

    private SolverAdapter demoSolver() throws Exception {
        return probe("""
                from hc_sched.v02.validate import SyntheticSelectionEvidence
                evidence = SyntheticSelectionEvidence({"41": "SYN-DEMO-SELECT-41-R1"})
                outcome = solve_bytes(data, selection_evidence=evidence)
                """);
    }

    private static void assertDemoAssignment(ObjectNode result, String taskId, String checkpointId,
                                             long start, long end) {
        var row = assignment(result, taskId);
        assertEquals(checkpointId, row.path("checkpointId").asText());
        assertEquals(start, row.path("startSec").asLong());
        assertEquals(end, row.path("endSec").asLong());
    }

    @Test void cohortVerifierRejectsFourCorruptionsOfARealReply() throws Exception {
        cohort(5);
        var actual = solveCohort(5);
        var capacity = actual.deepCopy();
        var first = assignment(capacity, "2000");
        var otherAtSameStation = assignment(capacity, "2003");
        long simultaneous = Math.max(first.get("startSec").asLong(), otherAtSameStation.get("startSec").asLong());
        move(first, simultaneous);
        move(otherAtSameStation, simultaneous);
        assertRejected(capacity, "STATION_CAPACITY_EXCEEDED");

        // Reposition the first route after all others to isolate overlap, travel and HARD lag.
        long isolated = 1 + java.util.stream.StreamSupport.stream(
                actual.path("assignments").spliterator(), false)
                .mapToLong(a -> a.get("endSec").asLong()).max().orElseThrow();
        assertTrue(isolated + 300 <= 3600);
        assertRouteRejected(actual, isolated, -1, "VISIT_OVERLAP");
        assertRouteRejected(actual, isolated, 44, "ADJACENT_TRAVEL_INSUFFICIENT");
        assertRouteRejected(actual, isolated, 45, "HARD_PRECEDENCE");
    }

    private void assertRouteRejected(ObjectNode actual, long start, long gap, String code) {
        var copy = actual.deepCopy();
        move(assignment(copy, "2000"), start);
        move(assignment(copy, "2001"), start + 105 + gap);
        assertRejected(copy, code);
    }

    private static ObjectNode assignment(ObjectNode result, String id) {
        for (var assignment : result.path("assignments")) {
            if (assignment.path("taskId").asText().equals(id)) return (ObjectNode) assignment;
        }
        throw new AssertionError("Missing assignment " + id);
    }

    private static void move(ObjectNode assignment, long start) {
        long duration = assignment.get("endSec").asLong() - assignment.get("startSec").asLong();
        assignment.put("startSec", start).put("endSec", start + duration);
    }

    private void cohort(int people) {
        input = SyntheticCpsatCohort.fromF01(input, people);
        refreshHashes();
    }

    private ObjectNode solveCohort(int people) throws Exception {
        var outcome = execute(cli(), BUDGET);
        if (outcome.status() != ACCEPTED) {
            Path repro = Path.of("target", "cpsat-cohort-" + people + "-repro");
            Files.createDirectories(repro);
            Files.write(repro.resolve("input.json"), SchedulerContractHashes.canonical(input));
            if (outcome.resultReturned()) Files.write(repro.resolve("result.json"), outcome.resultJson());
            fail("Cohort " + people + ": " + outcome.status() + " " + outcome.code() + ", repro " + repro);
        }
        var result = (ObjectNode) result(outcome);
        assertEquals("PASSED", result.at("/pythonCheck/status").asText());
        assertEquals("CP-SAT", result.at("/solver/engine").asText());
        assertEquals("9.15.6755", result.at("/solver/engineVersion").asText());
        assertTrue(java.util.Set.of("OPTIMAL", "FEASIBLE").contains(result.path("resultStatus").asText()));
        assertEquals(people * 2, result.path("assignments").size());
        for (int index = 0; index < people; index++) {
            var first = assignment(result, Integer.toString(2000 + 2 * index));
            var second = assignment(result, Integer.toString(2001 + 2 * index));
            assertEquals(index % 2 == 0 ? "10" : "11", first.path("locationId").asText());
            assertEquals(index % 2 == 0 ? "11" : "10", second.path("locationId").asText());
            assertTrue(second.path("startSec").asLong() - first.path("endSec").asLong() >= 90);
        }
        var solver = result.path("solver");
        var objective = new java.math.BigDecimal(solver.get("objectiveValue").asText());
        var bound = new java.math.BigDecimal(solver.get("bestBound").asText());
        var gap = new java.math.BigDecimal(solver.get("relativeGap").asText());
        var wall = new java.math.BigDecimal(solver.at("/diagnostics/wallTimeSec").asText());
        assertTrue(bound.compareTo(objective) <= 0);
        assertTrue(gap.signum() >= 0);
        assertTrue(wall.signum() > 0);
        if (result.path("resultStatus").asText().equals("OPTIMAL")) {
            assertEquals(0, objective.compareTo(bound));
            assertEquals(0, gap.signum());
        }
        System.out.printf("CP-SAT cohort=%d %s objective=%s bound=%s gap=%s wall=%s Java=%s publish=%s%n",
                people, result.path("resultStatus").asText(), objective, bound, gap.toPlainString(), wall, outcome.status(),
                result.path("publishStatus").asText());
        return result;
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
        return execute(adapter, budget, SyntheticSelectionEvidence.unavailable());
    }

    private OfflineSolverFlow.Outcome execute(SolverAdapter adapter, Duration budget,
                                              SyntheticSelectionEvidence selectionEvidence) {
        var now = Instant.parse("2099-01-02T00:00:00Z");
        var payload = (ObjectNode) input.get("payload");
        var evidence = new SyntheticSnapshotEvidence(input.get("snapshotId").asText(),
                input.get("snapshotHash").asText(), input.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(payload), now.minusSeconds(1), now.plusSeconds(1));
        var flow = new OfflineSolverFlow(Clock.fixed(now, ZoneOffset.UTC),
                id -> id.equals(evidence.snapshotId())
                        ? Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)) : Optional.empty(),
                selectionEvidence, adapter, worker);
        return flow.solve(new SyntheticSnapshotProjection(input.get("correlationId").asText(),
                evidence.snapshotId(), payload), budget);
    }
}
