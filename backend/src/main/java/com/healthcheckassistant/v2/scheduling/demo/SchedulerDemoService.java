package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.OfflineStrategyValidator;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SyntheticSnapshotSource;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Bounded in-memory orchestration for a single local display worker. */
final class SchedulerDemoService implements AutoCloseable {
    static final List<String> STRATEGIES = List.of("MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN",
            "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS");
    private static final String NOT_PUBLISHED = "NOT_PUBLISHED";
    private static final int MAX_JOBS = 16;
    private static final Duration TRANSPORT_TIMEOUT = Duration.ofSeconds(12);
    private static final long FAILURE_CACHE_NANOS = Duration.ofSeconds(5).toNanos();

    record Assignment(String visitId, String taskId, String checkpointId, String examCode,
                      long startSec, long endSec, String orderNo) {}
    record Group(String id, String label, List<Assignment> assignments) {}
    record Result(String objectiveType, String solverStatus, String objectiveValue, String bestBound, String relativeGap,
                  String runtimeSec, String inputHash, String javaValidation, String publicationStatus, String errorCode,
                  OfflineStrategyValidator.Metrics metrics, List<Group> byVisit, List<Group> byStation) {}
    record Job(String id, String scenarioId, String status, List<Result> results, String publicationStatus) {}

    private record Key(String owner, String scenario, String strategy) {}
    private static final class Slot {
        private final Key key;
        private Job job;
        private long finishedAt;
        private Slot(Key key, Job job) {
            this.key = key;
            this.job = job;
        }
    }

    private final DemoScenarioCatalog catalog;
    private final SolverAdapter solver;
    private final long ttl;
    private final Map<String, Slot> jobs = new LinkedHashMap<>();
    private final SchedulerDemoWorker worker;
    private final boolean ownsWorker;
    private Slot active;

    SchedulerDemoService(DemoScenarioCatalog catalog, SolverAdapter solver, Duration ttl) {
        this(catalog, solver, ttl, new SchedulerDemoWorker(), true);
    }

    SchedulerDemoService(DemoScenarioCatalog catalog, SolverAdapter solver, Duration ttl, SchedulerDemoWorker worker) {
        this(catalog, solver, ttl, worker, false);
    }

    private SchedulerDemoService(DemoScenarioCatalog catalog, SolverAdapter solver, Duration ttl,
                                 SchedulerDemoWorker worker, boolean ownsWorker) {
        this.catalog = catalog;
        this.solver = solver;
        this.ttl = ttl.toNanos();
        this.worker = worker;
        this.ownsWorker = ownsWorker;
    }

    List<DemoScenarioCatalog.Label> scenarios() {
        return catalog.labels();
    }

    synchronized Job submit(String owner, String scenarioId, String strategy) {
        var scenario = catalog.get(scenarioId);
        if (strategy != null && !STRATEGIES.contains(strategy)) throw V2ApiException.invalid();
        var key = new Key(owner, scenarioId, strategy);
        long now = System.nanoTime();
        expire(now);
        for (var slot : jobs.values()) {
            if (slot.key.equals(key) && (slot == active || reusable(slot, now))) return slot.job;
        }
        if (active != null) throw new V2ApiException(429, "SCHEDULER_BUSY", "目前已有排程求解工作");
        String jobId = UUID.randomUUID().toString();
        var slot = new Slot(key, new Job(jobId, scenarioId, "RUNNING", List.of(), NOT_PUBLISHED));
        worker.start(() -> run(slot, scenario, strategy == null ? STRATEGIES : List.of(strategy)));
        if (jobs.size() >= MAX_JOBS) jobs.remove(jobs.keySet().iterator().next());
        jobs.put(jobId, slot);
        active = slot;
        return slot.job;
    }

    synchronized Job get(String owner, String jobId) {
        expire(System.nanoTime());
        var slot = jobs.get(jobId);
        if (slot == null || !slot.key.owner().equals(owner)) {
            throw new V2ApiException(404, "JOB_NOT_FOUND", "找不到合成展示工作");
        }
        return slot.job;
    }

    private boolean reusable(Slot slot, long now) {
        return now - slot.finishedAt < FAILURE_CACHE_NANOS
                || slot.job.results().stream().allMatch(result -> result.javaValidation().equals("PASSED")
                    || result.solverStatus().equals("INFEASIBLE"));
    }

    private void expire(long now) {
        jobs.values().removeIf(slot -> slot != active && now - slot.finishedAt >= ttl);
    }

    private void run(Slot slot, DemoScenarioCatalog.Scenario scenario, List<String> strategies) {
        var results = new ArrayList<Result>();
        try {
            for (String strategy : strategies) results.add(solveOne(scenario, strategy));
        } finally {
            synchronized (this) {
                slot.finishedAt = System.nanoTime();
                slot.job = new Job(slot.job.id(), slot.job.scenarioId(), "COMPLETED", List.copyOf(results), NOT_PUBLISHED);
                active = null;
                worker.finish();
            }
        }
    }

