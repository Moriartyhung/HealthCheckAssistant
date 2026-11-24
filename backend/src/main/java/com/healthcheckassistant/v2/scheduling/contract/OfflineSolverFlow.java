package com.healthcheckassistant.v2.scheduling.contract;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.*;

/** Runs a synthetic projection through one solver call and Java's independent result verification. */
public final class OfflineSolverFlow {
    public enum Status {
        ACCEPTED, SNAPSHOT_REJECTED, SOLVER_UNAVAILABLE, SOLVER_TIMEOUT, SOLVER_FAILED,
        EMPTY_RESPONSE, INVALID_RESULT_JSON, UNSUPPORTED_RESULT_CONTRACT, RESULT_REJECTED
    }

    /** Non-null resultJson records bytes actually returned by the adapter, even if rejected. */
    public record Outcome(Status status, String code, byte[] resultJson,
                          OfflineSchedulerContractFlow.Verdict verdict) {
        public Outcome {
            resultJson = resultJson == null ? null : resultJson.clone();
        }

        @Override public byte[] resultJson() {
            return resultJson == null ? null : resultJson.clone();
        }

        public boolean resultReturned() {
            return resultJson != null;
        }
    }

    private final OfflineSnapshotExporter exporter;
    private final OfflineSchedulerContractFlow verifier;
    private final SyntheticSnapshotSource source;
    private final SolverAdapter adapter;
    private final ExecutorService executor;

    /** The caller owns the executor and its shutdown. */
    public OfflineSolverFlow(Clock clock, SyntheticSnapshotSource source, SyntheticSelectionEvidence selectionEvidence,
                             SolverAdapter adapter, ExecutorService executor) {
        this.source = Objects.requireNonNull(source);
        this.adapter = Objects.requireNonNull(adapter);
        this.executor = Objects.requireNonNull(executor);
        exporter = new OfflineSnapshotExporter(clock, source, selectionEvidence);
        verifier = new OfflineSchedulerContractFlow(clock, selectionEvidence);
    }

    public Outcome solve(SyntheticSnapshotProjection projection, Duration budget) {
        long timeoutNanos = budget.toNanos();
        if (timeoutNanos <= 0) throw new IllegalArgumentException("Solver budget must be positive");

        OfflineSnapshotExporter.Export snapshot;
        try {
            snapshot = exporter.export(projection);
        } catch (SchedulerContractException rejection) {
            return new Outcome(Status.SNAPSHOT_REJECTED, rejection.code(), null, null);
        }

        Future<byte[]> pending;
        try {
            pending = executor.submit(() -> {
                byte[] bytes = adapter.solve(snapshot.inputJson(), budget);
                return bytes == null ? null : bytes.clone();
            });
        } catch (RejectedExecutionException rejected) {
            return new Outcome(Status.SOLVER_FAILED, "SOLVER_EXECUTOR_REJECTED", null, null);
        }

        byte[] result;
        try {
            result = pending.get(timeoutNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            pending.cancel(true);
            return new Outcome(Status.SOLVER_TIMEOUT, "SOLVER_TIMEOUT", null, null);
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            return new Outcome(Status.SOLVER_FAILED, "SOLVER_INTERRUPTED", null, null);
        } catch (ExecutionException failed) {
            return classifyFailure(failed.getCause());
        } catch (CancellationException cancelled) {
            return new Outcome(Status.SOLVER_FAILED, "SOLVER_CANCELLED", null, null);
        }
        if (empty(result)) return new Outcome(Status.EMPTY_RESPONSE, "SOLVER_EMPTY_RESPONSE", result, null);

        var attestation = current(projection.snapshotId());
        if (attestation == null || attestation.revoked()) return evidenceRejected(attestation, result);
        var verdict = verifier.evaluate(snapshot.inputJson(), result, attestation.evidence());
        if (verdict.decision() == OfflineSchedulerContractFlow.Decision.REJECTED) {
            return new Outcome(classifyVerdict(verdict), verdict.code(), result, verdict);
        }
        var latest = current(projection.snapshotId());
        if (latest == null || latest.revoked()) return evidenceRejected(latest, result);
        if (!attestation.equals(latest)) {
            return new Outcome(Status.SNAPSHOT_REJECTED, "SNAPSHOT_EVIDENCE_CHANGED", result, null);
        }
        return new Outcome(Status.ACCEPTED, null, result, verdict);
    }

    private SyntheticSnapshotSource.Attestation current(String snapshotId) {
        var found = source.current(snapshotId);
        return found == null ? null : found.orElse(null);
    }

    private static Outcome evidenceRejected(SyntheticSnapshotSource.Attestation attestation, byte[] result) {
        String code = attestation == null ? "SNAPSHOT_EVIDENCE_MISSING" : "SNAPSHOT_EVIDENCE_REVOKED";
        return new Outcome(Status.SNAPSHOT_REJECTED, code, result, null);
    }

    private static boolean empty(byte[] bytes) {
        if (bytes == null) return true;
        for (byte value : bytes) {
            if (value != ' ' && value != '\t' && value != '\r' && value != '\n') return false;
        }
        return true;
    }

    private static Outcome classifyFailure(Throwable cause) {
        if (cause instanceof Error error) throw error;
        if (cause instanceof SolverAdapter.Unavailable) {
            return new Outcome(Status.SOLVER_UNAVAILABLE, "SOLVER_UNAVAILABLE", null, null);
        }
        if (cause instanceof TimeoutException) {
            return new Outcome(Status.SOLVER_TIMEOUT, "SOLVER_TIMEOUT", null, null);
        }
        if (cause instanceof PythonSubprocessSolverAdapter.ProcessFailure failure) {
            return new Outcome(Status.SOLVER_FAILED, failure.failure().name(), null, null);
        }
        if (cause instanceof InterruptedException) {
            return new Outcome(Status.SOLVER_FAILED, "SOLVER_INTERRUPTED", null, null);
        }
        String code = cause instanceof IOException ? "SOLVER_TRANSPORT_FAILED" : "SOLVER_EXECUTION_FAILED";
        return new Outcome(Status.SOLVER_FAILED, code, null, null);
    }

    private static Status classifyVerdict(OfflineSchedulerContractFlow.Verdict verdict) {
        if (verdict.stage() == OfflineSchedulerContractFlow.Stage.SNAPSHOT_EVIDENCE) {
            return Status.SNAPSHOT_REJECTED;
        }
        if (verdict.stage() == OfflineSchedulerContractFlow.Stage.RESULT) {
            return switch (verdict.code()) {
                case "INVALID_JSON", "INVALID_UNICODE" -> Status.INVALID_RESULT_JSON;
                case "UNSUPPORTED_CONTRACT" -> Status.UNSUPPORTED_RESULT_CONTRACT;
                default -> Status.RESULT_REJECTED;
            };
        }
        return Status.RESULT_REJECTED;
    }
}
