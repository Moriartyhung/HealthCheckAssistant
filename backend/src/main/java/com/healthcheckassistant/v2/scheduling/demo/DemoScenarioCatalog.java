package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.OfflineStrategyValidator;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.StrictSchedulerJsonReader;
import com.healthcheckassistant.v2.scheduling.contract.SyntheticSnapshotEvidence;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/** Classpath fixtures only. IDs never become caller-controlled paths or database lookups. */
final class DemoScenarioCatalog {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_BYTES = 512_000;
    private final Map<String, Scenario> scenarios = new LinkedHashMap<>();

    /** Explicit fixture ceilings. The Stage 05 analysis catalog keeps its original bounds. */
    record Limits(int maxBytes, int visits, int tasks, int candidates, long wallTimeSec) {
        static final Limits ANALYSIS = new Limits(MAX_BYTES, 50, 250, 500, 5);
        /** Integrated synthetic cohort up to 100 visits with five to eight required exams each. */
        static final Limits INTEGRATED = new Limits(1_200_000, 100, 800, 1_000, 90);
    }

    record Label(String id, String label, String sessionLabel, int visitCount, long horizonSec) {}

    record Scenario(Label label, JsonNode input, JsonNode due, SyntheticSnapshotEvidence evidence,
                    Map<String, JsonNode> tasks, Map<String, JsonNode> exams, Map<String, JsonNode> visits) {
        ObjectNode request(String strategy) {
            var request = JSON.createObjectNode().put("contractVersion", OfflineStrategyValidator.VERSION);
            request.set("input", input);
            var policy = request.putObject("policy").put("strategy", strategy).putNull("fasting");
            policy.set("visitDueSec", due);
            request.put("requestHash", SchedulerContractHashes.hash(request));
            return request;
        }

        /**
         * The same synthetic facts solved with another CP-SAT worker count. {@code run.solverLimits} is a run
         * parameter outside the snapshot facts, so the snapshot hash is unchanged and only the input hash is
         * recomputed; every result is still bound to and verified against this exact input.
         */
        Scenario withSolverWorkers(int workers) {
            if (workers < 1 || workers > MAX_SOLVER_WORKERS) throw new IllegalArgumentException("Solver workers out of range");
            if (input.at("/payload/run/solverLimits/numWorkers").asInt() == workers) return this;
            var copy = (ObjectNode) input.deepCopy();
            ((ObjectNode) copy.at("/payload/run/solverLimits")).put("numWorkers", workers);
            copy.put("inputHash", SchedulerContractHashes.inputHash(copy));
            new StrictSchedulerJsonReader().readInput(SchedulerContractHashes.canonical(copy));
            var proof = new SyntheticSnapshotEvidence(evidence.snapshotId(), evidence.snapshotHash(),
                    copy.path("inputHash").asText(), evidence.baseRevisionHash(), evidence.validFrom(), evidence.expiresAt());
            return new Scenario(label, copy, due, proof, tasks, exams, visits);
        }
    }

    /** Upper bound for the operator-chosen CP-SAT worker count of the integrated initial comparison. */
    static final int MAX_SOLVER_WORKERS = 8;

    DemoScenarioCatalog() {
        add("three-visits", "三人策略對照", "合成展示場次");
        add("cohort-5", "5 人一般容量", "合成規模場次");
        add("cohort-20", "20 人一般容量", "合成規模場次");
        add("cohort-50", "50 人一般容量", "合成規模場次");
        add("infeasible", "5 人容量不足", "合成無解場次");
    }

    List<Label> labels() {
        return scenarios.values().stream().map(Scenario::label).toList();
    }

    Scenario get(String id) {
        var scenario = scenarios.get(id);
        if (scenario == null) throw new V2ApiException(404, "SCENARIO_NOT_FOUND", "找不到合成展示情境");
        return scenario;
    }

    private void add(String id, String title, String session) {
        scenarios.put(id, load(id, title, session));
    }

    static Scenario load(String id, String title, String session) {
        return load(id, title, session, Limits.ANALYSIS);
    }

    static Scenario load(String id, String title, String session, Limits limits) {
        try (var stream = DemoScenarioCatalog.class.getResourceAsStream("/scheduler-demo-fixtures/" + id + ".json")) {
            if (stream == null) throw invalidFixture(id);
            byte[] bytes = stream.readNBytes(limits.maxBytes() + 1);
            if (bytes.length > limits.maxBytes()) throw invalidFixture(id);
            var fixture = JSON.readTree(bytes);
            var input = fixture.path("input");
            var due = fixture.path("visitDueSec");
            var p = input.path("payload");
            if (!"SYNTHETIC".equals(p.path("dataClass").asText())
                    || !"INITIAL_PENDING_ONLY".equals(p.path("executionMode").asText())
                    || !due.isObject() || p.path("visits").size() > limits.visits()
                    || p.path("tasks").size() > limits.tasks() || p.path("candidates").size() > limits.candidates()
                    || p.path("stations").size() > 43
                    || p.at("/time/horizonSec").asLong() > 14_400
                    || p.at("/run/solverLimits/wallTimeSec").asLong() > limits.wallTimeSec()
                    || p.at("/run/solverLimits/numWorkers").asLong() != 1) throw invalidFixture(id);
            new StrictSchedulerJsonReader().readInput(SchedulerContractHashes.canonical(input));
            var tasks = index(p, "tasks", "taskId");
            var activeVisits = tasks.values().stream().filter(task -> task.path("selectionDecision").asText().equals("SELECTED"))
                    .map(task -> task.path("visitId").asText()).collect(Collectors.toSet());
            if (due.size() != activeVisits.size() || !activeVisits.stream().allMatch(due::has)) throw invalidFixture(id);
            long horizon = p.at("/time/horizonSec").asLong();
            for (var time : due) {
                if (!time.isIntegralNumber() || !time.canConvertToLong() || time.asLong() < 0 || time.asLong() > horizon) {
                    throw invalidFixture(id);
                }
            }
            var evidence = new SyntheticSnapshotEvidence(input.path("snapshotId").asText(),
                    input.path("snapshotHash").asText(), input.path("inputHash").asText(),
                    SchedulerContractHashes.baseRevisionHash(p), Instant.EPOCH, Instant.MAX);
            return new Scenario(new Label(id, title, session, p.path("visits").size(), horizon), input,
                    due, evidence, tasks, index(p, "exams", "examDefId"), index(p, "visits", "visitId"));
        } catch (IOException e) {
            throw invalidFixture(id);
        }
    }

    private static Map<String, JsonNode> index(JsonNode payload, String container, String key) {
        return StreamSupport.stream(payload.path(container).spliterator(), false)
                .collect(Collectors.toUnmodifiableMap(row -> row.path(key).asText(), Function.identity()));
    }

    private static IllegalStateException invalidFixture(String id) {
        return new IllegalStateException("Invalid bundled scheduler demo fixture: " + id);
    }
}
