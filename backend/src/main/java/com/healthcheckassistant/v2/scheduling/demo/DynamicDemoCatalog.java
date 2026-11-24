package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SyntheticT11Assessment;

import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The resource path and every fact come from the deployment, never the HTTP request. */
final class DynamicDemoCatalog {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final Map<String, Map<String, Step>> catalog = new LinkedHashMap<>();
    private final List<ScenarioLabel> labels;

    record StepLabel(String id, String label, String baselineRunId, String baselineRevision, String snapshotHash,
                     String observationRevision, String policyRevision, List<String> visitAliases, int replanAtSec,
                     String epochAt, String timezoneRegion, int horizonSec, int evidenceValidUntilSec,
                     boolean hasT11Evidence) {}
    record ScenarioLabel(String id, String label, List<StepLabel> steps) {}
    record Prepared(byte[] input, String inputHash, String revisionHash, int evidenceAtSec) {
        Prepared { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
        DynamicReplanFlow.SnapshotEvidence evidence(int currentSec) {
            return new DynamicReplanFlow.SnapshotEvidence(inputHash, revisionHash, currentSec, true);
        }
    }

    static final class Step {
        private final StepLabel label;
        private final Map<String, String> visits;
        private final Map<String, Prepared> requests;
        private final SyntheticT11Assessment.Evidence t11;

        Step(String id, String title, ObjectNode fixture, JsonNode companion) {
            JsonNode facts = fixture.at("/payload/facts");
            JsonNode time = facts.path("time");
            JsonNode baseline = fixture.at("/payload/baseline");
            JsonNode revisions = facts.path("revisionVector");
            String snapshotHash = nonempty(fixture, "snapshotHash");
            int limit = time.path("horizonSec").asInt(-1);
            var elapsed = Duration.between(OffsetDateTime.parse(nonempty(time, "epochAt")),
                    OffsetDateTime.parse(nonempty(facts, "capturedAt")));
            int captured = Math.toIntExact(elapsed.getSeconds());
            if (!"SYNTHETIC".equals(facts.path("dataClass").asText()) || elapsed.getNano() != 0
                    || limit < 1 || limit > 14_400 || captured < 0 || captured > limit
                    || facts.path("visits").size() > 50 || facts.path("tasks").size() > 250
                    || facts.path("offerings").size() > 500
                    || !SchedulerContractHashes.inputHash(fixture).equals(nonempty(fixture, "inputHash"))) {
                throw invalidFixture();
            }
            var stations = new HashSet<String>();
            for (var offer : facts.path("offerings")) stations.add(nonempty(offer, "checkpointId"));
            if (stations.size() > 43) throw invalidFixture();
            int evidenceUntil = earliestExpiry(facts, limit);
            var visitMap = new LinkedHashMap<String, String>();
            for (var visit : facts.path("visits")) {
                String alias = nonempty(visit, "subjectRef");
                if (!alias.matches("SYN-[A-Za-z0-9_-]{1,120}")
                        || visitMap.putIfAbsent(alias, nonempty(visit, "visitId")) != null) throw invalidFixture();
            }
            if (visitMap.isEmpty()) throw invalidFixture();
            visits = Map.copyOf(visitMap);
            t11 = readCompanion(companion, facts, snapshotHash);
            label = new StepLabel(id, title, nonempty(baseline, "baselineRunId"), nonempty(baseline, "baselineRevision"),
                    snapshotHash, nonempty(revisions, "observations"), nonempty(revisions, "policy"),
                    List.copyOf(visitMap.keySet()), facts.path("replanAtSec").asInt(-1), nonempty(time, "epochAt"),
                    nonempty(time, "timezoneRegion"), limit, evidenceUntil, t11 != null);

            var strategies = new LinkedHashMap<String, Prepared>();
            for (String strategy : SchedulerDemoService.STRATEGIES) {
                var request = fixture.deepCopy();
                ((ObjectNode) request.path("payload")).put("strategy", strategy);
                ((ObjectNode) request.at("/payload/run")).put("runId", "SYN-REPLAN-" +
                        SchedulerContractHashes.hash(JSON.createArrayNode().add(snapshotHash).add(strategy)));
                byte[] bytes = DynamicReplanFlow.prepare(SchedulerContractHashes.canonical(request));
                try {
                    var prepared = JSON.readTree(bytes);
                    if (!snapshotHash.equals(nonempty(prepared, "snapshotHash"))
                            || prepared.at("/payload/candidates").size() > 500) throw invalidFixture();
                    strategies.put(strategy, new Prepared(bytes, nonempty(prepared, "inputHash"),
                            SchedulerContractHashes.hash(revisions), captured));
                } catch (IOException failure) {
                    throw invalidFixture();
                }
            }
            requests = Map.copyOf(strategies);
        }

