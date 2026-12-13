package com.healthcheckassistant.v2.scheduling.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** The dispatch baseline is the fallback: a verified strategy plan worse on its own objective is not offered. */
class InitialPlanSafeguardTest {
    @Test
    void worseVerifiedPlanIsWithheldButEqualOrBetterPlansStayOffered() {
        assertEquals(InitialPlanComparison.WORSE_THAN_BASELINE, InitialPlanComparison.safeguard(null, "PASSED", 7740L, 7741L));
        assertNull(InitialPlanComparison.safeguard(null, "PASSED", 7740L, 7740L));
        assertNull(InitialPlanComparison.safeguard(null, "PASSED", 7740L, 7050L));
    }

    @Test
    void existingFailuresAndMissingDataAreNotRelabelled() {
        assertEquals("SOLVER_TIMEOUT", InitialPlanComparison.safeguard("SOLVER_TIMEOUT", "NOT_RUN", 7740L, null));
        assertNull(InitialPlanComparison.safeguard(null, "PASSED", null, 9000L));
        assertNull(InitialPlanComparison.safeguard(null, "FAILED", 7740L, 9000L));
    }

    @Test
    void everyStrategyHasAnObjectiveMetric() {
        SchedulerDemoService.STRATEGIES.forEach(strategy ->
                assertEquals(true, InitialPlanComparison.SCORE_METRIC.containsKey(strategy), strategy));
    }

    @Test
    void onlyAJavaVerifiedBaselineCanWithholdAPlan() {
        var metrics = new SchedulingAnalyticsMetrics(107250, java.math.BigDecimal.ONE, 2580, 7740, java.math.BigDecimal.ONE,
                0, java.math.BigDecimal.ONE, 1470, 6, java.util.Map.of());
        assertEquals(7740L, InitialPlanComparison.fallbackScore(baseline("PASSED", metrics), "MIN_MAKESPAN"));
        // An unverified baseline is not a fallback: it cannot withhold a verified plan (V2.3 check of the safeguard).
        assertNull(InitialPlanComparison.fallbackScore(baseline("FAILED", metrics), "MIN_MAKESPAN"));
        assertNull(InitialPlanComparison.fallbackScore(baseline("PASSED", null), "MIN_MAKESPAN"));
        assertNull(InitialPlanComparison.fallbackScore(null, "MIN_MAKESPAN"));
    }

    private static InitialPlanComparison.Result baseline(String javaValidation, SchedulingAnalyticsMetrics metrics) {
        return new InitialPlanComparison.Result(InitialPlanComparison.BASELINE, "EARLIEST_LEGAL_SLOT_WITH_ARRIVAL_PRIORITY",
                "COMPLETE", javaValidation, null, null, null, null, null, false, 0, null, metrics, null, java.util.Map.of(),
                false, null, null, null, null, null, null);
    }
}
