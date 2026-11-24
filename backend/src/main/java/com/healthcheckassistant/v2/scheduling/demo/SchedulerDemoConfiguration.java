package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.security.SchedulerDemoAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
class SchedulerDemoConfiguration {
    @Bean
    SchedulerDemoWorker schedulerDemoWorker() { return new SchedulerDemoWorker(); }

    @Bean @Lazy
    SchedulerDemoService schedulerDemoService(SchedulerDemoAccess access, SchedulerDemoWorker worker) {
        requireEnabled(access);
        return new SchedulerDemoService(new DemoScenarioCatalog(), adapter("strategy.py"), Duration.ofMinutes(15), worker);
    }

    @Bean @Lazy
    DynamicDemoService dynamicDemoService(SchedulerDemoAccess access, SchedulerDemoWorker worker) {
        requireEnabled(access);
        return new DynamicDemoService(new DynamicDemoCatalog(), new DynamicRouteAnalysis(adapter("dynamic_analysis.py")),
                worker, Duration.ofMinutes(15), System::nanoTime, access::enabled);
    }

    private static void requireEnabled(SchedulerDemoAccess access) {
        if (!access.enabled()) throw new V2ApiException(503, "FEATURE_DISABLED", "本機排程展示尚未啟用");
    }

    private static SolverAdapter adapter(String script) {
        return adapter(script, System.getenv("V2_SCHEDULER_DEMO_PYTHON"), System.getenv("V2_SCHEDULER_DEMO_SCRIPT_DIR"),
                System.getenv("V2_SCHEDULER_DEMO_PYTHONPATH"));
    }

    static SolverAdapter adapter(String script, String executable, String directory, String prototype) {
        SolverAdapter unavailable = (bytes, timeout) -> { throw new SolverAdapter.Unavailable(); };
        if (executable == null || directory == null) return unavailable;
        try {
            Path python = Path.of(executable);
            Path cwd = Path.of(directory);
            Path source = prototype == null || prototype.isBlank() ? null : Path.of(prototype);
            if (!python.isAbsolute() || !Files.isRegularFile(python) || !cwd.isAbsolute()
                    || !Files.isRegularFile(cwd.resolve(script))
                    || source != null && (!source.isAbsolute() || !Files.isDirectory(source))) return unavailable;
            return PythonSubprocessSolverAdapter.isolatedScript(python, cwd, Path.of(script), source,
                    new PythonSubprocessSolverAdapter.Limits(DemoScenarioCatalog.MAX_BYTES, 512_000, 32_000));
        } catch (IllegalArgumentException e) { // Invalid operator paths are reported as unavailable.
            return unavailable;
        }
    }
}
