package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in single-worker benchmark. Only aggregate measurements leave the process. */
@EnabledIfSystemProperty(named = "scheduler.benchmark", matches = "smoke|full|comparison")
class SyntheticCpsatBenchmarkTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROTOTYPE_COMMIT = "daed618c771807c2d51896226f9ced43f5cca4b9";
    private static final Duration SETUP_BUDGET = Duration.ofSeconds(30);
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");
    private static final int[] BUDGETS = {5, 10, 30, 60};
    private static final int[] SIZES = {5, 10, 20, 30, 50, 100};

    @Test void syntheticPerformanceBaseline() throws Exception {
        String mode = System.getProperty("scheduler.benchmark");
        Path python = Path.of(System.getProperty("scheduler.cpsat.python"));
        Path directory = Path.of("src", "test", "benchmark").toAbsolutePath();
        var exchange = PythonSubprocessSolverAdapter.script(python, directory, Path.of("benchmark.py"),
                new PythonSubprocessSolverAdapter.Limits(8_388_608, 8_388_608, 64_000));
        var environment = (ObjectNode) call(exchange, JSON.createObjectNode().put("action", "environment"));
        assertEquals("9.15.6755", environment.path("ortools").asText());
        environment.put("record", "environment").put("prototypeCommit", PROTOTYPE_COMMIT)
                .put("baselineCommit", "8213c5c").put("generatorVersion", "SYN-BENCH-R1")
                .put("dataSeed", 20261118).put("solverSeed", 1).put("workers", 1)
                .put("java", System.getProperty("java.version")).put("mode", mode);
        if (mode.equals("comparison")) environment.put("comparisonWorkers", 2);
        var template = (ObjectNode) JSON.readTree(Files.readAllBytes(
                SharedFixtureContractTest.ROOT.resolve("F01/normal.json")));
        Path output = Path.of(System.getProperty("scheduler.benchmark.output",
                "target/synthetic-cpsat-benchmark.jsonl")).toAbsolutePath();
        Files.createDirectories(output.getParent());
        var worker = Executors.newSingleThreadExecutor();
        try (var rows = Files.newBufferedWriter(output)) {
            write(rows, environment);
            if (mode.equals("smoke")) {
                run(rows, exchange, worker, template, "normal", 5, 5);
            } else if (mode.equals("comparison")) {
                for (int budget : BUDGETS) {
                    run(rows, exchange, worker, template, "historical", 20, budget);
                }
                run(rows, exchange, worker, template, "historical-w2", 20, 10);
            } else {
                for (int size : SIZES) {
                    for (int budget : BUDGETS) {
                        run(rows, exchange, worker, template, "normal", size, budget);
                    }
                }
                for (String scenario : List.of("clustered", "popular", "tight")) {
                    for (int budget : BUDGETS) {
                        run(rows, exchange, worker, template, scenario, 20, budget);
                    }
                }
                for (int budget : BUDGETS) {
                    run(rows, exchange, worker, template, "historical", 20, budget);
                }
            }
            run(rows, exchange, worker, template, "infeasible", 5, 5);
        } finally {
            worker.shutdownNow();
        }
    }

    private void run(BufferedWriter rows, SolverAdapter exchange, ExecutorService worker, ObjectNode template,
                     String scenario, int size, int budgetSec) throws Exception {
        var input = scenario.startsWith("historical")
                ? historical(template, size, budgetSec, scenario.equals("historical-w2") ? 2 : 1)
                : generated(exchange, template, scenario, size, budgetSec);
        var payload = (ObjectNode) input.get("payload");
        assertEquals("SYNTHETIC", payload.path("dataClass").asText());
        assertEquals("INITIAL_PENDING_ONLY", payload.path("executionMode").asText());
        var evidence = new SyntheticSnapshotEvidence(input.get("snapshotId").asText(),
                input.get("snapshotHash").asText(), input.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(payload), NOW.minusSeconds(1), NOW.plusSeconds(1));
        var metrics = new AtomicReference<JsonNode>();
        SolverAdapter instrumented = (bytes, budget) -> {
            assertArrayEquals(SchedulerContractHashes.canonical(input), bytes);
            var measured = JSON.readTree(exchange.solve(bytes, budget));
            metrics.set(measured.get("metrics"));
            return JSON.writeValueAsBytes(measured.get("result"));
        };
        var flow = new OfflineSolverFlow(Clock.fixed(NOW, ZoneOffset.UTC),
                id -> id.equals(evidence.snapshotId())
                        ? Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)) : Optional.empty(),
                SyntheticSelectionEvidence.unavailable(), instrumented, worker);
        long start = System.nanoTime();
        var verdict = flow.solve(new SyntheticSnapshotProjection(input.get("correlationId").asText(),
                evidence.snapshotId(), payload), Duration.ofSeconds(budgetSec + 30L));
        double roundTripSeconds = (System.nanoTime() - start) / 1e9;
        var reply = verdict.resultReturned() ? JSON.readTree(verdict.resultJson()) : JSON.nullNode();
        var solver = reply.path("solver");
        var status = solver.path("solveStatus").asText();
        var row = JSON.createObjectNode().put("record", "run").put("scenario", scenario)
                .put("scenarioId", payload.path("scenarioId").asText()).put("visits", size)
                .put("checkpoints", payload.path("stations").size()).put("examTypes", payload.path("exams").size())
                .put("timeLimitSec", budgetSec).put("inputHash", evidence.inputHash())
                .put("snapshotHash", evidence.snapshotHash()).put("javaStatus", verdict.status().name())
                .put("javaCode", verdict.code()).put("roundTripSec", roundTripSeconds);
        row.set("solverStatus", solver.path("solveStatus"));
        row.set("resultStatus", reply.path("resultStatus"));
        row.set("terminationReason", solver.path("terminationReason"));
        row.set("publishStatus", reply.path("publishStatus"));
        row.set("pythonCheck", reply.at("/pythonCheck/status"));
        row.set("objective", solver.path("objectiveValue"));
        row.set("bound", solver.path("bestBound"));
        row.set("gap", solver.path("relativeGap"));
        row.set("solverWallSec", solver.at("/diagnostics/wallTimeSec"));
        row.set("deterministicTime", solver.at("/diagnostics/deterministicTime"));
        row.set("limits", solver.at("/diagnostics/limits"));
        row.set("model", metrics.get());
        boolean solved = status.equals("OPTIMAL") || status.equals("FEASIBLE");
        boolean checkerFailed = reply.path("resultStatus").asText().equals("CHECK_FAILED");
        row.put("nearSolverBudget", (status.equals("FEASIBLE") || status.equals("UNKNOWN"))
                && solver.at("/diagnostics/wallTimeSec").asDouble() >= budgetSec * 0.98);
        if (verdict.status() == OfflineSolverFlow.Status.ACCEPTED) {
            long makespan = 0;
            for (var assignment : reply.path("assignments")) {
                makespan = Math.max(makespan, assignment.path("endSec").asLong());
            }
            row.put("makespanSec", makespan);
        } else {
            row.putNull("makespanSec");
        }
        write(rows, row);
        System.out.printf("benchmark %s n=%d budget=%ds solver=%s objective=%s bound=%s gap=%s Java=%s%n",
                scenario, size, budgetSec, status, row.path("objective"), row.path("bound"),
                row.path("gap"), verdict.status());

        assertEquals("NOT_PUBLISHED", reply.path("publishStatus").asText(), row::toString);
        assertTrue(metrics.get().path("modelVariables").asInt() > 0, row::toString);
        if (checkerFailed && (size == 100 || scenario.equals("historical-w2")) && solved) {
            assertEquals("FAILED", row.path("pythonCheck").asText(), row::toString);
            assertEquals(OfflineSolverFlow.Status.RESULT_REJECTED, verdict.status(), row::toString);
            assertEquals("PYTHON_CHECK_FAILED", verdict.code(), row::toString);
            assertTrue(reply.path("assignments").isEmpty(), row::toString);
            return;
        }
        assertEquals(status, reply.path("resultStatus").asText(), row::toString);
        if (scenario.equals("infeasible")) {
            assertEquals("INFEASIBLE", status, row::toString);
            assertEquals("PROVEN_INFEASIBLE", solver.path("terminationReason").asText(), row::toString);
        } else {
            assertTrue(solved || status.equals("UNKNOWN"), row::toString);
        }
        if (solved) {
            assertEquals(OfflineSolverFlow.Status.ACCEPTED, verdict.status(), row::toString);
            assertTrue(metrics.get().path("firstFeasibleSec").isNumber(), row::toString);
        } else {
            assertEquals(OfflineSolverFlow.Status.RESULT_REJECTED, verdict.status(), row::toString);
            assertEquals("RESULT_NOT_ACCEPTED", verdict.code(), row::toString);
        }
    }

    private static ObjectNode historical(ObjectNode template, int size, int budget, int workers) {
        var input = SyntheticCpsatCohort.fromF01(template, size);
        ((ObjectNode) input.at("/payload/run/solverLimits")).put("wallTimeSec", budget).put("numWorkers", workers);
        input.put("snapshotHash", SchedulerContractHashes.snapshotHash(input.get("payload")));
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
        return input;
    }

    private ObjectNode generated(SolverAdapter exchange, ObjectNode template, String scenario, int size, int budget)
            throws Exception {
        var request = JSON.createObjectNode().put("action", "generate").put("scenario", scenario)
                .put("visits", size).put("budgetSec", budget);
        request.set("template", template);
        return (ObjectNode) call(exchange, request);
    }

    private JsonNode call(SolverAdapter exchange, ObjectNode request) throws Exception {
        return JSON.readTree(exchange.solve(JSON.writeValueAsBytes(request), SETUP_BUDGET));
    }

    private static void write(BufferedWriter rows, ObjectNode row) throws Exception {
        rows.write(JSON.writeValueAsString(row));
        rows.newLine();
        rows.flush();
    }
}
