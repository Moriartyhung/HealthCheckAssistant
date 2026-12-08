package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/** Chooses a schedule for analysis without copying solver evidence to a dispatch result. */
final class SchedulingAnalyticsSelection {
    enum Source { GENERAL_DISPATCH, CP_SAT, NONE }

    record Selected(Source source, Long objective, SchedulingAnalyticsMetrics metrics, JsonNode assignments) {}

    private SchedulingAnalyticsSelection() {}

    static Selected select(SchedulingAnalyticsComparison.Baseline baseline, SchedulingAnalyticsComparison.Strategy solver) {
        var general = baseline.metrics() != null && "PASSED".equals(baseline.javaValidation())
                && "PASSED".equals(baseline.hardConstraintValidation()) ? baseline.metrics() : null;
        var optimized = solver.metrics() != null && "PASSED".equals(solver.javaValidation())
                && "PASSED".equals(solver.hardConstraintValidation()) ? solver.metrics() : null;
        Long generalScore = general == null ? null : general.score(solver.strategy());
        Long solverScore = optimized == null ? null : optimized.score(solver.strategy());
        return switch (choose(generalScore, solverScore)) {
            case GENERAL_DISPATCH -> new Selected(Source.GENERAL_DISPATCH, generalScore, general, baseline.assignments());
            case CP_SAT -> new Selected(Source.CP_SAT, solverScore, optimized, solver.assignments());
            case NONE -> new Selected(Source.NONE, null, null, JsonNodeFactory.instance.arrayNode());
        };
    }

    static Source choose(Long general, Long optimized) {
        if (optimized != null && (general == null || optimized <= general)) return Source.CP_SAT;
        return general == null ? Source.NONE : Source.GENERAL_DISPATCH;
    }
}
