package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.CapacityConflict;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.SnapshotEvidence;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Keeps only bounded, version-bound synthetic work in memory. */
final class DynamicDemoService {
    private static final String NOT_PUBLISHED = "NOT_PUBLISHED";
    private static final Duration TRANSPORT_BUDGET = Duration.ofSeconds(12);
    private static final long FAILURE_REUSE = Duration.ofSeconds(5).toNanos();
    private static final int MAX_JOBS = 16;

    record Version(String baselineRunId, String baselineRevision, String snapshotHash) {}
    record Result(String outcome, String errorCode, String solverStatus, String javaValidation,
                  String terminationReason, CapacityConflict capacityConflict,
                  DynamicRouteAnalysis.Next baselineNext, DynamicRouteAnalysis.Next candidateNext,
                  DynamicRouteAnalysis.Comparison comparison, DynamicRouteAnalysis.T11Report t11,
                  String publicationStatus) {}
    record Job(String id, String status, String scenarioId, String stepId, String strategy, String visitAlias,
               Version version, String observationRevision, String policyRevision, int replanAtSec, String epochAt,
               String timezoneRegion, int horizonSec, int evidenceValidUntilSec, String publicationStatus, Result result) {}
    record Baseline(String scenarioId, String stepId, String visitAlias, int replanAtSec, String epochAt,
                    String timezoneRegion, int horizonSec, DynamicRouteAnalysis.Next next) {}

    private record Key(String owner, String scenario, String step, String strategy, String alias, Version version,
                       String inputHash, String revisionHash) {}
    private static final class Slot {
        private final String id = UUID.randomUUID().toString();
        private final Key key;
        private final DynamicDemoCatalog.Step step;
        private final String visit;
        private final long startedAt;
        private DynamicRouteAnalysis.Run run;
        private Result failure;
        private boolean completed;
        private long finishedAt;

        private Slot(Key key, DynamicDemoCatalog.Step step, String visit, long startedAt) {
            this.key = key;
            this.step = step;
            this.visit = visit;
            this.startedAt = startedAt;
        }
    }

    private final DynamicDemoCatalog catalog;
    private final DynamicRouteAnalysis analysis;
    private final SchedulerDemoWorker worker;
    private final long ttl;
    private final LongSupplier clock;
    private final BooleanSupplier enabled;
    private final Map<String, Slot> jobs = new LinkedHashMap<>();

    DynamicDemoService(DynamicDemoCatalog catalog, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker,
                       Duration ttl, LongSupplier clock, BooleanSupplier enabled) {
        this.catalog = catalog;
        this.analysis = analysis;
        this.worker = worker;
        this.ttl = ttl.toNanos();
        this.clock = clock;
        this.enabled = enabled;
    }

    List<DynamicDemoCatalog.ScenarioLabel> scenarios() { return catalog.labels(); }

    Baseline baseline(String scene, String id, String alias, Version expected) {
        var step = checkedStep(scene, id, expected);
        String visit = step.visit(alias);
        var strategy = "MIN_MAKESPAN";
        var prepared = step.request(strategy);
        long startedAt = clock.getAsLong();
        var next = analysis.baseline(prepared.input(), () -> currentEvidence(scene, id, strategy, startedAt), visit);
        var label = step.label();
        return new Baseline(scene, id, alias, label.replanAtSec(), label.epochAt(), label.timezoneRegion(),
                label.horizonSec(), next);
    }

    synchronized Job submit(String owner, String scene, String id, String strategy, String alias, Version expected) {
        var step = checkedStep(scene, id, expected);
        var prepared = step.request(strategy);
        String visit = step.visit(alias);
        var key = new Key(owner, scene, id, strategy, alias, expected, prepared.inputHash(), prepared.revisionHash());
        long now = clock.getAsLong();
        expire(now);
        for (var slot : jobs.values()) {
            if (slot.key.equals(key) && reusable(slot, now)) return job(slot, null);
        }
        var slot = new Slot(key, step, visit, now);
        worker.start(() -> run(slot, prepared.input()));
        if (jobs.size() >= MAX_JOBS) jobs.remove(jobs.keySet().iterator().next());
        jobs.put(slot.id, slot);
        return job(slot, null);
    }

    synchronized Job get(String owner, String id) {
        expire(clock.getAsLong());
        Slot slot = jobs.get(id);
        if (slot == null || !slot.key.owner().equals(owner)) {
            throw new V2ApiException(404, "JOB_NOT_FOUND", "找不到合成展示工作");
        }
        return view(slot);
    }

    private DynamicDemoCatalog.Step checkedStep(String scene, String id, Version expected) {
        var step = catalog.get(scene, id);
        var label = step.label();
        if (!expected.equals(new Version(label.baselineRunId(), label.baselineRevision(), label.snapshotHash()))) {
            throw new V2ApiException(409, "STALE_SNAPSHOT", "合成排程版本已變更，請重新載入情境");
        }
        return step;
    }

    private SnapshotEvidence currentEvidence(String scene, String step, String strategy, long startedAt) {
        if (!enabled.getAsBoolean()) return new SnapshotEvidence(null, null, 0, false);
        try {
            var request = catalog.get(scene, step).request(strategy);
            return request.evidence(sceneSecond(request.evidenceAtSec(), startedAt, clock.getAsLong()));
        } catch (V2ApiException unavailable) {
            if (unavailable.status() != 404) throw unavailable;
            return new SnapshotEvidence(null, null, 0, true);
        }
    }

