package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

final class InitialPlanComparison {
    static final String BASELINE = "GENERAL_DISPATCH";
    static final List<String> STRATEGIES = Stream.concat(Stream.of(BASELINE),
            SchedulerDemoService.STRATEGIES.stream()).toList();

    record Result(String strategy, String objective, String status, String javaValidation, String errorCode,
                  String inputHash, String objectiveValue, String bestBound, String relativeGap, boolean optimalityProven,
                  long elapsedMs, String solverRuntimeSec, SchedulingAnalyticsMetrics metrics, Long makespanSavedSec,
                  Map<String, BigDecimal> improvementPercent, boolean warmStart,
                  String objectiveMetric, Long baselineObjectiveValue, Long objectiveScore,
                  BigDecimal objectiveImprovementPercent, String engine, @JsonIgnore JsonNode slots) {}

    /** Error code of a verified strategy whose own objective is worse than the verified baseline: not offered. */
    static final String WORSE_THAN_BASELINE = "WORSE_THAN_BASELINE";

    /** Metric that each strategy minimises (same definitions as SchedulingAnalyticsMetrics.score). */
    static final Map<String, String> SCORE_METRIC = Map.of(
            "MIN_TOTAL_WAITING_TIME", "totalWaitingSec", "MIN_MAKESPAN", "makespanSec",
            "MIN_MAX_WAITING_TIME", "maxWaitingSec", "MIN_TOTAL_TARDINESS", "totalTardinessSec");

    private static final ObjectMapper JSON = new ObjectMapper();
    private final SolverAdapter dispatch;
    private final SolverAdapter warm;
    private final SchedulingAnalyticsComparison comparison;
    /** Scheduler engine label of the CP-SAT rows ("V2.2" or "V2.3"); the baseline row has none. */
    private final String engine;

    InitialPlanComparison(SolverAdapter dispatch, SolverAdapter cpsat) {
        this(dispatch, cpsat, null);
    }

    /** A non-null {@code warm} solves every strategy with the verified baseline as CP-SAT solution hint. */
    InitialPlanComparison(SolverAdapter dispatch, SolverAdapter cpsat, SolverAdapter warm) {
        this(dispatch, cpsat, warm, SchedulerEngine.V22.label);
    }

    InitialPlanComparison(SolverAdapter dispatch, SolverAdapter cpsat, SolverAdapter warm, String engine) {
        this.dispatch = dispatch;
        this.warm = warm;
        this.engine = engine;
        comparison = new SchedulingAnalyticsComparison(dispatch, cpsat);
    }

    Result baseline(DemoScenarioCatalog.Scenario scenario, Duration budget, Runnable solving, Runnable validating)
            throws InterruptedException {
        long started = System.nanoTime();
        var result = comparison.runBaseline(scenario, budget, solving, validating);
        var measures = result.metrics();
        return new Result(BASELINE, "EARLIEST_LEGAL_SLOT_WITH_ARRIVAL_PRIORITY", result.status(),
                result.javaValidation(), result.errorCode(), result.inputHash(), null, null, null, false,
                elapsed(started), null, measures, measures == null ? null : 0L, Map.of(), false,
                null, null, null, null, null, result.assignments());
    }

    /**
     * The hint is only a starting point: CP-SAT still enforces every constraint, Java verifies the reply as for a
     * cold start, and a strategy that finds nothing stays unavailable instead of reporting the baseline as its own.
     */
    Result strategy(DemoScenarioCatalog.Scenario scenario, String strategy, Result base,
                    Duration budget, Runnable solving, Runnable validating) throws InterruptedException {
        long started = System.nanoTime();
        SchedulingAnalyticsMetrics baseline = base == null ? null : base.metrics();
        boolean hinted = warm != null && base != null && "PASSED".equals(base.javaValidation()) && baseline != null
                && base.slots() != null && base.slots().isArray() && !base.slots().isEmpty();
        var solver = hinted ? new SchedulingAnalyticsComparison(dispatch, hinted(base.slots())) : comparison;
        var result = solver.runStrategy(scenario, strategy, baseline, budget, solving, validating);
        var measures = result.metrics();
        String status = result.solverStatus();
        if ("OPTIMAL".equals(status) && !result.optimalityProven()) {
            status = measures == null ? "CHECK_FAILED" : "FEASIBLE";
        }
        Long baseScore = fallbackScore(base, strategy);
        Long ownScore = measures == null ? null : measures.score(strategy);
        String error = safeguard(result.errorCode(), result.javaValidation(), baseScore, ownScore);
        return new Result(strategy, strategy, status, result.javaValidation(), error, result.inputHash(),
                result.objectiveValue(), result.bestBound(), result.relativeGap(), result.optimalityProven(),
                elapsed(started), result.runtimeSec(), measures,
                baseline == null || measures == null ? null : baseline.makespanSec() - measures.makespanSec(),
                result.improvementPercent(), hinted, SCORE_METRIC.get(strategy), baseScore, ownScore,
                baseScore == null || ownScore == null ? null
                        : SchedulingAnalyticsMetrics.improvementPercent(BigDecimal.valueOf(baseScore), BigDecimal.valueOf(ownScore)),
                engine, result.assignments());
    }

    /**
     * Dispatch safeguard: a verified plan that loses to the verified baseline on the strategy's own objective keeps
     * its real numbers but is never offered for applying, so the baseline stays the fallback.
     */
    static Long fallbackScore(Result base, String strategy) {
        // V2.3: only a Java-verified baseline is a fallback, so only its score can withhold a plan. An unverified
        // baseline (or none) leaves verified plans offered, exactly as when the baseline is missing.
        if (base == null || base.metrics() == null || !"PASSED".equals(base.javaValidation())) return null;
        return base.metrics().score(strategy);
    }

    static String safeguard(String errorCode, String javaValidation, Long baselineScore, Long score) {
        if (errorCode != null || baselineScore == null || score == null || !"PASSED".equals(javaValidation)) return errorCode;
        return score > baselineScore ? WORSE_THAN_BASELINE : null;
    }

    private SolverAdapter hinted(JsonNode assignments) {
        return (request, timeout) -> {
            var envelope = JSON.createObjectNode();
            envelope.set("request", JSON.readTree(request));
            envelope.set("assignments", assignments);
            return warm.solve(SchedulerContractHashes.canonical(envelope), timeout);
        };
    }

    private static long elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }
}
