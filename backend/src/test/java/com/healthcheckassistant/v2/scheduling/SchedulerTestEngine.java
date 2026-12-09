package com.healthcheckassistant.v2.scheduling;

import java.util.Locale;

/**
 * V2.3: real-solver tests run the scheduler selected by {@code -Dscheduler.engine} (V23 by default, V22 for the
 * V2.2 regression run). Both engines share the wire contracts and every Java verifier; only the scripts differ.
 */
public final class SchedulerTestEngine {
    private SchedulerTestEngine() {}

    public static boolean v22() {
        return "V22".equals(System.getProperty("scheduler.engine", "V23").toUpperCase(Locale.ROOT).replace(".", ""));
    }

    public static String strategy() { return v22() ? "strategy.py" : "strategy_v23.py"; }

    public static String warmStart() { return v22() ? "analytics_warm_start.py" : "strategy_v23.py"; }

    public static String dynamicAnalysis() { return v22() ? "dynamic_analysis.py" : "dynamic_analysis_v23.py"; }

    public static String dynamicReplan() { return v22() ? "dynamic_replan.py" : "dynamic_replan_v23.py"; }
}
