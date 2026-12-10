package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V2.2 final scheduling acceptance on the real product path: the same {@link IntegratedDemoService} the Admin Web
 * uses (dispatch baseline, warm start, {@link SchedulerDemoConfiguration#DEFAULT_INITIAL_WORKERS} CP-SAT workers,
 * Java verification, safeguard). Not part of the regression suite; run it explicitly:
 *
 * <pre>
 * mvnw test -Dtest=V22SchedulingAcceptanceTest -Dscheduler.v22.acceptance=&lt;venv python&gt;
 *     [-Dscheduler.v22.sizes=10,30,50,100] [-Dscheduler.v22.repeats=3]
 * </pre>
 *
 * The 100-visit cohort runs {@code repeats} times. Every row is written to
 * {@code target/v22-acceptance/results.jsonl}, with a Markdown summary next to it. While each comparison solves,
 * a probe reads the Admin, Staff and Patient views every 500 ms, so the effect of the solver workers on the other
 * roles sharing the machine is measured, together with system and process CPU load. The test fails only when the
 * product contract is broken (a comparison does not finish, an offered plan is unverified or worse than the
 * baseline); a strategy that does not improve is recorded as it is.
 */
class V22SchedulingAcceptanceTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @EnabledIfSystemProperty(named = "scheduler.v22.acceptance", matches = ".+")
    void comparesEveryCohortOnTheProductPathAndRecordsTheRawResults() throws Exception {
        String python = System.getProperty("scheduler.v22.acceptance");
        String scripts = Path.of("../scheduler-offline").toAbsolutePath().normalize().toString();
        List<Integer> sizes = Arrays.stream(System.getProperty("scheduler.v22.sizes", "10,30,50,100").split(","))
                .map(String::trim).map(Integer::valueOf).toList();
        int repeats = Integer.parseInt(System.getProperty("scheduler.v22.repeats", "3"));
        // V2.3: the engine comes from -Dscheduler.engine (default V23); each engine writes its own folder.
        var engine = SchedulerTestEngine.v22() ? SchedulerEngine.V22 : SchedulerEngine.V23;
        String label = engine == SchedulerEngine.V22 ? "V2.2" : "V2.3";
        Path out = Path.of("target", engine == SchedulerEngine.V22 ? "v22-acceptance" : "v23-acceptance");
        Files.createDirectories(out);
        Path jsonl = out.resolve("results.jsonl");
        Files.writeString(jsonl, "");
        var summary = new StringBuilder("# " + label + " 排程驗收原始結果摘要\n\n")
                .append("- 產生時間：").append(Instant.now()).append('\n')
                .append("- CPU 邏輯核心：").append(Runtime.getRuntime().availableProcessors())
                .append("；Java：").append(System.getProperty("java.version"))
                .append("；作業系統：").append(System.getProperty("os.name")).append('\n')
                .append("- 排程引擎：").append(label).append('\n')
                .append("- 路徑：管理端相同的 IntegratedDemoService（規則式基準、基準起始解、")
                .append(SchedulerDemoConfiguration.DEFAULT_INITIAL_WORKERS).append(" 個 CP-SAT worker、Java 驗算、保底機制）\n\n")
                .append("| 人數 | 次 | 策略 | 狀態 | Java 驗算 | 可套用 | 目標 | 基準 | 方案 | 改善率 | 最佳界限 | Gap | 求解秒數 |\n")
                .append("|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        var probes = new StringBuilder("\n## 求解期間三端回應（每 500 毫秒讀取管理端、工作人員、受檢者畫面）\n\n")
                .append("求解器是獨立的 Python 子程序，所以「Java 程序 CPU」不含求解器本身，「系統 CPU」才反映 CP-SAT worker 的負載。\n\n")
                .append("| 人數 | 次 | 比較總秒數 | 讀取次數 | 中位數 ms | P95 ms | 最大 ms | 系統 CPU 平均／最高 | Java 程序 CPU 平均／最高 |\n")
                .append("|---|---|---|---|---|---|---|---|---|\n");

        for (int size : sizes) {
            var cohort = IntegratedDemoFixture.Cohort.forDemo(size);
            int runs = size == 100 ? repeats : 1;
            int wallSec = new IntegratedDemoFixture(cohort).initial.input().at("/payload/run/solverLimits/wallTimeSec").asInt();
            for (int run = 1; run <= runs; run++) {
                var limits = SchedulerDemoConfiguration.INTEGRATED_LIMITS;
                try (var worker = new SchedulerDemoWorker()) {
                    var service = new IntegratedDemoService(
                            SchedulerDemoConfiguration.adapter(SchedulerTestEngine.strategy(), python, scripts, null, limits),
                            new DynamicRouteAnalysis(SchedulerDemoConfiguration.adapter(SchedulerTestEngine.dynamicAnalysis(), python,
                                    scripts, null, limits)), worker, cohort, new InMemoryPlanStore(),
                            SchedulerDemoConfiguration.adapter("baseline_dispatch.py", python, scripts, null, limits),
                            SchedulerDemoConfiguration.adapter(SchedulerTestEngine.warmStart(), python, scripts, null, limits),
                            SchedulerDemoConfiguration.DEFAULT_INITIAL_WORKERS, engine, 1);
                    var probe = new Probe(service);
                    long started = System.nanoTime();
                    service.compareInitial();
                    probe.start();
                    var view = service.comparison();
                    long deadline = System.nanoTime() + Duration.ofMinutes(15).toNanos();
                    while ("RUNNING".equals(view.status()) && System.nanoTime() < deadline) {
                        Thread.sleep(200);
                        view = service.comparison();
                    }
                    probe.stop();
                    double seconds = (System.nanoTime() - started) / 1e9;
                    assertThat(view.status()).as("%d 人第 %d 次", size, run).isEqualTo("READY");
                    var base = view.candidates().get(0).result();
                    for (var option : view.candidates()) {
                        var r = option.result();
                        ObjectNode row = JSON.valueToTree(r);
                        row.put("cohort", size);
                        row.put("run", run);
                        row.put("selectable", option.candidateVersion() != null);
                        row.put("candidateVersion", option.candidateVersion());
                        row.put("snapshotHash", view.snapshotHash());
                        row.put("solverWorkers", view.solverWorkers());
                        row.put("wallTimeSec", wallSec);
                        Files.writeString(jsonl, JSON.writeValueAsString(row) + "\n", StandardCharsets.UTF_8,
                                java.nio.file.StandardOpenOption.APPEND);
                        if (option.candidateVersion() != null) {
                            assertThat(r.javaValidation()).isEqualTo("PASSED");
                            if (r.objectiveScore() != null) assertThat(r.objectiveScore()).isLessThanOrEqualTo(r.baselineObjectiveValue());
                        }
                        boolean isBase = InitialPlanComparison.BASELINE.equals(r.strategy());
                        summary.append("| ").append(size).append(" | ").append(run).append(" | ").append(r.strategy())
                                .append(" | ").append(r.status()).append(r.errorCode() == null ? "" : "（" + r.errorCode() + "）")
                                .append(" | ").append(r.javaValidation()).append(" | ").append(option.candidateVersion() != null ? "是" : "否")
                                .append(" | ").append(isBase ? "—" : r.objectiveMetric())
                                .append(" | ").append(isBase ? metricsText(base.metrics()) : value(r.baselineObjectiveValue()))
                                .append(" | ").append(isBase ? "—" : value(r.objectiveScore()))
                                .append(" | ").append(isBase ? "—" : percent(r.objectiveImprovementPercent()))
                                .append(" | ").append(value(r.bestBound())).append(" | ").append(gap(r.relativeGap()))
                                .append(" | ").append(r.solverRuntimeSec() == null ? String.format("%.1f", r.elapsedMs() / 1000.0)
                                        : new BigDecimal(r.solverRuntimeSec()).setScale(1, RoundingMode.HALF_UP).toPlainString())
                                .append(" |\n");
                    }
                    probes.append("| ").append(size).append(" | ").append(run).append(" | ").append(String.format("%.1f", seconds))
                            .append(" | ").append(probe.latencies.size()).append(" | ").append(probe.percentile(50))
                            .append(" | ").append(probe.percentile(95)).append(" | ").append(probe.percentile(100))
                            .append(" | ").append(probe.load(probe.system)).append(" | ").append(probe.load(probe.process))
                            .append(" |\n");
                    Files.writeString(out.resolve("summary.md"), summary.toString() + probes, StandardCharsets.UTF_8);
                }
            }
        }
    }

    private static String metricsText(SchedulingAnalyticsMetrics m) {
        return m == null ? "—" : "整批 " + m.makespanSec() + "／總等待 " + m.totalWaitingSec() + "／最長 " + m.maxWaitingSec()
                + "／逾時 " + m.tardyVisits() + " 人 " + m.totalTardinessSec();
    }

    private static String value(Object v) { return v == null ? "—" : v.toString(); }

    private static String percent(BigDecimal v) {
        return v == null ? "—" : v.setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static String gap(String relativeGap) {
        if (relativeGap == null) return "—";
        return new BigDecimal(relativeGap).movePointRight(2).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    /** Reads the three role views like polling clients and samples CPU load while the comparison solves. */
    private static final class Probe {
        private final IntegratedDemoService service;
        private final List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        private final List<Double> system = Collections.synchronizedList(new ArrayList<>());
        private final List<Double> process = Collections.synchronizedList(new ArrayList<>());
        private final AtomicBoolean running = new AtomicBoolean(true);
        private Thread thread;

        Probe(IntegratedDemoService service) { this.service = service; }

        void start() {
            var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            thread = new Thread(() -> {
                while (running.get()) {
                    long t0 = System.nanoTime();
                    try {
                        service.view();
                        service.comparison();
                        service.patient("P001");
                    } catch (RuntimeException ignored) {
                        // A view that is not available yet still measures the request round trip.
                    }
                    latencies.add((System.nanoTime() - t0) / 1_000_000);
                    double s = os.getCpuLoad();
                    double p = os.getProcessCpuLoad();
                    if (s >= 0) system.add(s);
                    if (p >= 0) process.add(p);
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException stop) {
                        return;
                    }
                }
            }, "v22-acceptance-probe");
            thread.setDaemon(true);
            thread.start();
        }

        void stop() throws InterruptedException {
            running.set(false);
            thread.interrupt();
            thread.join(2_000);
        }

        String percentile(int p) {
            if (latencies.isEmpty()) return "—";
            var sorted = new ArrayList<>(latencies);
            Collections.sort(sorted);
            int index = Math.min(sorted.size() - 1, (int) Math.ceil(p / 100.0 * sorted.size()) - 1);
            return String.valueOf(sorted.get(Math.max(0, index)));
        }

        String load(List<Double> values) {
            if (values.isEmpty()) return "—";
            double avg = values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double max = values.stream().mapToDouble(Double::doubleValue).max().orElse(0);
            return String.format("%.0f%%／%.0f%%", avg * 100, max * 100);
        }
    }
}
