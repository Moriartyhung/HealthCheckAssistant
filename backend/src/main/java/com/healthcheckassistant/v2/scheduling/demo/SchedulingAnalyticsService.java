package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Owns one in-flight comparison and a small, expiring set of synthetic reports. */
final class SchedulingAnalyticsService implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SchedulingAnalyticsService.class);
    private static final int MAX_JOBS = 6;
    private static final int TOTAL_STAGES = 1 + SchedulerDemoService.STRATEGIES.size();
    private static final Duration DISPATCH_LIMIT = Duration.ofSeconds(45);
    private static final Duration TRANSPORT_OVERHEAD = Duration.ofSeconds(15);
    private static final long RETENTION_NS = Duration.ofMinutes(15).toNanos();

    enum Mode { COLD, WARM }
    enum Status { QUEUED, RUNNING, COMPLETED, FAILED }

    record Job(String id, String scenarioId, Mode mode, Status status, int completedCount, int totalCount,
               String activity, double elapsedSec, Long solverBudgetSec, JsonNode report, String errorCode) {}

    private static final class Work {
        final String id = UUID.randomUUID().toString();
        final String owner;
        final DemoScenarioCatalog.Scenario scenario;
        final Mode mode;
        Status status = Status.QUEUED;
        int completedCount;
        String activity;
        final long created = System.nanoTime();
        long stageStarted;
        Long solverBudgetSec;
        long finished;
        JsonNode report;
        String errorCode;

        Work(String owner, DemoScenarioCatalog.Scenario scenario, Mode mode) {
            this.owner = owner;
            this.scenario = scenario;
            this.mode = mode;
        }

        Job snapshot() {
            double elapsed = status == Status.RUNNING ? secondsBetween(stageStarted, System.nanoTime())
                    : finished == 0 ? 0 : secondsBetween(created, finished);
            return new Job(id, scenario.label().id(), mode, status, completedCount, TOTAL_STAGES, activity, elapsed,
                    solverBudgetSec, report, errorCode);
        }
    }

    private final SchedulingAnalyticsCatalog catalog;
    private final SolverAdapter dispatch;
    private final SolverAdapter cold;
    private final SolverAdapter warm;
    private final ObjectMapper json;
    private final ExecutorService worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1), task -> {
                var thread = new Thread(task, "scheduler-analytics");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<String, Work> jobs = new LinkedHashMap<>();
    private Work active;
    private boolean closed;

    SchedulingAnalyticsService(SchedulingAnalyticsCatalog catalog, SolverAdapter dispatch, SolverAdapter cold,
                               SolverAdapter warm, ObjectMapper json) {
        this.catalog = catalog;
        this.dispatch = dispatch;
        this.cold = cold;
        this.warm = warm;
        this.json = json;
    }

    List<SchedulingAnalyticsCatalog.ScenarioInfo> scenarios() {
        return catalog.scenarios();
    }

    List<SchedulingAnalyticsCatalog.SavedInfo> saved() {
        return catalog.saved();
    }

    JsonNode saved(String id) {
        return catalog.saved(id);
    }

    synchronized Job submit(String owner, String scenarioId, Mode mode, Integer budgetSec) {
        if (closed) throw unavailable();
        var scenario = catalog.scenario(scenarioId, budgetSec);
        prune();
        if (active != null) {
            if (active.owner.equals(owner) && active.scenario.label().id().equals(scenarioId) && active.mode == mode
                    && SchedulingAnalyticsCatalog.budget(active.scenario) == SchedulingAnalyticsCatalog.budget(scenario)) {
                return active.snapshot();
            }
            throw new V2ApiException(429, "ANALYTICS_BUSY", "目前已有成效分析工作，請稍後再試");
        }
        while (jobs.size() >= MAX_JOBS) jobs.remove(jobs.keySet().iterator().next());
        var work = new Work(owner, scenario, mode);
        jobs.put(work.id, work);
        active = work;
        try {
            worker.execute(() -> execute(work));
        } catch (RejectedExecutionException rejected) {
            jobs.remove(work.id);
            active = null;
            throw unavailable();
        }
        return work.snapshot();
    }

    synchronized Job get(String owner, String id) {
        return ownedJob(owner, id).snapshot();
    }

    SchedulingAnalyticsCatalog.SavedInfo save(String owner, String id) {
        final ObjectNode report;
        synchronized (this) {
            var work = ownedJob(owner, id);
            if (work.status != Status.COMPLETED || !(work.report instanceof ObjectNode completedReport)) {
                throw new V2ApiException(409, "ANALYTICS_JOB_NOT_COMPLETED", "工作完成後才能保存實驗結果");
            }
            report = completedReport;
        }
        return catalog.save(id, report);
    }

    private Work ownedJob(String owner, String id) {
        prune();
        var work = jobs.get(id);
        if (work == null || !work.owner.equals(owner)) {
            throw new V2ApiException(404, "JOB_NOT_FOUND", "找不到成效分析工作");
        }
        return work;
    }

    private void execute(Work work) {
        try {
            var scenario = work.scenario;
            phase(work, "GENERAL_DISPATCH", DISPATCH_LIMIT.toSeconds());
            var baseline = new SchedulingAnalyticsComparison(dispatch, cold).runBaseline(scenario, DISPATCH_LIMIT);
            completed(work);

            var report = report(work, baseline);
            long budget = SchedulingAnalyticsCatalog.budget(scenario);
            var timeout = Duration.ofSeconds(budget).plus(TRANSPORT_OVERHEAD);
            boolean verifiedBaseline = baseline.metrics() != null && "PASSED".equals(baseline.javaValidation())
                    && "PASSED".equals(baseline.hardConstraintValidation());
            var comparison = new SchedulingAnalyticsComparison(dispatch,
                    work.mode == Mode.COLD ? cold : warmAdapter(baseline.assignments()));
            boolean useful = verifiedBaseline;
            var strategies = report.putArray("strategies");
            for (String strategy : SchedulerDemoService.STRATEGIES) {
                phase(work, strategy, budget);
                var result = work.mode == Mode.WARM && !verifiedBaseline
                        ? warmUnavailable(strategy, scenario.evidence().inputHash())
                        : comparison.runStrategy(scenario, strategy, verifiedBaseline ? baseline.metrics() : null, timeout);
                ObjectNode row = json.valueToTree(result);
                row.set("selected", json.valueToTree(SchedulingAnalyticsSelection.select(baseline, result)));
                limitOptimalClaim(row);
                strategies.add(row);
                useful |= List.of("FEASIBLE", "OPTIMAL", "UNKNOWN", "INFEASIBLE").contains(row.path("solverStatus").asText());
                completed(work);
            }
            report.put("recordedAt", Instant.now().toString());
            finish(work, report, useful ? null : "ANALYTICS_NO_VERIFIED_RESULT");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            finish(work, null, "ANALYTICS_CANCELLED");
        } catch (RuntimeException error) {
            LOG.warn("Analytics job {} failed ({})", work.id, error.getClass().getName());
            finish(work, null, "ANALYTICS_FAILED");
        }
    }

    private SolverAdapter warmAdapter(JsonNode assignments) {
        return (request, timeout) -> {
            var envelope = json.createObjectNode();
            envelope.set("request", json.readTree(request));
            envelope.set("assignments", assignments);
            return warm.solve(SchedulerContractHashes.canonical(envelope), timeout);
        };
    }

    private ObjectNode report(Work work, SchedulingAnalyticsComparison.Baseline baseline) {
        var scenario = work.scenario;
        var report = json.createObjectNode();
        report.put("scenarioId", scenario.label().id());
        report.put("mode", work.mode.name());
        report.put("source", "LIVE");
        report.put("horizonSec", scenario.label().horizonSec());
        report.put("inputHash", scenario.evidence().inputHash());
        report.set("solverLimits", scenario.input().at("/payload/run/solverLimits").deepCopy());
        report.set("baseline", json.valueToTree(baseline));
        report.set("taskLabels", json.valueToTree(SchedulingAnalyticsCatalog.taskLabels(scenario)));
        report.set("visitLabels", json.valueToTree(SchedulingAnalyticsCatalog.visitLabels(scenario)));
        catalog.addDisplayLabels(report, scenario.label().id());
        return report;
    }

    /** API presentation never promotes the solver's raw status into a proof without verified evidence. */
    static void limitOptimalClaim(ObjectNode row) {
        if (!"OPTIMAL".equals(row.path("solverStatus").asText())) {
            row.put("optimalityProven", false);
            return;
        }
        boolean verified = "PASSED".equals(row.path("javaValidation").asText())
                && "PASSED".equals(row.path("hardConstraintValidation").asText())
                && row.path("metrics").isObject();
        if (verified && row.path("optimalityProven").asBoolean(false) && objectiveMatchesBound(row)) return;
        row.put("reportedSolverStatus", "OPTIMAL");
        row.put("solverStatus", verified ? "FEASIBLE" : "CHECK_FAILED");
        row.put("optimalityProven", false);
        if (!verified && row.path("errorCode").isNull()) row.put("errorCode", "OPTIMALITY_EVIDENCE_MISSING");
    }

    private static boolean objectiveMatchesBound(JsonNode row) {
        try {
            return new BigDecimal(row.path("objectiveValue").asText()).compareTo(
                    new BigDecimal(row.path("bestBound").asText())) == 0
                    && new BigDecimal(row.path("relativeGap").asText()).signum() == 0;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static SchedulingAnalyticsComparison.Strategy warmUnavailable(String strategy, String hash) {
        return new SchedulingAnalyticsComparison.Strategy(strategy, "NOT_RUN", null, null, null, null, false,
                "NOT_RUN", "NOT_RUN", "WARM_START_BASELINE_UNAVAILABLE", hash, null, null,
                Map.of(), Map.of(), JsonNodeFactory.instance.arrayNode());
    }

    private synchronized void phase(Work work, String activity, long budget) throws InterruptedException {
        if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedException("Analytics worker stopped");
        work.status = Status.RUNNING;
        work.activity = activity;
        work.solverBudgetSec = budget;
        work.stageStarted = System.nanoTime();
    }

    private synchronized void completed(Work work) {
        if (!closed) work.completedCount++;
    }

    private synchronized void finish(Work work, JsonNode report, String errorCode) {
        if (active != work) return;
        work.report = report;
        work.errorCode = errorCode;
        work.status = errorCode == null ? Status.COMPLETED : Status.FAILED;
        work.activity = null;
        work.solverBudgetSec = null;
        work.finished = System.nanoTime();
        if (report instanceof ObjectNode object) {
            object.put("elapsedSec", secondsBetween(work.created, work.finished));
        }
        active = null;
    }

    private void prune() {
        long now = System.nanoTime();
        jobs.values().removeIf(job -> job != active && now - job.finished >= RETENTION_NS);
    }

    private static double secondsBetween(long start, long end) {
        return Math.max(0, end - start) / 1_000_000_000.0;
    }

    private static V2ApiException unavailable() {
        return new V2ApiException(503, "ANALYTICS_UNAVAILABLE", "本機排程成效分析暫時無法使用");
    }

    @Override
    public synchronized void close() {
        closed = true;
        worker.shutdownNow();
        if (active != null) finish(active, null, "ANALYTICS_CANCELLED");
    }
}
