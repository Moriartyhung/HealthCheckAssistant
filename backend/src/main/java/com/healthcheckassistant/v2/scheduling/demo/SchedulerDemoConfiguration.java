package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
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
    @Bean @Lazy
    SchedulerDemoService schedulerDemoService(SchedulerDemoAccess access) {
        if (!access.enabled()) throw new V2ApiException(503, "FEATURE_DISABLED", "本機排程展示尚未啟用");
        return new SchedulerDemoService(new DemoScenarioCatalog(), adapter(), Duration.ofMinutes(15));
    }

    private static SolverAdapter adapter() {
        String executable = System.getenv("V2_SCHEDULER_DEMO_PYTHON");
        String directory = System.getenv("V2_SCHEDULER_DEMO_SCRIPT_DIR");
        String prototype = System.getenv("V2_SCHEDULER_DEMO_PYTHONPATH");
        SolverAdapter unavailable = (bytes, timeout) -> { throw new SolverAdapter.Unavailable(); };
        if (executable == null || directory == null) return unavailable;
        try {
            Path python = Path.of(executable);
            Path cwd = Path.of(directory);
            Path source = prototype == null || prototype.isBlank() ? null : Path.of(prototype);
            if (!python.isAbsolute() || !Files.isRegularFile(python) || !cwd.isAbsolute()
                    || !Files.isRegularFile(cwd.resolve("strategy.py"))
                    || source != null && (!source.isAbsolute() || !Files.isDirectory(source))) return unavailable;
            return PythonSubprocessSolverAdapter.isolatedScript(python, cwd, Path.of("strategy.py"), source,
                    new PythonSubprocessSolverAdapter.Limits(DemoScenarioCatalog.MAX_BYTES, 512_000, 32_000));
        } catch (IllegalArgumentException e) { // Invalid operator paths are reported as unavailable.
            return unavailable;
        }
    }
}