    private Result solveOne(DemoScenarioCatalog.Scenario scenario, String strategy) {
        var evidence = scenario.evidence();
        try {
            var initial = prepareInitial(scenario, strategy);
            var prepared = initial.verifier();
            byte[] reply = solver.solve(initial.input(), TRANSPORT_TIMEOUT);
            try {
                return accepted(strategy, scenario, prepared.verify(reply));
            } catch (SchedulerContractException rejected) {
                return rejected(strategy, evidence.inputHash(), prepared, reply, rejected);
            }
        } catch (TimeoutException e) {
            return denied(strategy, evidence.inputHash(), "TIMEOUT", "NOT_RUN", "SOLVER_TIMEOUT", null);
        } catch (PythonSubprocessSolverAdapter.ProcessFailure e) {
            return denied(strategy, evidence.inputHash(), "SOLVER_ERROR", "NOT_RUN", e.failure().name(), null);
        } catch (SolverAdapter.Unavailable | IOException e) {
            return denied(strategy, evidence.inputHash(), "SOLVER_ERROR", "NOT_RUN", "SOLVER_UNAVAILABLE", null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return denied(strategy, evidence.inputHash(), "SOLVER_ERROR", "NOT_RUN", "SOLVER_INTERRUPTED", null);
        } catch (SchedulerContractException e) {
            return denied(strategy, evidence.inputHash(), "CHECK_FAILED", "REJECTED", e.code(), null);
        } catch (RuntimeException e) {
            return denied(strategy, evidence.inputHash(), "SOLVER_ERROR", "NOT_RUN", "SCHEDULER_INTERNAL_ERROR", null);
        }
    }

    record InitialRequest(byte[] input, OfflineStrategyValidator.Prepared verifier) {}

    static InitialRequest prepareInitial(DemoScenarioCatalog.Scenario scenario, String strategy) {
        var evidence = scenario.evidence();
        var verifier = new OfflineStrategyValidator(Clock.systemUTC(),
                id -> id.equals(evidence.snapshotId())
                        ? Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)) : Optional.empty());
        var request = scenario.request(strategy);
        byte[] input = SchedulerContractHashes.canonical(request);
        return new InitialRequest(input, verifier.prepare(input, request.path("requestHash").asText()));
    }

    private static Result rejected(String strategy, String inputHash, OfflineStrategyValidator.Prepared prepared,
                                   byte[] reply, SchedulerContractException rejected) {
        OfflineStrategyValidator.BoundStatus status;
        try {
            status = prepared.boundStatus(reply);
        } catch (SchedulerContractException notBound) {
            return denied(strategy, inputHash, "CHECK_FAILED", "REJECTED", notBound.code(), null);
        }
        return switch (status.status()) {
            case "INFEASIBLE", "UNKNOWN" ->
                    denied(strategy, inputHash, status.status(), "NOT_RUN", rejected.code(), status.runtimeSec());
            case "MODEL_INVALID", "INPUT_INVALID", "DATA_INCOMPLETE", "SOLVER_UNAVAILABLE" ->
                    denied(strategy, inputHash, "SOLVER_ERROR", "NOT_RUN", status.status(), status.runtimeSec());
            default -> denied(strategy, inputHash, "CHECK_FAILED", "REJECTED", rejected.code(), status.runtimeSec());
        };
    }

    private static Result accepted(String strategy, DemoScenarioCatalog.Scenario scenario,
                                   OfflineStrategyValidator.Verified verified) {
        var assignments = new ArrayList<Assignment>();
        for (var row : verified.result().path("assignments")) {
            String taskId = row.path("taskId").asText();
            String examId = scenario.tasks().get(taskId).path("examDefId").asText();
            assignments.add(new Assignment(row.path("visitId").asText(), taskId, row.path("checkpointId").asText(),
                    scenario.exams().get(examId).path("examCode").asText(), row.path("startSec").asLong(),
                    row.path("endSec").asLong(), row.path("orderNo").asText()));
        }
        var solver = verified.result().path("solver");
        return new Result(strategy, verified.result().path("resultStatus").asText(),
                solver.path("objectiveValue").textValue(), solver.path("bestBound").textValue(),
                solver.path("relativeGap").textValue(), solver.at("/diagnostics/wallTimeSec").textValue(),
                scenario.evidence().inputHash(), "PASSED", NOT_PUBLISHED, null, verified.metrics(),
                groups(assignments, Assignment::visitId, id -> scenario.visits().get(id).path("subjectRef").asText()),
                groups(assignments, Assignment::checkpointId, id -> "站點 " + id));
    }

    private static List<Group> groups(List<Assignment> rows, Function<Assignment, String> key,
                                      Function<String, String> label) {
        return rows.stream().collect(Collectors.groupingBy(key)).entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).map(entry -> new Group(entry.getKey(), label.apply(entry.getKey()),
                        entry.getValue().stream().sorted(Comparator.comparingLong(Assignment::startSec)
                                .thenComparing(Assignment::taskId)).toList())).toList();
    }

    private static Result denied(String strategy, String inputHash, String status, String checked, String code,
                                 String runtime) {
        return new Result(strategy, status, null, null, null, runtime, inputHash, checked, NOT_PUBLISHED,
                code, null, List.of(), List.of());
    }

    @Override public void close() {
        if (ownsWorker) worker.close();
    }
}
