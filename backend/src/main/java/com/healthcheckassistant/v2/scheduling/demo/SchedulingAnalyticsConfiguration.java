package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.security.SchedulerDemoAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/** Keeps resource-heavy analytics work on its own worker, under the existing local demo guard. */
@Configuration(proxyBeanMethods = false)
class SchedulingAnalyticsConfiguration {
    private static final PythonSubprocessSolverAdapter.Limits TRANSPORT =
            new PythonSubprocessSolverAdapter.Limits(2_000_000, 2_000_000, 32_000);

    @Bean @Lazy
    SchedulingAnalyticsService schedulingAnalyticsService(SchedulerDemoAccess access, ObjectMapper json) {
        if (!access.enabled()) throw new V2ApiException(503, "FEATURE_DISABLED", "本機排程展示尚未啟用");
        return new SchedulingAnalyticsService(new SchedulingAnalyticsCatalog(), adapter("baseline_dispatch.py"),
                adapter("strategy.py"), adapter("analytics_warm_start.py"), json);
    }

    private static SolverAdapter adapter(String script) {
        return SchedulerDemoConfiguration.adapter(script, System.getenv("V2_SCHEDULER_DEMO_PYTHON"),
                System.getenv("V2_SCHEDULER_DEMO_SCRIPT_DIR"), System.getenv("V2_SCHEDULER_DEMO_PYTHONPATH"), TRANSPORT);
    }
}
