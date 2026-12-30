package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigInteger;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Synthetic v0.3 verifier. The caller pins the exact strategy request outside the wire. */
public final class OfflineStrategyValidator {
    public static final String VERSION = "hc-scheduler-offline/0.3";
    private static final BigInteger SAFE_INTEGER = BigInteger.valueOf(9_007_199_254_740_991L);
    private static final Set<String> FASTING_EXAMS = Set.of("BLOOD_DRAW", "ABDOMINAL_US", "PET", "CORONARY_CT");

    private enum Strategy {
        MIN_MAKESPAN, MIN_TOTAL_WAITING_TIME, MIN_MAX_WAITING_TIME, MIN_TOTAL_TARDINESS
    }

    private record Policy(Strategy strategy, Map<String, Long> due, Map<String, Long> foodCutoff,
                          BigInteger fastingWeight) {}

    public record Metrics(BigInteger totalWaitingSec, String averageWaitingSec, long maxWaitingSec,
                          long makespanSec, BigInteger totalTardinessSec, Integer tardyVisits) {}

    public record Verified(JsonNode result, Metrics metrics) {}
    public record BoundStatus(String status, String runtimeSec) {}

    private final StrictSchedulerJsonReader reader;
    private final SnapshotProjectionValidator snapshots;

    public OfflineStrategyValidator(Clock clock, SyntheticSnapshotSource source) {
        this(clock, source, SyntheticSelectionEvidence.unavailable());
    }

    public OfflineStrategyValidator(Clock clock, SyntheticSnapshotSource source,
                                    SyntheticSelectionEvidence selectionEvidence) {
        this(new StrictSchedulerJsonReader(selectionEvidence), clock, source);
    }

    OfflineStrategyValidator(StrictSchedulerJsonReader reader, Clock clock, SyntheticSnapshotSource source) {
        this.reader = reader;
        snapshots = new SnapshotProjectionValidator(reader, clock, source);
    }

    public SchedulerIndependentResultValidator.Verdict validate(byte[] requestBytes, byte[] resultBytes,
                                                                  String pinnedRequestHash) {
        try {
            prepare(requestBytes, pinnedRequestHash).verify(resultBytes);
            return new SchedulerIndependentResultValidator.Verdict(true, null);
        } catch (SchedulerContractException rejection) {
            return new SchedulerIndependentResultValidator.Verdict(false, rejection.code());
        }
    }

    public Prepared prepare(byte[] requestBytes, String pinnedRequestHash) {
        var request = reader.parseInput(requestBytes);
        fields(request, "INVALID_REQUEST", "contractVersion", "input", "policy", "requestHash");
        require(VERSION.equals(text(request, "contractVersion")), "UNSUPPORTED_CONTRACT");
        var unsigned = (ObjectNode) request.deepCopy();
        unsigned.remove("requestHash");
        String requestHash = SchedulerContractHashes.hash(unsigned);
        require(requestHash.equals(text(request, "requestHash")) && requestHash.equals(pinnedRequestHash),
                "REQUEST_HASH_MISMATCH");
        var checked = snapshots.validateAndPin(SchedulerContractHashes.canonical(request.get("input")));
        var payload = checked.input().payload();
        verifyBaseObjective(payload);
        return new Prepared(requestHash, checked, readPolicy(request.get("policy"), payload));
    }

    public final class Prepared {
        private final String requestHash;
        private final SnapshotProjectionValidator.CheckedSnapshot checked;
        private final Policy policy;

        private Prepared(String requestHash, SnapshotProjectionValidator.CheckedSnapshot checked, Policy policy) {
            this.requestHash = requestHash;
            this.checked = checked;
            this.policy = policy;
        }

