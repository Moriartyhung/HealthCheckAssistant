package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.security.PlanStoreApiMode;
import com.healthcheckassistant.v2.security.SchedulerDemoAccess;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.sql.Connection;
import java.sql.SQLNonTransientConnectionException;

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

    @Bean @Lazy
    @Profile("v2-local-dev")
    @ConditionalOnProperty(name = IntegratedDemoController.ENABLE, havingValue = "true")
    IntegratedDemoService integratedDemoService(SchedulerDemoAccess access, SchedulerDemoWorker worker,
                                                @Value("${V2_SCHEDULER_INTEGRATED_SINGLE_PATIENT:false}") boolean singlePatient,
                                                @Value("${V2_SCHEDULER_INTEGRATED_COHORT:10}") int cohort,
                                                @Value("${V2_SCHEDULER_INITIAL_WORKERS:" + DEFAULT_INITIAL_WORKERS + "}")
                                                int initialWorkers,
                                                @Value("${V2_SCHEDULER_ENGINE:V23}") String engineName,
                                                @Value("${V2_SCHEDULER_REPLAN_WORKERS:" + DEFAULT_REPLAN_WORKERS + "}")
                                                int replanWorkers) {
        requireEnabled(access);
        var size = singlePatient ? IntegratedDemoFixture.Cohort.SINGLE : IntegratedDemoFixture.Cohort.forDemo(cohort);
        var engine = SchedulerEngine.parse(engineName);
        return new IntegratedDemoService(adapter(engine.strategyScript, INTEGRATED_LIMITS),
                new DynamicRouteAnalysis(adapter(engine.dynamicScript, INTEGRATED_LIMITS)), worker, size,
                new InMemoryPlanStore(), adapter("baseline_dispatch.py", INTEGRATED_LIMITS),
                adapter(engine.warmStartScript, INTEGRATED_LIMITS), initialWorkers, engine,
                engine.replanWorkers(replanWorkers));
    }

    /** V2.3: CP-SAT workers of a dynamic replan (the V2.2 engine always uses one). */
    static final int DEFAULT_REPLAN_WORKERS = 2;

    /**
     * V2.2 scheduler improvement: CP-SAT workers of the initial comparison. With one worker CP-SAT runs no LNS
     * portfolio; on the 100-visit cohort four workers turned every strategy from "no better than the baseline"
     * into a verified improvement (docs/V2.2_SCHEDULER_IMPROVEMENT_REPORT.md). Replans keep one worker.
     */
    static final int DEFAULT_INITIAL_WORKERS = 4;

    /** V2.1 U1: synthetic patient accounts exist only for the patients of the running cohort. */
    @Bean
    @Profile("v2-local-dev")
    @ConditionalOnProperty(name = IntegratedDemoController.ENABLE, havingValue = "true")
    com.healthcheckassistant.v2.security.DemoPatientDirectory demoPatientDirectory(
            ObjectProvider<IntegratedDemoService> integratedDemoService) {
        return patientId -> integratedDemoService.getObject().hasPatient(patientId);
    }

    /** V2.1 A2: the demo state for the plan-store API (P1–P4); only in the synthetic demo mode of PlanStoreApiMode. */
    @Bean
    @Conditional(PlanStoreApiMode.Demo.class)
    IntegratedDemoPlanStore integratedDemoPlanStore(ObjectProvider<IntegratedDemoService> integratedDemoService) {
        return new IntegratedDemoPlanStore(integratedDemoService::getObject);
    }

    @Bean
    @Profile("v2-local-dev")
    @ConditionalOnProperty(name = IntegratedDemoController.ENABLE, havingValue = "true")
    AbstractDataSource integratedDemoDataSource() {
        // Keep legacy controllers constructible while disabling every JDBC path in this display mode.
        return new AbstractDataSource() {
            @Override public Connection getConnection() throws SQLNonTransientConnectionException {
                throw new SQLNonTransientConnectionException("JDBC is disabled in the synthetic demo");
            }
            @Override public Connection getConnection(String username, String password)
                    throws SQLNonTransientConnectionException {
                return getConnection();
            }
        };
    }

    private static void requireEnabled(SchedulerDemoAccess access) {
        if (!access.enabled()) throw new V2ApiException(503, "FEATURE_DISABLED", "本機排程展示尚未啟用");
    }

    /** Stage 05 analysis pages keep their original transport ceiling. */
    static final PythonSubprocessSolverAdapter.Limits ANALYSIS_LIMITS =
            new PythonSubprocessSolverAdapter.Limits(DemoScenarioCatalog.MAX_BYTES, 512_000, 32_000);
    /** The integrated cohort exchanges up to 100 visits; this matches the 2,000,000-byte contract ceiling. */
    static final PythonSubprocessSolverAdapter.Limits INTEGRATED_LIMITS =
            new PythonSubprocessSolverAdapter.Limits(2_000_000, 2_000_000, 32_000);

    private static SolverAdapter adapter(String script) {
        return adapter(script, ANALYSIS_LIMITS);
    }

    private static SolverAdapter adapter(String script, PythonSubprocessSolverAdapter.Limits limits) {
        return adapter(script, System.getenv("V2_SCHEDULER_DEMO_PYTHON"), System.getenv("V2_SCHEDULER_DEMO_SCRIPT_DIR"),
                System.getenv("V2_SCHEDULER_DEMO_PYTHONPATH"), limits);
    }

    static SolverAdapter adapter(String script, String executable, String directory, String prototype) {
        return adapter(script, executable, directory, prototype, ANALYSIS_LIMITS);
    }

    static SolverAdapter adapter(String script, String executable, String directory, String prototype,
                                 PythonSubprocessSolverAdapter.Limits limits) {
        SolverAdapter unavailable = (bytes, timeout) -> { throw new SolverAdapter.Unavailable(); };
        if (executable == null || directory == null) return unavailable;
        try {
            Path python = Path.of(executable);
            Path cwd = Path.of(directory);
            Path source = prototype == null || prototype.isBlank() ? null : Path.of(prototype);
            if (!python.isAbsolute() || !Files.isRegularFile(python) || !cwd.isAbsolute()
                    || !Files.isRegularFile(cwd.resolve(script))
                    || source != null && (!source.isAbsolute() || !Files.isDirectory(source))) return unavailable;
            return PythonSubprocessSolverAdapter.isolatedScript(python, cwd, Path.of(script), source, limits);
        } catch (IllegalArgumentException e) { // Invalid operator paths are reported as unavailable.
            return unavailable;
        }
    }
}
