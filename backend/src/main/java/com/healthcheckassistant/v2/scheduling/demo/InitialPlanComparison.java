package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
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
                  Map<String, BigDecimal> improvementPercent, @JsonIgnore JsonNode slots) {}

    private final SchedulingAnalyticsComparison comparison;

    InitialPlanComparison(SolverAdapter dispatch, SolverAdapter cpsat) {
        comparison = new SchedulingAnalyticsComparison(dispatch, cpsat);
    }

    Result baseline(DemoScenarioCatalog.Scenario scenario, Duration budget, Runnable solving, Runnable validating)
            throws InterruptedException {
        long started = System.nanoTime();
        var result = comparison.runBaseline(scenario, budget, solving, validating);
        var measures = result.metrics();
        return new Result(BASELINE, "EARLIEST_LEGAL_SLOT_WITH_ARRIVAL_PRIORITY", result.status(),
                result.javaValidation(), result.errorCode(), result.inputHash(), null, null, null, false,
                elapsed(started), null, measures, measures == null ? null : 0L, Map.of(), result.assignments());
    }

    Result strategy(DemoScenarioCatalog.Scenario scenario, String strategy, SchedulingAnalyticsMetrics baseline,
                    Duration budget, Runnable solving, Runnable validating) throws InterruptedException {
        long started = System.nanoTime();
        var result = comparison.runStrategy(scenario, strategy, baseline, budget, solving, validating);
        var measures = result.metrics();
        String status = result.solverStatus();
        if ("OPTIMAL".equals(status) && !result.optimalityProven()) {
            status = measures == null ? "CHECK_FAILED" : "FEASIBLE";
        }
        return new Result(strategy, strategy, status, result.javaValidation(), result.errorCode(), result.inputHash(),
                result.objectiveValue(), result.bestBound(), result.relativeGap(), result.optimalityProven(),
                elapsed(started), result.runtimeSec(), measures,
                baseline == null || measures == null ? null : baseline.makespanSec() - measures.makespanSec(),
                result.improvementPercent(), result.assignments());
    }

    private static long elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }
}
