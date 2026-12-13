package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.healthcheckassistant.v2.scheduling.contract.AnalyticsBaselineVerifier;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeoutException;

/** Runs a comparison over one pinned synthetic fixture without HTTP, persistence or publication. */
final class SchedulingAnalyticsComparison {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final SolverAdapter dispatch;
    private final SolverAdapter cpsat;

    record Baseline(String status, String javaValidation, String hardConstraintValidation, String errorCode,
                    String inputHash, SchedulingAnalyticsMetrics metrics, JsonNode assignments,
                    JsonNode omissions, JsonNode unassignedTaskIds) {}

    record Strategy(String strategy, String solverStatus, String objectiveValue, String bestBound, String relativeGap,
                    String runtimeSec, boolean optimalityProven, String javaValidation, String hardConstraintValidation,
                    String errorCode, String inputHash, SchedulingAnalyticsMetrics metrics, Long baselineObjective,
                    Map<String, BigDecimal> improvementPercent, Map<String, BigDecimal> utilizationChangePoints,
                    JsonNode assignments) {}

    record Report(String reportVersion, String scenarioId, int visitCount, long horizonSec, String inputHash,
                  String dataClass, String startedAt, String completedAt, long solverTimeLimitSec, int solverWorkers,
                  String baselineMethod, Baseline baseline, List<Strategy> strategies) {}

    SchedulingAnalyticsComparison(SolverAdapter dispatch, SolverAdapter cpsat) {
        this.dispatch = dispatch;
        this.cpsat = cpsat;
    }

    Report run(DemoScenarioCatalog.Scenario scenario) throws InterruptedException {
        String startedAt = Instant.now().toString();
        var baseline = runBaseline(scenario, Duration.ofSeconds(10));
        var limits = scenario.input().at("/payload/run/solverLimits");
        long wallTime = limits.path("wallTimeSec").longValue();
        var strategies = new ArrayList<Strategy>();
        for (String strategy : SchedulerDemoService.STRATEGIES) {
            strategies.add(runStrategy(scenario, strategy, baseline.metrics(), Duration.ofSeconds(wallTime + 15)));
        }
        return new Report("hc-scheduling-analytics/0.1", scenario.label().id(), scenario.label().visitCount(),
                scenario.label().horizonSec(), scenario.evidence().inputHash(), "SYNTHETIC",
                startedAt, Instant.now().toString(), wallTime, limits.path("numWorkers").intValue(),
                "EARLIEST_LEGAL_SLOT_WITH_ARRIVAL_PRIORITY", baseline, List.copyOf(strategies));
    }

    Baseline runBaseline(DemoScenarioCatalog.Scenario scenario, Duration timeout) throws InterruptedException {
        return runBaseline(scenario, timeout, () -> {}, () -> {});
    }

    Baseline runBaseline(DemoScenarioCatalog.Scenario scenario, Duration timeout, Runnable solving, Runnable validating)
            throws InterruptedException {
        String hash = scenario.evidence().inputHash();
        try {
            byte[] input = SchedulerContractHashes.canonical(scenario.input());
            solving.run();
            byte[] reply = dispatch.solve(input, timeout);
            var proposal = JSON.readTree(reply);
            if (proposal == null || !proposal.path("inputHash").asText().equals(hash)) {
                return unavailableBaseline(hash, "CHECK_FAILED", "REJECTED", "RESULT_BINDING_MISMATCH");
            }
            if ("INCOMPLETE".equals(proposal.path("status").asText())) {
                return new Baseline("INCOMPLETE", "NOT_RUN", "NOT_RUN", "BASELINE_UNASSIGNED_TASKS",
                        hash, null, empty(), empty(), proposal.path("unassignedTaskIds"));
            }
            validating.run();
            var verdict = AnalyticsBaselineVerifier.validate(scenario.input(), proposal);
            if (!verdict.accepted()) {
                return unavailableBaseline(hash, "CHECK_FAILED", "REJECTED", verdict.code());
            }
            var assignments = proposal.get("assignments");
            return new Baseline("COMPLETE", "PASSED", "PASSED", null, hash,
                    metrics(scenario, assignments), assignments, proposal.get("omissions"), empty());
        } catch (TimeoutException timedOut) {
            return unavailableBaseline(hash, "TIMEOUT", "NOT_RUN", "BASELINE_TIMEOUT");
        } catch (SolverAdapter.Unavailable | IOException unavailable) {
            return unavailableBaseline(hash, "ERROR", "NOT_RUN", "BASELINE_EXECUTION_FAILED");
        }
    }

    Strategy runStrategy(DemoScenarioCatalog.Scenario scenario, String strategy,
                                 SchedulingAnalyticsMetrics baseline, Duration timeout) throws InterruptedException {
        return runStrategy(scenario, strategy, baseline, timeout, () -> {}, () -> {});
    }