        private JsonNode boundResult(byte[] resultBytes) {
            var response = StrictSchedulerJsonReader.parse(resultBytes);
            fields(response, "INVALID_STRATEGY_RESULT", "contractVersion", "requestHash", "publishStatus", "result");
            require(VERSION.equals(text(response, "contractVersion"))
                    && requestHash.equals(text(response, "requestHash")), "RESULT_BINDING_MISMATCH");
            require("NOT_PUBLISHED".equals(text(response, "publishStatus")), "RESULT_NOT_ACCEPTED");
            return reader.readResult(SchedulerContractHashes.canonical(response.get("result")), checked.input()).document();
        }

        /** Status of a bound reply. This never exposes any unverified assignments. */
        public BoundStatus boundStatus(byte[] resultBytes) {
            var document = boundResult(resultBytes);
            String status = text(document, "resultStatus");
            var solver = document.get("solver");
            require(solver.at("/diagnostics/limits").equals(checked.input().payload().at("/run/solverLimits")),
                    "RESULT_BINDING_MISMATCH");
            if ("INFEASIBLE".equals(status) || "UNKNOWN".equals(status)) {
                require(status.equals(text(solver, "solveStatus"))
                                && "NOT_RUN".equals(text(document.get("pythonCheck"), "status"))
                                && (!"INFEASIBLE".equals(status)
                                    || "PROVEN_INFEASIBLE".equals(text(solver, "terminationReason"))),
                        "RESULT_NOT_ACCEPTED");
            }
            snapshots.requireUnchanged(checked);
            return new BoundStatus(status,
                    document.at("/solver/diagnostics/wallTimeSec").textValue());
        }

        public Verified verify(byte[] resultBytes) {
            var document = boundResult(resultBytes);
            var payload = checked.input().payload();
            SchedulerIndependentResultValidator.verifySchedule(payload, document);
            Metrics metrics = verifyObjective(payload, document, policy);
            snapshots.requireUnchanged(checked);
            return new Verified(document, metrics);
        }
    }

    private static void verifyBaseObjective(JsonNode payload) {
        var components = payload.get("objective").get("components");
        require(!components.isEmpty(), "BASE_OBJECTIVE_INVALID");
        var ids = new HashSet<String>();
        BigInteger weights = BigInteger.ZERO;
        for (var component : components) {
            require(ids.add(text(component, "componentId")), "BASE_OBJECTIVE_INVALID");
            weights = weights.add(new BigInteger(text(component, "weight")));
        }
        for (var preference : payload.get("softPreferences")) {
            var tasks = new HashSet<String>();
            var preferenceTasks = preference.get("taskIds");
            require(!preferenceTasks.isEmpty(), "BASE_OBJECTIVE_INVALID");
            for (var task : preferenceTasks) {
                require(tasks.add(task.asText()), "BASE_OBJECTIVE_INVALID");
            }
        }
        long selected = 0;
        for (var task : payload.get("tasks")) {
            if ("SELECTED".equals(text(task, "selectionDecision"))) selected++;
        }
        long horizon = sec(payload.get("time"), "horizonSec");
        require(weights.multiply(BigInteger.valueOf(horizon)).multiply(BigInteger.valueOf(Math.max(1, selected)))
                .compareTo(BigInteger.ONE.shiftLeft(62)) <= 0, "BASE_OBJECTIVE_INVALID");
    }

