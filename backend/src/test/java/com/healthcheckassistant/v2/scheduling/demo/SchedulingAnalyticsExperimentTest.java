package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SyntheticSnapshotEvidence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.analytics.experiment", matches = "true")
class SchedulingAnalyticsExperimentTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int REPETITIONS = 2;
    private static final List<String> WAITING = List.of("MIN_TOTAL_WAITING_TIME", "MIN_MAX_WAITING_TIME");

    record Environment(String startedAt, String javaVersion, String pythonAndOrTools,
                       String operatingSystem, String architecture, String processor, int logicalProcessors,
                       int repetitions) {}

    record Input(String fixture, String fixtureInputHash, String experimentalInputHash, String snapshotHash,
                 JsonNode solverLimits, JsonNode visitDueSec, SchedulingAnalyticsComparison.Baseline generalDispatch) {}

    record Trial(String startedAt, int repetition, String mode, String inputFile, double subprocessAndVerificationSec,
                 JsonNode rawCpSatReply, SchedulingAnalyticsComparison.Strategy verifiedCpSat,
                 SchedulingAnalyticsSelection.Selected selected) {}

    @Test void runPairedWaitingExperimentsThenCohortComparisons() throws Exception {
        Path python = Path.of(System.getProperty("scheduler.strategy.python")).toAbsolutePath();
        Path destination = Files.createDirectories(Path.of(System.getProperty("scheduler.analytics.output", "target")));
        Path run = Files.createTempDirectory(destination, "warm-start-");
        System.out.println("Analytics experiment output: " + run.toAbsolutePath());
        write(run, "environment.json", new Environment(Instant.now().toString(), System.getProperty("java.version"),
                runtimeVersion(python), System.getProperty("os.name") + " " + System.getProperty("os.version"),
                System.getProperty("os.arch"), System.getenv("PROCESSOR_IDENTIFIER"),
                Runtime.getRuntime().availableProcessors(), REPETITIONS));

        var dispatch = adapter(python, "baseline_dispatch.py");
        var cold = adapter(python, "strategy.py");
        var warm = adapter(python, "analytics_warm_start.py");
        var preparer = new SchedulingAnalyticsComparison(dispatch, cold);
        var ten = scenario(10);
        for (int budget : List.of(5, 15, 30)) {
            var treatment = withBudget(ten, budget);
            var baseline = preparer.runBaseline(treatment, Duration.ofSeconds(30));
            assertEquals("PASSED", baseline.javaValidation(), "Warm start requires a verified complete baseline");
            String inputFile = "input-010-" + budget + "s.json";
            writeInput(run, inputFile, ten, treatment, baseline);
            for (String strategy : WAITING) {
                for (int repetition = 1; repetition <= REPETITIONS; repetition++) {
                    // Alternate the order so neither treatment consistently runs first.
                    for (boolean hinted : repetition == 1 ? List.of(false, true) : List.of(true, false)) {
                        trial(run, inputFile, treatment, baseline, strategy, repetition, hinted,
                                dispatch, hinted ? warm : cold);
                    }
                }
            }
        }
        for (int size : List.of(30, 50, 100)) {
            var cohort = scenario(size);
            var baseline = preparer.runBaseline(cohort, Duration.ofSeconds(45));
            String inputFile = String.format(Locale.ROOT, "input-%03d.json", size);
            writeInput(run, inputFile, cohort, cohort, baseline);
            for (String strategy : SchedulerDemoService.STRATEGIES) {
                trial(run, inputFile, cohort, baseline, strategy, 1, false, dispatch, cold);
            }
        }
        write(run, "completed.json", Map.of("completedAt", Instant.now().toString(), "totalTrials", 36));
    }

    @Test void runLargeWarmAgainstArchivedCold() throws Exception {
        Path python = Path.of(System.getProperty("scheduler.strategy.python")).toAbsolutePath();
        Path destination = Files.createDirectories(Path.of(System.getProperty("scheduler.analytics.output", "target")));
        Path coldRun = Path.of(System.getProperty("scheduler.analytics.coldArchive"));
        Path run = Files.createTempDirectory(destination, "large-warm-");
        System.out.println("Analytics large warm output: " + run.toAbsolutePath());
        write(run, "environment.json", new Environment(Instant.now().toString(), System.getProperty("java.version"),
                runtimeVersion(python), System.getProperty("os.name") + " " + System.getProperty("os.version"),
                System.getProperty("os.arch"), System.getenv("PROCESSOR_IDENTIFIER"),
                Runtime.getRuntime().availableProcessors(), 1));
        Files.copy(coldRun.resolve("environment.json"), run.resolve("cold-environment.json"));
        var dispatch = adapter(python, "baseline_dispatch.py");
        var warm = adapter(python, "analytics_warm_start.py");
        var preparer = new SchedulingAnalyticsComparison(dispatch, warm);
        for (int size : List.of(30, 50, 100)) {
            var cohort = scenario(size);
            var baseline = preparer.runBaseline(cohort, Duration.ofSeconds(45));
            assertEquals("PASSED", baseline.javaValidation());
            assertEquals("PASSED", baseline.hardConstraintValidation());
            String inputFile = String.format(Locale.ROOT, "input-%03d.json", size);
            var archived = JSON.readTree(coldRun.resolve(inputFile).toFile());
            var limits = cohort.input().at("/payload/run/solverLimits");
            assertEquals(cohort.evidence().inputHash(), archived.path("experimentalInputHash").asText());
            assertEquals(cohort.evidence().snapshotHash(), archived.path("snapshotHash").asText());
            assertEquals(limits, archived.get("solverLimits"));
            assertEquals(cohort.due(), archived.get("visitDueSec"));
            assertEquals(JSON.valueToTree(baseline.assignments()), archived.at("/generalDispatch/assignments"));
            writeInput(run, inputFile, cohort, cohort, baseline);
            for (String strategy : SchedulerDemoService.STRATEGIES) {
                String coldFile = String.format(Locale.ROOT, "%03d-%02ds-%s-cold-r1.json",
                        size, limits.path("wallTimeSec").intValue(), strategy);
                Files.copy(coldRun.resolve(coldFile), run.resolve(coldFile));
                trial(run, inputFile, cohort, baseline, strategy, 1, true, dispatch, warm);
            }
        }
        write(run, "completed.json", Map.of("completedAt", Instant.now().toString(), "warmTrials", 12, "coldTrials", 12));
    }

    private static void trial(Path run, String inputFile, DemoScenarioCatalog.Scenario scenario,
                              SchedulingAnalyticsComparison.Baseline baseline, String strategy, int repetition,
                              boolean hinted, SolverAdapter dispatch, SolverAdapter solver) throws Exception {
        var raw = new byte[1][];
        SolverAdapter observed = (request, timeout) -> {
            byte[] command = request;
            if (hinted) {
                var wrapper = JSON.createObjectNode();
                wrapper.set("request", JSON.readTree(request));
                wrapper.set("assignments", baseline.assignments());
                command = SchedulerContractHashes.canonical(wrapper);
            }
            raw[0] = solver.solve(command, timeout);
            return raw[0];
        };
        String started = Instant.now().toString();
        long tick = System.nanoTime();
        long budget = scenario.input().at("/payload/run/solverLimits/wallTimeSec").longValue();
        var verified = new SchedulingAnalyticsComparison(dispatch, observed)
                .runStrategy(scenario, strategy, baseline.metrics(), Duration.ofSeconds(budget + 15));
        double elapsed = (System.nanoTime() - tick) / 1_000_000_000.0;
        var selected = SchedulingAnalyticsSelection.select(baseline, verified);
        var reply = archiveReply(raw[0]);
        String mode = hinted ? "warm" : "cold";
        String name = String.format(Locale.ROOT, "%03d-%02ds-%s-%s-r%d.json",
                scenario.label().visitCount(), budget, strategy, mode, repetition);
        write(run, name, new Trial(started, repetition, mode, inputFile, elapsed, reply, verified, selected));
        System.out.printf(Locale.ROOT, "%s %s objective=%s selected=%s%n",
                name, verified.solverStatus(), verified.objectiveValue(), selected.source());
        assertEquals(scenario.evidence().inputHash(), verified.inputHash());
        if (baseline.metrics() == null) assertTrue(verified.improvementPercent().isEmpty());
    }

    static JsonNode archiveReply(byte[] raw) {
        if (raw == null) return null;
        try {
            var value = JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw);
            if (value != null && value.isObject()) return value;
        } catch (IOException invalidJson) {
            // Preserve unparseable subprocess output verbatim.
        }
        return JSON.createObjectNode().put("encoding", "base64")
                .put("data", Base64.getEncoder().encodeToString(raw));
    }

    private static void writeInput(Path run, String name, DemoScenarioCatalog.Scenario fixture,
                                   DemoScenarioCatalog.Scenario treatment,
                                   SchedulingAnalyticsComparison.Baseline baseline) throws IOException {
        write(run, name, new Input(fixture.label().id(), fixture.evidence().inputHash(), treatment.evidence().inputHash(),
                treatment.evidence().snapshotHash(), treatment.input().at("/payload/run/solverLimits"),
                treatment.due(), baseline));
    }

    private static DemoScenarioCatalog.Scenario scenario(int size) {
        return DemoScenarioCatalog.load(String.format(Locale.ROOT, "integrated-scale-%03d", size),
                size + " visits", "Synthetic comparison", DemoScenarioCatalog.Limits.INTEGRATED);
    }

    private static DemoScenarioCatalog.Scenario withBudget(DemoScenarioCatalog.Scenario base, int budget) {
        ObjectNode input = base.input().deepCopy();
        ((ObjectNode) input.at("/payload/run/solverLimits")).put("wallTimeSec", budget);
        String hash = SchedulerContractHashes.inputHash(input);
        input.put("inputHash", hash);
        var original = base.evidence();
        assertEquals(original.snapshotHash(), SchedulerContractHashes.snapshotHash(input.get("payload")));
        var evidence = new SyntheticSnapshotEvidence(original.snapshotId(), original.snapshotHash(),
                hash, original.baseRevisionHash(), original.validFrom(), original.expiresAt());
        return new DemoScenarioCatalog.Scenario(base.label(), input, base.due(), evidence,
                base.tasks(), base.exams(), base.visits());
    }

    private static SolverAdapter adapter(Path executable, String script) {
        return PythonSubprocessSolverAdapter.isolatedScript(executable, Path.of("../scheduler-offline"),
                Path.of(script), null, new PythonSubprocessSolverAdapter.Limits(2_000_000, 2_000_000, 32_000));
    }

    private static String runtimeVersion(Path python) throws IOException, InterruptedException {
        var process = new ProcessBuilder(python.toString(), "-B", "-c",
                "import platform, ortools; print(platform.python_version(), ortools.__version__)")
                .redirectErrorStream(true).start();
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("Python version probe timed out");
        }
        if (process.exitValue() != 0) throw new IOException("Python runtime version is unavailable");
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    }

    private static void write(Path run, String name, Object value) throws IOException {
        try (var out = Files.newOutputStream(run.resolve(name), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            JSON.writerWithDefaultPrettyPrinter().writeValue(out, value);
        }
    }
}
