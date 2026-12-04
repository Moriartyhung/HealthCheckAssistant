package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SyntheticSnapshotEvidence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

final class SchedulingAnalyticsCatalog {
    private static final Logger LOG = LoggerFactory.getLogger(SchedulingAnalyticsCatalog.class);
    private static final int MAX_SAVED_RECORDS = 16;
    private static final int MAX_SAVED_BYTES = 3_000_000;
    private static final int MAX_TOTAL_BYTES = 12_000_000;
    private static final int MAX_LOCAL_RECORDS = 24;
    private static final int MAX_LOCAL_BYTES = 24_000_000;
    private static final List<Integer> CUSTOM_BUDGETS = List.of(5, 15, 30, 60, 90);
    private static final Pattern LOCAL_ID = Pattern.compile("live-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    record ScenarioInfo(String id, int visitCount, long horizonSec, long solverBudgetSec,
                        List<Integer> allowedSolverBudgetsSec) {}
    record SavedInfo(String id, String label, String scenarioId, SchedulingAnalyticsService.Mode mode,
                     String recordedAt) {}
    private record Saved(SavedInfo info, ObjectNode report) {}
    private record DisplayLabels(Map<String, String> stations, Map<String, String> tasks) {}

    private final Map<String, DemoScenarioCatalog.Scenario> scenarios = new LinkedHashMap<>();
    private final Map<String, DisplayLabels> displayLabels = new LinkedHashMap<>();
    private final Map<String, Saved> archived = new LinkedHashMap<>();
    private final Map<String, Saved> local = new LinkedHashMap<>();
    private final Path directory;
    private long localBytes;

    SchedulingAnalyticsCatalog() {
        this(Path.of(System.getProperty("scheduler.analytics.savedDir", ".integration-private/scheduling-analytics")));
    }

    SchedulingAnalyticsCatalog(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
        for (var cohort : List.of(IntegratedDemoFixture.Cohort.SCALE_10, IntegratedDemoFixture.Cohort.SCALE_30,
                IntegratedDemoFixture.Cohort.SCALE_50, IntegratedDemoFixture.Cohort.SCALE_100)) {
            var scenario = DemoScenarioCatalog.load(cohort.fixture, cohort.visits + " 位受檢者", "合成排程分析",
                    DemoScenarioCatalog.Limits.INTEGRATED);
            scenarios.put(cohort.fixture, scenario);
            displayLabels.put(cohort.fixture, displayLabels(new IntegratedDemoFixture(cohort), scenario));
        }
        loadSaved();
        loadLocal();
    }

    List<ScenarioInfo> scenarios() {
        return scenarios.values().stream().map(scenario -> new ScenarioInfo(scenario.label().id(),
                scenario.label().visitCount(), scenario.label().horizonSec(), budget(scenario), allowed(scenario))).toList();
    }

    DemoScenarioCatalog.Scenario scenario(String id) {
        return scenario(id, null);
    }

    DemoScenarioCatalog.Scenario scenario(String id, Integer requested) {
        var fixture = scenarios.get(id);
        if (fixture == null) throw new V2ApiException(404, "SCENARIO_NOT_FOUND", "找不到合成排程分析情境");
        if (requested == null || requested == budget(fixture)) return fixture;
        if (!allowed(fixture).contains(requested)) {
            throw new V2ApiException(400, "SOLVER_BUDGET_UNSUPPORTED", "求解預算須使用此情境提供的秒數，單一策略最多 90 秒");
        }
        ObjectNode input = fixture.input().deepCopy();
        ((ObjectNode) input.at("/payload/run/solverLimits")).put("wallTimeSec", requested);
        String hash = SchedulerContractHashes.inputHash(input);
        input.put("inputHash", hash);
        var original = fixture.evidence();
        var evidence = new SyntheticSnapshotEvidence(original.snapshotId(), original.snapshotHash(),
                hash, original.baseRevisionHash(), original.validFrom(), original.expiresAt());
        return new DemoScenarioCatalog.Scenario(fixture.label(), input, fixture.due(), evidence,
                fixture.tasks(), fixture.exams(), fixture.visits());
    }

    private static List<Integer> allowed(DemoScenarioCatalog.Scenario scenario) {
        var choices = new TreeSet<>(CUSTOM_BUDGETS);
        choices.add(Math.toIntExact(budget(scenario)));
        return List.copyOf(choices);
    }

    synchronized List<SavedInfo> saved() {
        return java.util.stream.Stream.concat(archived.values().stream(), local.values().stream()).map(Saved::info)
                .sorted(Comparator.comparing((SavedInfo info) -> Instant.parse(info.recordedAt())).reversed()
                        .thenComparing(SavedInfo::id)).toList();
    }

    synchronized JsonNode saved(String id) {
        var record = archived.get(id);
        if (record == null) record = local.get(id);
        if (record == null) throw new V2ApiException(404, "SAVED_RESULT_NOT_FOUND", "找不到已保存的實測結果");
        return record.report().deepCopy();
    }