    private static Policy readPolicy(JsonNode wire, JsonNode payload) {
        fields(wire, "INVALID_POLICY", "strategy", "visitDueSec", "fasting");
        Strategy strategy;
        try {
            strategy = Strategy.valueOf(text(wire, "strategy"));
        } catch (IllegalArgumentException invalid) {
            throw reject("UNSUPPORTED_STRATEGY");
        }
        long horizon = sec(payload.get("time"), "horizonSec");
        var visits = new HashSet<String>();
        var applicableTasks = new HashMap<String, String>();
        var exams = SchedulerCandidateValidator.index(payload.get("exams"), "examDefId");
        for (var task : payload.get("tasks")) {
            if (!text(task, "selectionDecision").equals("SELECTED")) continue;
            String visit = text(task, "visitId");
            visits.add(visit);
            String exam = text(exams.get(text(task, "examDefId")), "examCode");
            if (FASTING_EXAMS.contains(exam) || exam.equals("MRI") && text(task, "variantCode").equals("ABDOMEN")) {
                applicableTasks.put(text(task, "taskId"), visit);
            }
        }
        var due = readDue(wire.get("visitDueSec"), visits, horizon);
        require(strategy != Strategy.MIN_TOTAL_TARDINESS || due.keySet().equals(visits), "VISIT_DUE_MISSING");
        var fasting = wire.get("fasting");
        var cutoffs = new HashMap<String, Long>();
        BigInteger weight = BigInteger.ZERO;
        if (!fasting.isNull()) {
            fields(fasting, "INVALID_FASTING_POLICY", "strength", "weight", "events");
            require("SOFT".equals(text(fasting, "strength")), "UNSUPPORTED_FASTING_POLICY");
            var rawWeight = fasting.get("weight");
            require(rawWeight.isIntegralNumber(), "INVALID_FASTING_WEIGHT");
            weight = rawWeight.bigIntegerValue();
            require(weight.signum() > 0 && weight.compareTo(SAFE_INTEGER) <= 0, "INVALID_FASTING_WEIGHT");
            var eligible = new HashSet<>(applicableTasks.values());
            var events = fasting.get("events");
            require(events.isObject() && eligible.containsAll(keys(events)), "INVALID_FOOD_EVENT");
            require(eligible.equals(keys(events)), "FOOD_EVENT_MISSING");
            var times = new HashMap<String, Long>();
            events.fields().forEachRemaining(entry -> {
                var event = entry.getValue();
                fields(event, "INVALID_FOOD_EVENT", "eventType", "atSec", "sourceRef");
                require("FOOD_INTAKE".equals(text(event, "eventType"))
                        && text(event, "sourceRef").matches("SYN-[A-Za-z0-9_-]{1,124}"), "INVALID_FOOD_EVENT");
                times.put(entry.getKey(), boundedSecond(event.get("atSec"), horizon, "INVALID_FOOD_EVENT"));
            });
            applicableTasks.forEach((task, visit) -> cutoffs.put(task, times.get(visit)));
        }
        var coefficient = BigInteger.valueOf(Math.max(1, visits.size()))
                .add(weight.multiply(BigInteger.valueOf(cutoffs.size())));
        require(coefficient.multiply(BigInteger.valueOf(horizon)).compareTo(SAFE_INTEGER) <= 0, "OBJECTIVE_OVERFLOW");
        return new Policy(strategy, due, cutoffs, weight);
    }

    private static Map<String, Long> readDue(JsonNode wire, Set<String> visits, long horizon) {
        require(wire.isObject() && visits.containsAll(keys(wire)), "INVALID_VISIT_DUE");
        var due = new HashMap<String, Long>();
        wire.fields().forEachRemaining(e -> due.put(e.getKey(), boundedSecond(e.getValue(), horizon, "INVALID_VISIT_DUE")));
        return due;
    }

