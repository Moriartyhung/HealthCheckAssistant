package com.healthcheckassistant.v2.scheduling.demo;

import java.util.Locale;

/**
 * V2.3: which scheduler implementation the integrated product flow runs. Both engines read and return the same
 * wire contracts (hc-scheduler-offline/0.3, hc-scheduler-dynamic/0.1), and Java verifies both with the same
 * independent validators; only the Python model and search differ (docs/V2.3_SCHEDULER_RESEARCH_REPORT.md).
 * V2.2 stays available as the comparison baseline ({@code V2_SCHEDULER_ENGINE=V22}).
 */
enum SchedulerEngine {
    V22("V2.2", "strategy.py", "analytics_warm_start.py", "dynamic_analysis.py", 1),
    V23("V2.3", "strategy_v23.py", "strategy_v23.py", "dynamic_analysis_v23.py", 8);

    final String label;
    final String strategyScript;
    final String warmStartScript;
    final String dynamicScript;
    /** Highest CP-SAT worker count the engine's dynamic replan accepts (the V2.2 contract pins one). */
    final int maxReplanWorkers;

    SchedulerEngine(String label, String strategyScript, String warmStartScript, String dynamicScript,
                    int maxReplanWorkers) {
        this.label = label;
        this.strategyScript = strategyScript;
        this.warmStartScript = warmStartScript;
        this.dynamicScript = dynamicScript;
        this.maxReplanWorkers = maxReplanWorkers;
    }

    /** Blank selects V2.3; anything that is neither V22 nor V23 is an operator error, never a silent fallback. */
    static SchedulerEngine parse(String value) {
        if (value == null || value.isBlank()) return V23;
        return switch (value.trim().toUpperCase(Locale.ROOT).replace(".", "")) {
            case "V22" -> V22;
            case "V23" -> V23;
            default -> throw new IllegalArgumentException("V2_SCHEDULER_ENGINE must be V22 or V23");
        };
    }

    /** Replan workers actually used: the configured count, clamped to what this engine's contract accepts. */
    int replanWorkers(int configured) {
        return Math.max(1, Math.min(configured, maxReplanWorkers));
    }
}
