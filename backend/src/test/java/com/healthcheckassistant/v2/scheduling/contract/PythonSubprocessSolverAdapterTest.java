package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static com.healthcheckassistant.v2.scheduling.contract.OfflineSolverFlow.Status.*;
import static com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter.Failure.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.test.python", matches = ".+")
class PythonSubprocessSolverAdapterTest {
    private static final Duration BUDGET = Duration.ofSeconds(8);
    private static final PythonSubprocessSolverAdapter.Limits LIMITS =
            new PythonSubprocessSolverAdapter.Limits(1_000_000, 1_000_000, 120_000);
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path directory;
    private Path cwd;
    private Path python;
    private ObjectNode input;
    private ObjectNode result;
    private byte[] rawResult;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @BeforeEach void prepare() throws Exception {
        python = Path.of(System.getProperty("scheduler.test.python"))
                .toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(python), "Set -Dscheduler.test.python to the absolute Python executable path");
        cwd = Files.createDirectory(directory.resolve("synthetic path with spaces"));
        try (var script = getClass().getResourceAsStream("/synthetic_solver_stdio.py")) {
            Files.copy(script, cwd.resolve("synthetic_solver_stdio.py"));
        }
        var root = SharedFixtureContractTest.ROOT;
        input = (ObjectNode) JSON.readTree(Files.readAllBytes(root.resolve("F01/normal.json")));
        rawResult = Files.readAllBytes(root.resolve("F01/result-feasible.json"));
        result = (ObjectNode) JSON.readTree(rawResult);
        Files.write(cwd.resolve("result.json"), rawResult);
        mode("replay");
    }

    @AfterEach void stopExecutor() { executor.shutdownNow(); }

    @Test void f01HandAuthoredResultPassesIndependentJavaChecks() throws Exception {
        var outcome = run();
        assertEquals(ACCEPTED, outcome.status());
        assertArrayEquals(rawResult, outcome.resultJson());
        assertEquals("NOT_PUBLISHED", JSON.readTree(outcome.resultJson()).get("publishStatus").asText());
    }

    @Test void rawBytesSurviveStdinAndStdoutWithoutNormalization() throws Exception {
        mode("echo");
        byte[] bytes = "{ \"text\" : \"é\" }\r\n".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(bytes, adapter().solve(bytes, BUDGET));
    }

    @Test void moduleEntryAlsoWorksWithSeparatedStderr() throws Exception {
        Files.write(cwd.resolve("expected-input.json"), SchedulerContractHashes.canonical(input));
        var adapter = PythonSubprocessSolverAdapter.module(python, cwd, "synthetic_solver_stdio", LIMITS);
        assertArrayEquals(rawResult, adapter.solve(SchedulerContractHashes.canonical(input), BUDGET));
    }

    @Test void drainsStderrWhileSendingLargeStdin() throws Exception {
        mode("duplex");
        byte[] request = new byte[250_000];
        Files.write(cwd.resolve("expected-input.json"), request);
        assertArrayEquals(rawResult, adapter().solve(request, BUDGET));
    }

    @Test void nonzeroExitDoesNotReturnPartialStdout() throws Exception {
        mode("nonzero");
        var failure = assertThrows(PythonSubprocessSolverAdapter.ProcessFailure.class,
                () -> adapter().solve(new byte[0], BUDGET));
        assertEquals(SOLVER_NONZERO_EXIT, failure.failure());
        assertEquals(23, failure.exitCode());
        var outcome = run();
        assertEquals(SOLVER_FAILED, outcome.status());
        assertEquals("SOLVER_NONZERO_EXIT", outcome.code());
        assertFalse(outcome.resultReturned());
    }

    @Test void missingExecutable() {
        var missing = PythonSubprocessSolverAdapter.script(cwd.resolve("missing.exe"), cwd,
                Path.of("synthetic_solver_stdio.py"), LIMITS);
        assertThrows(SolverAdapter.Unavailable.class, () -> missing.solve(new byte[0], BUDGET));
    }

    @Test void invalidWorkingDirectoryFailsToStart() {
        var invalid = PythonSubprocessSolverAdapter.script(python, cwd.resolve("missing"),
                Path.of("synthetic_solver_stdio.py"), LIMITS);
        failure(SOLVER_START_FAILED, invalid, new byte[0]);
    }

    @Test void emptyStdout() throws Exception {
        mode("empty");
        assertEquals(EMPTY_RESPONSE, run().status());
    }

    @Test void invalidJson() throws Exception {
        Files.writeString(cwd.resolve("result.json"), "{");
        assertEquals(INVALID_RESULT_JSON, run().status());
    }

    @Test void invalidUtf8() throws Exception {
        byte[] bad = {(byte) 0xC3, 0x28};
        Files.write(cwd.resolve("result.json"), bad);
        var outcome = run();
        assertEquals(INVALID_RESULT_JSON, outcome.status());
        assertArrayEquals(bad, outcome.resultJson());
    }

    @Test void stdoutAndStderrHaveIndependentCaps() throws Exception {
        mode("stdout-limit");
        var capped = PythonSubprocessSolverAdapter.script(python, cwd, Path.of("synthetic_solver_stdio.py"),
                new PythonSubprocessSolverAdapter.Limits(1, 8192, 8192));
        failure(SOLVER_STDOUT_LIMIT, capped, new byte[0]);
        mode("stderr-limit");
        failure(SOLVER_STDERR_LIMIT, capped, new byte[0]);
        failure(SOLVER_INPUT_LIMIT, capped, new byte[2]);
    }

    @Test void processExitsMidWrite() throws Exception {
        mode("early-exit");
        var failure = assertThrows(PythonSubprocessSolverAdapter.ProcessFailure.class,
                () -> adapter().solve(new byte[500_000], BUDGET));
        assertEquals(SOLVER_NONZERO_EXIT, failure.failure());
        assertEquals(17, failure.exitCode());
    }

    @Test void deadlineBoundsBlockedStdinAndTerminatesTree() throws Exception {
        mode("tree");
        assertThrows(TimeoutException.class, () -> adapter().solve(new byte[500_000], Duration.ofSeconds(3)));
        assertTreeGone();
    }

    @Test void interruptionCancelsRunningTree() throws Exception {
        mode("tree");
        var outcome = new CompletableFuture<Throwable>();
        Thread caller = new Thread(() -> {
            try {
                adapter().solve(new byte[500_000], BUDGET);
                outcome.complete(null);
            } catch (Exception failure) {
                outcome.complete(failure);
            }
        });
        caller.setDaemon(true);
        caller.start();
        try {
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            var marker = cwd.resolve("pids.txt");
            while ((!Files.exists(marker) || Files.size(marker) == 0) && System.nanoTime() - until < 0) {
                Thread.sleep(20);
            }
            assertTrue(Files.exists(marker));
        } finally {
            caller.interrupt();
        }
        assertInstanceOf(InterruptedException.class, outcome.get(4, TimeUnit.SECONDS));
        assertTreeGone();
    }

    @Test void wrongRunIdHashAndVersionAreRejectedByJava() throws Exception {
        ObjectNode bad = result.deepCopy();
        ((ObjectNode) bad.get("run")).put("runId", "901");
        writeResult(bad);
        assertEquals("RESULT_BINDING_MISMATCH", run().code());
        writeResult(result.deepCopy().put("inputHash", "0".repeat(64)));
        assertEquals("RESULT_BINDING_MISMATCH", run().code());
        writeResult(result.deepCopy().put("contractVersion", "unknown"));
        assertEquals(UNSUPPORTED_RESULT_CONTRACT, run().status());
    }

    @Test void feasibleWithHardViolationIsRejected() throws Exception {
        ((ObjectNode) input.at("/payload/constraints/0")).put("minLagSec", 56);
        refreshHashes();
        writeResult(result.put("snapshotHash", input.get("snapshotHash").asText())
                .put("inputHash", input.get("inputHash").asText()));
        var outcome = run();
        assertEquals(RESULT_REJECTED, outcome.status());
        assertEquals("HARD_PRECEDENCE", outcome.code());
    }

    private OfflineSolverFlow.Outcome run() throws Exception {
        Files.write(cwd.resolve("expected-input.json"), SchedulerContractHashes.canonical(input));
        var now = Instant.parse("2099-01-02T00:00:00Z");
        var payload = (ObjectNode) input.get("payload");
        var evidence = new SyntheticSnapshotEvidence(input.get("snapshotId").asText(),
                input.get("snapshotHash").asText(), input.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(payload), now.minusSeconds(1), now.plusSeconds(1));
        var flow = new OfflineSolverFlow(Clock.fixed(now, ZoneOffset.UTC),
                id -> Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)),
                SyntheticSelectionEvidence.unavailable(), adapter(), executor);
        return flow.solve(new SyntheticSnapshotProjection(input.get("correlationId").asText(),
                evidence.snapshotId(), payload), BUDGET);
    }

    private void refreshHashes() {
        input.put("snapshotHash", SchedulerContractHashes.snapshotHash(input.get("payload")));
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
    }

    private void writeResult(ObjectNode value) throws Exception {
        Files.write(cwd.resolve("result.json"), SchedulerContractHashes.canonical(value));
    }

    private PythonSubprocessSolverAdapter adapter() {
        return PythonSubprocessSolverAdapter.script(python, cwd, Path.of("synthetic_solver_stdio.py"), LIMITS);
    }

    private void mode(String value) throws Exception {
        Files.writeString(cwd.resolve("mode.txt"), value);
    }

    private void assertTreeGone() throws Exception {
        var pids = Files.readString(cwd.resolve("pids.txt")).strip().split(" ");
        assertEquals(2, pids.length);
        assertTrue(Arrays.stream(pids).mapToLong(Long::parseLong)
                .noneMatch(pid -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)));
    }

    private static void failure(PythonSubprocessSolverAdapter.Failure expected,
                                PythonSubprocessSolverAdapter adapter, byte[] request) {
        var ex = assertThrows(PythonSubprocessSolverAdapter.ProcessFailure.class, () -> adapter.solve(request, BUDGET));
        assertEquals(expected, ex.failure());
    }
}
