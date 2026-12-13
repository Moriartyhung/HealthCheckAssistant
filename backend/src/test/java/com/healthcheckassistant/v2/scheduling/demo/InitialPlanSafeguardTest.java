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
}