    private SnapshotEvidence currentEvidence(Slot slot) {
        return currentEvidence(slot.key.scenario(), slot.key.step(), slot.key.strategy(), slot.startedAt);
    }

    private static int sceneSecond(int captured, long startedAt, long now) {
        long elapsed = TimeUnit.NANOSECONDS.toSeconds(now - startedAt);
        return (int) Math.min(Integer.MAX_VALUE, captured + Math.max(0, elapsed));
    }

    private void run(Slot slot, byte[] raw) {
        DynamicRouteAnalysis.Run accepted = null;
        Result failure = failure("SOLVER_ERROR", null);
        try {
            var run = analysis.solve(raw, () -> currentEvidence(slot), TRANSPORT_BUDGET);
            if (!"CANDIDATE_READY".equals(run.outcome())) {
                failure = failure(run.outcome(), run);
            } else {
                var result = project(slot, run);
                if ("CANDIDATE_READY".equals(result.outcome())) {
                    accepted = run;
                    failure = null;
                } else failure = result;
            }
        } catch (RuntimeException exception) {
            failure = failure("SOLVER_ERROR", null);
        } finally {
            synchronized (this) {
                slot.run = accepted;
                slot.failure = failure;
                slot.completed = true;
                slot.finishedAt = clock.getAsLong();
                worker.finish();
            }
        }
    }

    private Result project(Slot slot, DynamicRouteAnalysis.Run run) {
        Supplier<SnapshotEvidence> evidence = () -> currentEvidence(slot);
        var report = analysis.read(run, evidence, slot.visit);
        if (!"CANDIDATE_READY".equals(report.outcome())) return failure(report.outcome(), null);
        DynamicRouteAnalysis.T11Report t11 = null;
        if (slot.step.t11() != null) {
            t11 = analysis.assessT11(run, evidence, slot.step.t11());
            if (!"ASSESSED".equals(t11.outcome())) return failure(t11.outcome(), null);
        }
        String refusal = freshnessRefusal(slot, evidence.get());
        if (refusal != null) return failure(refusal, null);
        return new Result(report.outcome(), null, run.solverStatus(), run.javaValidation(), run.terminationReason(),
                null, report.baselineNext(),
                report.candidateNext(), report.comparison(), t11, NOT_PUBLISHED);
    }

    private Job view(Slot slot) {
        if (!slot.completed) return job(slot, null);
        if (slot.run != null) {
            var result = project(slot, slot.run);
            if (clock.getAsLong() - slot.finishedAt >= ttl) {
                jobs.remove(slot.id);
                throw new V2ApiException(404, "JOB_NOT_FOUND", "找不到合成展示工作");
            }
            if ("CANDIDATE_READY".equals(result.outcome())) return job(slot, result);
            slot.run = null;
            slot.failure = result;
        }
        if ("INFEASIBLE".equals(slot.failure.outcome())) {
            String refusal = freshnessRefusal(slot, currentEvidence(slot));
            if (refusal != null) slot.failure = failure(refusal, null);
        }
        return job(slot, slot.failure);
    }

    private static String freshnessRefusal(Slot slot, SnapshotEvidence current) {
        if (!current.authorized()) return "ACCESS_DENIED";
        if (!slot.key.inputHash().equals(current.inputHash()) || !slot.key.revisionHash().equals(current.revisionHash())
                || current.currentSec() >= slot.step.label().evidenceValidUntilSec()) return "STALE_SNAPSHOT";
        return null;
    }

    private static Job job(Slot slot, Result result) {
        var label = slot.step.label();
        var key = slot.key;
        return new Job(slot.id, slot.completed ? "COMPLETED" : "RUNNING", key.scenario(), key.step(),
                key.strategy(), key.alias(), key.version(), label.observationRevision(), label.policyRevision(),
                label.replanAtSec(), label.epochAt(), label.timezoneRegion(), label.horizonSec(),
                label.evidenceValidUntilSec(), NOT_PUBLISHED, result);
    }

    private static Result failure(String outcome, DynamicRouteAnalysis.Run run) {
        return new Result(outcome, "NO_REMAINING_TASKS".equals(outcome) ? null : outcome,
                run == null ? null : run.solverStatus(),
                run == null ? ("CHECK_FAILED".equals(outcome) ? "FAILED" : "NOT_RUN") : run.javaValidation(),
                run == null ? null : run.terminationReason(), run == null ? null : run.capacityConflict(),
                null, null, null, null, NOT_PUBLISHED);
    }

    private void expire(long now) {
        jobs.values().removeIf(slot -> slot.completed && now - slot.finishedAt >= ttl);
    }

    private static boolean reusable(Slot slot, long now) {
        if (!slot.completed) return true;
        if (slot.run != null || "INFEASIBLE".equals(slot.failure.outcome())) {
            return sceneSecond(slot.step.request(slot.key.strategy()).evidenceAtSec(), slot.startedAt, now)
                    < slot.step.label().evidenceValidUntilSec();
        }
        return now - slot.finishedAt < FAILURE_REUSE;
    }
}