    private static Metrics verifyObjective(JsonNode payload, JsonNode result, Policy policy) {
        var routes = new HashMap<String, List<JsonNode>>();
        var byTask = SchedulerCandidateValidator.index(result.get("assignments"), "taskId");
        for (var row : byTask.values()) {
            routes.computeIfAbsent(text(row, "visitId"), k -> new ArrayList<>()).add(row);
        }
        var visits = SchedulerCandidateValidator.index(payload.get("visits"), "visitId");
        var travel = new HashMap<List<String>, Long>();
        for (var edge : payload.get("travelEdges")) {
            travel.put(List.of(text(edge, "fromLocationId"), text(edge, "toLocationId"),
                    text(edge, "mobilityProfile")), sec(edge, "selectedSec"));
        }
        BigInteger totalWaiting = BigInteger.ZERO;
        BigInteger tardiness = BigInteger.ZERO;
        long maxWaiting = 0;
        long makespan = 0;
        int tardyVisits = 0;
        boolean comparableDue = policy.due().keySet().containsAll(routes.keySet());
        for (var entry : routes.entrySet()) {
            var route = entry.getValue();
            route.sort(Comparator.comparingLong(a -> sec(a, "startSec")));
            var visit = visits.get(entry.getKey());
            var obs = visit.get("initialObservation");
            long end = sec(obs, "atSec");
            long waiting = 0;
            String location = text(obs, "locationId");
            for (var row : route) {
                String next = text(row, "locationId");
                long move = travel.get(List.of(location, next, text(visit, "mobilityProfile")));
                waiting += sec(row, "startSec") - end - move;
                end = sec(row, "endSec");
                location = next;
            }
            makespan = Math.max(makespan, end);
            maxWaiting = Math.max(maxWaiting, waiting);
            totalWaiting = totalWaiting.add(BigInteger.valueOf(waiting));
            if (comparableDue) {
                long late = Math.max(0, end - policy.due().get(entry.getKey()));
                tardiness = tardiness.add(BigInteger.valueOf(late));
                if (late > 0) tardyVisits++;
            }
        }
        BigInteger primary = switch (policy.strategy()) {
            case MIN_MAKESPAN -> BigInteger.valueOf(makespan);
            case MIN_TOTAL_WAITING_TIME -> totalWaiting;
            case MIN_MAX_WAITING_TIME -> BigInteger.valueOf(maxWaiting);
            case MIN_TOTAL_TARDINESS -> tardiness;
        };

        var solver = result.get("solver");
        var components = SchedulerCandidateValidator.index(solver.get("components"), "componentId");
        boolean fasting = policy.fastingWeight().signum() > 0;
        require(components.size() == (fasting ? 2 : 1), "OBJECTIVE_MISMATCH");
        checkComponent(components.get(policy.strategy().name()), primary, BigInteger.ONE);
        BigInteger total = primary;
        if (fasting) {
            var preference = BigInteger.ZERO;
            for (var entry : policy.foodCutoff().entrySet()) {
                long offset = Math.max(0, sec(byTask.get(entry.getKey()), "endSec") - entry.getValue());
                preference = preference.add(BigInteger.valueOf(offset));
            }
            checkComponent(components.get("FASTING_PRIORITY"), preference, policy.fastingWeight());
            total = total.add(preference.multiply(policy.fastingWeight()));
        }
        SchedulerIndependentResultValidator.checkScore(solver, total);
        String average = new BigDecimal(totalWaiting).divide(BigDecimal.valueOf(routes.size()), 3,
                RoundingMode.HALF_UP).toPlainString();
        return new Metrics(totalWaiting, average, maxWaiting, makespan,
                comparableDue ? tardiness : null, comparableDue ? tardyVisits : null);
    }

    private static void checkComponent(JsonNode row, BigInteger value, BigInteger weight) {
        require(row != null && value.toString().equals(text(row, "value"))
                && weight.toString().equals(text(row, "weight"))
                && value.multiply(weight).toString().equals(text(row, "weightedValue")), "OBJECTIVE_MISMATCH");
    }

    private static long boundedSecond(JsonNode node, long horizon, String code) {
        require(node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= 0
                && node.longValue() <= horizon, code);
        return node.longValue();
    }

    private static Set<String> keys(JsonNode node) {
        var keys = new HashSet<String>();
        node.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    private static void fields(JsonNode node, String code, String... fields) {
        require(node.isObject() && keys(node).equals(Set.of(fields)), code);
    }

    private static long sec(JsonNode node, String field) {
        return node.get(field).longValue();
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).isTextual() ? node.path(field).textValue() : "";
    }

    private static void require(boolean condition, String code) {
        if (!condition) throw reject(code);
    }

    private static SchedulerContractException reject(String code) {
        return new SchedulerContractException("CHECK_FAILED", code, "$");
    }
}