        StepLabel label() { return label; }
        SyntheticT11Assessment.Evidence t11() { return t11; }

        String visit(String alias) {
            var visit = visits.get(alias);
            if (visit == null) throw new V2ApiException(404, "VISIT_NOT_FOUND", "找不到合成受檢者");
            return visit;
        }

        Prepared request(String strategy) {
            var request = requests.get(strategy);
            if (request == null) throw V2ApiException.invalid();
            return request;
        }
    }

    DynamicDemoCatalog() {
        var entries = new ArrayList<ScenarioLabel>();
        try (var stream = getClass().getResourceAsStream("/scheduler-demo-dynamic.json")) {
            if (stream == null) throw invalidFixture();
            byte[] bytes = stream.readNBytes(DemoScenarioCatalog.MAX_BYTES + 1);
            if (bytes.length > DemoScenarioCatalog.MAX_BYTES) throw invalidFixture();
            JsonNode scenes = JSON.readTree(bytes);
            if (!scenes.isArray() || scenes.isEmpty() || scenes.size() > 8) throw invalidFixture();
            for (var scene : scenes) {
                String id = catalogId(scene);
                var steps = new LinkedHashMap<String, Step>();
                var list = scene.path("steps");
                if (!list.isArray() || list.isEmpty() || list.size() > 16) throw invalidFixture();
                for (var row : list) {
                    String stepId = catalogId(row);
                    if (!(row.path("input") instanceof ObjectNode input)) throw invalidFixture();
                    if (steps.putIfAbsent(stepId, new Step(stepId, nonempty(row, "label"), input, row.path("t11")))
                            != null) throw invalidFixture();
                }
                if (catalog.putIfAbsent(id, Map.copyOf(steps)) != null) throw invalidFixture();
                entries.add(new ScenarioLabel(id, nonempty(scene, "label"),
                        steps.values().stream().map(Step::label).toList()));
            }
        } catch (IOException failure) {
            throw invalidFixture();
        }
        labels = List.copyOf(entries);
    }

    List<ScenarioLabel> labels() { return labels; }

    Step get(String scenarioId, String stepId) {
        var steps = catalog.get(scenarioId);
        if (steps == null) throw new V2ApiException(404, "SCENARIO_NOT_FOUND", "找不到合成展示情境");
        var step = steps.get(stepId);
        if (step == null) throw new V2ApiException(404, "STEP_NOT_FOUND", "找不到合成事件步驟");
        return step;
    }

    private static SyntheticT11Assessment.Evidence readCompanion(JsonNode node, JsonNode facts, String snapshotHash) {
        if (node.isNull()) return null;
        var codes = new LinkedHashMap<String, String>();
        var events = new ArrayList<SyntheticT11Assessment.Event>();
        var examCodes = node.path("examCodes");
        var foodEvents = node.path("events");
        if (!examCodes.isObject() || !foodEvents.isArray()) throw invalidFixture();
        examCodes.fieldNames().forEachRemaining(id -> codes.put(id, nonempty(examCodes, id)));
        for (var event : foodEvents) {
            events.add(new SyntheticT11Assessment.Event(nonempty(event, "visitId"),
                    SyntheticT11Assessment.EventType.valueOf(nonempty(event, "type")),
                    event.path("atSec").asInt(-1), nonempty(event, "sourceRef")));
        }
        return new SyntheticT11Assessment.Evidence(snapshotHash, nonempty(facts, "rulesetRevision"),
                nonempty(facts.path("revisionVector"), "observations"), codes, events);
    }

    private static int earliestExpiry(JsonNode facts, int horizon) {
        int expiry = horizon + 1;
        for (String kind : List.of("sources", "locks")) {
            for (var row : facts.path(kind)) {
                int until = row.path("validUntilSec").asInt(-1);
                if (until < 1 || until > horizon + 1) throw invalidFixture();
                expiry = Math.min(expiry, until);
            }
        }
        return expiry;
    }

    private static String catalogId(JsonNode row) {
        String id = nonempty(row, "id");
        if (!id.matches("[a-z][a-z0-9-]{0,47}")) throw invalidFixture();
        return id;
    }

    private static String nonempty(JsonNode node, String key) {
        String value = node.path(key).textValue();
        if (value == null || value.isBlank() || value.length() > 128) throw invalidFixture();
        return value;
    }

    private static IllegalStateException invalidFixture() {
        return new IllegalStateException("Invalid bundled synthetic dynamic demo fixture");
    }
}