    Strategy runStrategy(DemoScenarioCatalog.Scenario scenario, String strategy, SchedulingAnalyticsMetrics baseline,
                         Duration timeout, Runnable solving, Runnable validating) throws InterruptedException {
        String hash = scenario.evidence().inputHash();
        try {
            var initial = SchedulerDemoService.prepareInitial(scenario, strategy);
            solving.run();
            byte[] reply = cpsat.solve(initial.input(), timeout);
            var status = initial.verifier().boundStatus(reply);
            if (List.of("UNKNOWN", "INFEASIBLE").contains(status.status())) {
                String error = "INFEASIBLE".equals(status.status()) && baseline != null
                        ? "ANALYTICS_INFEASIBILITY_CONTRADICTION" : null;
                return unavailableStrategy(strategy, hash, status.status(), "NOT_RUN", error, status.runtimeSec());
            }
            if (!List.of("OPTIMAL", "FEASIBLE").contains(status.status())) {
                return unavailableStrategy(strategy, hash, status.status(), "NOT_RUN", status.status(), status.runtimeSec());
            }
            validating.run();
            var verified = initial.verifier().verify(reply);
            var result = verified.result();
            var assignments = result.get("assignments");
            var measures = metrics(scenario, assignments);
            var solver = result.get("solver");
            String objective = solver.path("objectiveValue").textValue();
            String bound = solver.path("bestBound").textValue();
            String gap = bound == null ? null : solver.path("relativeGap").textValue();
            boolean proven = "OPTIMAL".equals(status.status()) && bound != null && gap != null
                    && "PROVEN_OPTIMAL".equals(solver.path("terminationReason").asText())
                    && new BigDecimal(objective).compareTo(new BigDecimal(bound)) == 0;
            long score = measures.score(strategy);
            Long baselineObjective = baseline == null ? null : baseline.score(strategy);
            if (!Long.toString(score).equals(objective)) {
                return unavailableStrategy(strategy, hash, status.status(), "PASSED",
                        "ANALYTICS_OBJECTIVE_MISMATCH", status.runtimeSec());
            }
            if (baselineObjective != null && bound != null
                    && new BigDecimal(bound).compareTo(BigDecimal.valueOf(baselineObjective)) > 0) {
                return unavailableStrategy(strategy, hash, status.status(), "PASSED",
                        "ANALYTICS_BOUND_CONTRADICTION", status.runtimeSec());
            }
            return new Strategy(strategy, status.status(), objective, bound, gap, status.runtimeSec(),
                    proven, "PASSED", "PASSED", null, hash, measures, baselineObjective,
                    improvements(baseline, measures), utilizationChanges(baseline, measures), assignments);
        } catch (SchedulerContractException rejected) {
            return unavailableStrategy(strategy, hash, "CHECK_FAILED", "REJECTED", rejected.code(), null);
        } catch (TimeoutException timedOut) {
            return unavailableStrategy(strategy, hash, "TIMEOUT", "NOT_RUN", "SOLVER_TIMEOUT", null);
        } catch (SolverAdapter.Unavailable | IOException unavailable) {
            return unavailableStrategy(strategy, hash, "SOLVER_ERROR", "NOT_RUN", "SOLVER_EXECUTION_FAILED", null);
        }
    }

    private static SchedulingAnalyticsMetrics metrics(DemoScenarioCatalog.Scenario scenario, JsonNode assignments) {
        return SchedulingAnalyticsMetrics.calculate(scenario.input().path("payload"), scenario.due(), assignments);
    }

    private static Map<String, BigDecimal> improvements(SchedulingAnalyticsMetrics before,
                                                        SchedulingAnalyticsMetrics after) {
        if (before == null) return Map.of();
        var result = new LinkedHashMap<String, BigDecimal>();
        var afterValues = values(after);
        values(before).forEach((key, value) ->
                result.put(key, SchedulingAnalyticsMetrics.improvementPercent(value, afterValues.get(key))));
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, BigDecimal> values(SchedulingAnalyticsMetrics value) {
        return Map.of(
                "totalWaitingSec", BigDecimal.valueOf(value.totalWaitingSec()),
                "averageWaitingSec", value.averageWaitingSec(),
                "maxWaitingSec", BigDecimal.valueOf(value.maxWaitingSec()),
                "makespanSec", BigDecimal.valueOf(value.makespanSec()),
                "averageVisitDurationSec", value.averageVisitDurationSec(),
                "totalTravelSec", BigDecimal.valueOf(value.totalTravelSec()),
                "averageTravelSec", value.averageTravelSec(),
                "totalTardinessSec", BigDecimal.valueOf(value.totalTardinessSec()),
                "tardyVisits", BigDecimal.valueOf(value.tardyVisits()));
    }

    private static Map<String, BigDecimal> utilizationChanges(SchedulingAnalyticsMetrics before,
                                                               SchedulingAnalyticsMetrics after) {
        if (before == null) return Map.of();
        var changes = new TreeMap<String, BigDecimal>();
        before.stationUtilizationPercent().forEach((station, baselineRate) -> {
            var candidateRate = after.stationUtilizationPercent().get(station);
            changes.put(station, baselineRate == null || candidateRate == null ? null
                    : candidateRate.subtract(baselineRate));
        });
        return Collections.unmodifiableMap(changes);
    }

    private static Baseline unavailableBaseline(String hash, String status, String validation, String error) {
        return new Baseline(status, validation, validation, error, hash, null, empty(), empty(), empty());
    }

    private static Strategy unavailableStrategy(String strategy, String hash, String status,
                                                String validation, String error, String runtime) {
        return new Strategy(strategy, status, null, null, null, runtime, false, validation, validation,
                error, hash, null, null, Map.of(), Map.of(), empty());
    }

    private static JsonNode empty() { return JsonNodeFactory.instance.arrayNode(); }
}