    synchronized SavedInfo save(String jobId, ObjectNode source) {
        String id = "live-" + jobId;
        if (!LOCAL_ID.matcher(id).matches() || archived.containsKey(id)
                || !"LIVE".equals(source.path("source").asText())) throw V2ApiException.invalid();
        if (local.containsKey(id)) return local.get(id).info();

        var report = source.deepCopy();
        report.put("source", "SAVED");
        report.put("originalSource", "LIVE");
        report.put("savedAt", Instant.now().toString());
        var fixture = scenarios.get(report.path("scenarioId").asText());
        var limits = report.path("solverLimits");
        report.put("label", fixture.label().visitCount() + " 人 · "
                + ("WARM".equals(report.path("mode").asText()) ? "暖啟動" : "冷啟動")
                + " · " + limits.path("wallTimeSec").asInt() + " 秒 · 本機保存");
        var verified = validateSaved(id, report);
        try {
            byte[] bytes = JSON.writeValueAsBytes(report);
            if (bytes.length > MAX_SAVED_BYTES || local.size() >= MAX_LOCAL_RECORDS
                    || localBytes + bytes.length > MAX_LOCAL_BYTES) {
                throw new V2ApiException(409, "ANALYTICS_ARCHIVE_FULL", "本機分析保存空間已達上限，請改用匯出");
            }
            Files.createDirectories(directory);
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Local archive directory is not a regular directory");
            }
            var temporary = Files.createTempFile(directory, ".analytics-", ".tmp");
            try {
                Files.write(temporary, bytes);
                Files.move(temporary, directory.resolve(id + ".json"));
            } finally {
                Files.deleteIfExists(temporary);
            }
            local.put(id, verified);
            localBytes += bytes.length;
            return verified.info();
        } catch (IOException failure) {
            LOG.warn("Unable to write local synthetic analytics record ({})", failure.getClass().getSimpleName());
            throw new V2ApiException(503, "ANALYTICS_ARCHIVE_UNAVAILABLE", "無法寫入本機分析紀錄，請改用匯出");
        }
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
                    String id = filename.substring(0, filename.length() - 5);
                    if (archived.putIfAbsent(id, validateSaved(id, JSON.readTree(bytes))) != null) throw invalidSaved(id);
                }
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to load saved analytics results", failure);
        }
    }

    private void loadLocal() {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var files = Files.newDirectoryStream(directory, "live-*.json")) {
            for (var file : files) {
                String filename = file.getFileName().toString();
                String id = filename.substring(0, filename.length() - 5);
                if (!LOCAL_ID.matcher(id).matches() || archived.containsKey(id)
                        || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                if (local.size() >= MAX_LOCAL_RECORDS || localBytes >= MAX_LOCAL_BYTES) break;
                try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] bytes = input.readNBytes(MAX_SAVED_BYTES + 1);
                    if (bytes.length > MAX_SAVED_BYTES || localBytes + bytes.length > MAX_LOCAL_BYTES) continue;
                    local.put(id, validateSaved(id, JSON.readTree(bytes)));
                    localBytes += bytes.length;
                } catch (IOException | IllegalStateException invalid) {
                    LOG.warn("Skipping unreadable local synthetic analytics record {}", id);
                }
            }
        } catch (IOException | DirectoryIteratorException failure) {
            LOG.warn("Unable to list local synthetic analytics records ({})", failure.getClass().getSimpleName());
        }
    }

    private Saved validateSaved(String id, JsonNode report) {
        if (!(report instanceof ObjectNode object) || !"SAVED".equals(report.path("source").textValue())) {
            throw invalidSaved(id);
        }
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
            throw invalidSaved(id);
        }
        SchedulingAnalyticsService.Mode mode;
        try {
            Instant.parse(recordedAt);
            mode = SchedulingAnalyticsService.Mode.valueOf(report.path("mode").asText());
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            throw invalidSaved(id);
        }
        var strategies = new HashSet<String>();
        for (var strategy : report.path("strategies")) {
            String name = strategy.path("strategy").asText();
            if (!(strategy instanceof ObjectNode row) || !SchedulerDemoService.STRATEGIES.contains(name)
                    || !strategies.add(name) || !inputHash.equals(strategy.path("inputHash").textValue())
                    || !strategy.path("selected").isObject()) throw invalidSaved(id);
            SchedulingAnalyticsService.limitOptimalClaim(row);
        }
        if (scenario.evidence().inputHash().equals(report.at("/experiment/fixtureInputHash").textValue())) {
            addDisplayLabels(object, scenarioId);
        }
        return new Saved(new SavedInfo(id, label, scenarioId, mode, recordedAt), object);
    }

    void addDisplayLabels(ObjectNode report, String scenarioId) {
        var labels = displayLabels.get(scenarioId);
        report.set("stationLabels", JSON.valueToTree(labels.stations()));
        report.set("taskNames", JSON.valueToTree(labels.tasks()));
    }

    private static DisplayLabels displayLabels(IntegratedDemoFixture fixture, DemoScenarioCatalog.Scenario scenario) {
        var stations = new TreeMap<String, String>();
        var tasks = new TreeMap<String, String>();
        for (var offering : scenario.input().at("/payload/offerings")) {
            // The existing display catalog resolves a slot to a station solely by its fixture offering ID.
            var station = fixture.station(new IntegratedDemoFixture.Slot("",
                    offering.path("offeringId").textValue(), 0, 0));
            if (station != null && !station.name().isBlank()) {
                stations.put(offering.path("checkpointId").textValue(), station.name());
            }
        }
        scenario.tasks().keySet().forEach(id -> tasks.put(id, fixture.exam(id).name()));
        return new DisplayLabels(stations, tasks);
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
        return new IllegalStateException("Invalid analytics result: " + id);
    }
}
