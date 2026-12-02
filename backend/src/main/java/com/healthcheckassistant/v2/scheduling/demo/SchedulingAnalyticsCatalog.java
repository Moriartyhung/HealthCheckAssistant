package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

final class SchedulingAnalyticsCatalog {
    private static final int MAX_SAVED_RECORDS = 16;
    private static final int MAX_SAVED_BYTES = 3_000_000;
    private static final int MAX_TOTAL_BYTES = 12_000_000;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    record ScenarioInfo(String id, int visitCount, long horizonSec, long solverBudgetSec) {}
    record SavedInfo(String id, String label, String scenarioId, SchedulingAnalyticsService.Mode mode,
                     String recordedAt) {}
    private record Saved(SavedInfo info, ObjectNode report) {}

    private final Map<String, DemoScenarioCatalog.Scenario> scenarios = new LinkedHashMap<>();
    private final Map<String, Saved> saved = new LinkedHashMap<>();

    SchedulingAnalyticsCatalog() {
        for (int visits : new int[]{10, 30, 50, 100}) {
            String id = String.format(java.util.Locale.ROOT, "integrated-scale-%03d", visits);
            scenarios.put(id, DemoScenarioCatalog.load(id, visits + " 位受檢者", "合成排程分析",
                    DemoScenarioCatalog.Limits.INTEGRATED));
        }
        loadSaved();
    }

    List<ScenarioInfo> scenarios() {
        return scenarios.values().stream().map(scenario -> new ScenarioInfo(scenario.label().id(),
                scenario.label().visitCount(), scenario.label().horizonSec(), budget(scenario))).toList();
    }

    DemoScenarioCatalog.Scenario scenario(String id) {
        var scenario = scenarios.get(id);
        if (scenario == null) throw new V2ApiException(404, "SCENARIO_NOT_FOUND", "找不到合成排程分析情境");
        return scenario;
    }

    List<SavedInfo> saved() {
        return saved.values().stream().map(Saved::info)
                .sorted(Comparator.comparing((SavedInfo info) -> Instant.parse(info.recordedAt())).reversed()
                        .thenComparing(SavedInfo::id)).toList();
    }

    JsonNode saved(String id) {
        var record = saved.get(id);
        if (record == null) throw new V2ApiException(404, "SAVED_RESULT_NOT_FOUND", "找不到已保存的實測結果");
        return record.report().deepCopy();
    }

    private void loadSaved() {
        try {
            var resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:/scheduler-analytics-saved/*.json");
            if (resources.length > MAX_SAVED_RECORDS) throw new IllegalStateException("Too many saved analytics results");
            int totalBytes = 0;
            for (Resource resource : resources) {
                String filename = Objects.requireNonNull(resource.getFilename());
                if (!filename.matches("[a-z0-9][a-z0-9-]{0,79}\\.json")) throw invalidSaved(filename);
                try (var input = resource.getInputStream()) {
                    byte[] bytes = input.readNBytes(MAX_SAVED_BYTES + 1);
                    totalBytes += bytes.length;
                    if (bytes.length > MAX_SAVED_BYTES || totalBytes > MAX_TOTAL_BYTES) throw invalidSaved(filename);
                    addSaved(filename, JSON.readTree(bytes));
                }
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to load saved analytics results", failure);
        }
    }

    private void addSaved(String filename, JsonNode report) {
        if (report == null || !report.isObject() || !"SAVED".equals(report.path("source").textValue())) {
            throw invalidSaved(filename);
        }
        var id = filename.substring(0, filename.length() - ".json".length());
        String scenarioId = report.path("scenarioId").textValue();
        String label = report.path("label").textValue();
        String recordedAt = report.path("recordedAt").textValue();
        String inputHash = report.path("inputHash").textValue();
        var scenario = scenarios.get(scenarioId);
        if (scenario == null || report.path("horizonSec").asLong() != scenario.label().horizonSec()
                || label == null || label.isBlank() || label.length() > 160
                || recordedAt == null || inputHash == null || !inputHash.matches("[a-f0-9]{64}")
                || !report.path("solverLimits").isObject() || !report.path("baseline").isObject()
                || !inputHash.equals(report.path("baseline").path("inputHash").textValue())
                || !report.path("strategies").isArray() || report.path("strategies").isEmpty()
                || !report.path("taskLabels").isObject() || !report.path("visitLabels").isObject()) {
            throw invalidSaved(filename);
        }
        SchedulingAnalyticsService.Mode mode;
        try {
            Instant.parse(recordedAt);
            mode = SchedulingAnalyticsService.Mode.valueOf(report.path("mode").asText());
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            throw invalidSaved(filename);
        }
        var strategies = new HashSet<String>();
        for (var strategy : report.path("strategies")) {
            String name = strategy.path("strategy").asText();
            if (!SchedulerDemoService.STRATEGIES.contains(name) || !strategies.add(name)
                    || !inputHash.equals(strategy.path("inputHash").textValue())
                    || !strategy.path("selected").isObject()) throw invalidSaved(filename);
            SchedulingAnalyticsService.limitOptimalClaim((ObjectNode) strategy);
        }
        if (saved.putIfAbsent(id, new Saved(new SavedInfo(id, label, scenarioId, mode, recordedAt),
                (ObjectNode) report)) != null) throw invalidSaved(filename);
    }

    static long budget(DemoScenarioCatalog.Scenario scenario) {
        return scenario.input().at("/payload/run/solverLimits/wallTimeSec").longValue();
    }

    static Map<String, String> taskLabels(DemoScenarioCatalog.Scenario scenario) {
        var labels = new TreeMap<String, String>();
        scenario.tasks().forEach((task, data) -> {
            var code = scenario.exams().get(data.path("examDefId").asText()).path("examCode").asText(task);
            labels.put(task, code.replaceFirst("^SYN-INTEGRATED-R2-EXAM-", ""));
        });
        return Collections.unmodifiableMap(labels);
    }

    static Map<String, String> visitLabels(DemoScenarioCatalog.Scenario scenario) {
        var labels = new TreeMap<String, String>();
        int i = 1;
        for (String id : scenario.visits().keySet().stream().sorted().toList()) {
            labels.put(id, "受檢者 " + i++);
        }
        return Collections.unmodifiableMap(labels);
    }

    private static IllegalStateException invalidSaved(String id) {
        return new IllegalStateException("Invalid bundled analytics result: " + id);
    }
}
