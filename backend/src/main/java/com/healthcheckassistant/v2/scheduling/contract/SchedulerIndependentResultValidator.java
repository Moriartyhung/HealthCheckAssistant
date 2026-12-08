package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.*;

/** Independently verifies an offline proposal. Never mutates or publishes the supplied result. */
public final class SchedulerIndependentResultValidator {
    private final StrictSchedulerJsonReader reader;

    public SchedulerIndependentResultValidator() {
        this(SyntheticSelectionEvidence.unavailable());
    }

    public SchedulerIndependentResultValidator(SyntheticSelectionEvidence evidence) {
        reader = new StrictSchedulerJsonReader(evidence);
    }

    public record Verdict(boolean accepted, String code) {}

    public Verdict validate(byte[] inputBytes, byte[] resultBytes) {
        try {
            var input = reader.readInput(inputBytes);
            var result = reader.readResult(resultBytes, input);
            verifyBoundResult(input, result);
            return new Verdict(true, null);
        } catch (SchedulerContractException rejection) {
            return new Verdict(false, rejection.code());
        }
    }

    static void verifyBoundResult(UnifiedSchedulingInput input, UnifiedSchedulingResult result) {
        verifySchedule(input.payload(), result.document());
        checkObjective(input.payload(), result.document().get("solver"),
                index(result.document(), "assignments", "taskId"));
    }

    static void verifySchedule(JsonNode payload, JsonNode result) {
        verifyStatus(payload, result);
        verifyAssignments(payload, result);
    }

    static void verifyAssignments(JsonNode payload, JsonNode result) {
        var tasks = index(payload, "tasks", "taskId");
        var candidates = index(payload, "candidates", "candidateId");
        var visits = index(payload, "visits", "visitId");
        var exams = index(payload, "exams", "examDefId");
        var assignments = index(result, "assignments", "taskId");
        var omissions = index(result, "omissions", "taskId");
        var routes = new HashMap<String, List<JsonNode>>();
        var loads = new HashMap<String, TreeMap<Long, BigInteger>>();
        for (var visit : visits.values()) {
            require(text(visit, "status").equals("PLANNED"), "UNSUPPORTED_CAPABILITY");
        }
        for (var task : tasks.values()) {
            String id = text(task, "taskId");
            String selection = text(task, "selectionDecision");
            var assignment = assignments.get(id);
            var omission = omissions.get(id);
            if (!selection.equals("SELECTED")) {
                require(assignment == null && omission != null
                        && text(omission, "reason").equals("OPTIONAL_" + selection), "OMISSION_MISMATCH");
                continue;
            }
            require(assignment != null && omission == null, "ASSIGNMENT_COVERAGE");
            var exam = exams.get(text(task, "examDefId"));
            require(text(exam, "fastingMode").equals("NONE")
                    && exam.get("minFastSec").isNull() && task.get("completedSec").isNull(),
                    "UNSUPPORTED_CAPABILITY");
            var candidate = candidates.get(text(assignment, "candidateId"));
            long start = sec(assignment, "startSec");
            long end = sec(assignment, "endSec");
            require(end > start && end - start == sec(candidate, "durationSec")
                    && start >= sec(candidate, "earliestSec") && end <= sec(candidate, "latestEndSec"),
                    "ASSIGNMENT_WINDOW");
            routes.computeIfAbsent(text(task, "visitId"), key -> new ArrayList<>()).add(assignment);
            var events = loads.computeIfAbsent(text(candidate, "checkpointId"), key -> new TreeMap<>());
            var demand = candidate.get("resourceDemand").bigIntegerValue();
            events.merge(start, demand, BigInteger::add);
            events.merge(end, demand.negate(), BigInteger::add);
        }
        require(tasks.keySet().containsAll(omissions.keySet()), "OMISSION_MISMATCH");
        require(tasks.keySet().containsAll(assignments.keySet()), "ASSIGNMENT_COVERAGE");
        checkCapacity(payload, loads);
        var travel = new HashMap<List<String>, Long>();
        for (var edge : payload.get("travelEdges")) {
            travel.put(List.of(text(edge, "fromLocationId"), text(edge, "toLocationId"),
                    text(edge, "mobilityProfile")), sec(edge, "selectedSec"));
        }
        for (var entry : routes.entrySet()) {
            checkRoute(visits.get(entry.getKey()), entry.getValue(), travel);
        }
        checkPrecedence(payload, assignments);
        checkFirstLast(payload, routes, tasks, exams);
    }

    private static void verifyStatus(JsonNode payload, JsonNode result) {
        String status = text(result, "resultStatus");
        var solver = result.get("solver");
        String checkerStatus = text(result.get("pythonCheck"), "status");
        // A no-assignment result can legitimately leave the checker NOT_RUN.
        require(!checkerStatus.equals("FAILED"), "PYTHON_CHECK_FAILED");
        require(Set.of("FEASIBLE", "OPTIMAL").contains(status)
                && status.equals(text(solver, "solveStatus"))
                && text(result.get("javaValidation"), "status").equals("NOT_RUN")
                && text(result, "acceptanceStatus").equals("PENDING_JAVA_VALIDATION")
                && text(result, "publishStatus").equals("NOT_PUBLISHED")
                && !result.get("isOfficialSchedule").booleanValue()
                && result.get("failure").isNull(), "RESULT_NOT_ACCEPTED");
        require(checkerStatus.equals("PASSED"), "PYTHON_CHECK_FAILED");
        String reason = text(solver, "terminationReason");
        require(reason.equals("UNSPECIFIED") || status.equals("OPTIMAL") && reason.equals("PROVEN_OPTIMAL"),
                "RESULT_NOT_ACCEPTED");
        require(solver.at("/diagnostics/limits").equals(payload.at("/run/solverLimits")), "RESULT_BINDING_MISMATCH");
    }

    private static void checkRoute(JsonNode visit, List<JsonNode> route, Map<List<String>, Long> travel) {
        route.sort(Comparator.comparingLong(a -> sec(a, "startSec")));
        var initial = visit.get("initialObservation");
        long previousEnd = sec(initial, "atSec");
        String previousLocation = text(initial, "locationId");
        for (int i = 0; i < route.size(); i++) {
            var assignment = route.get(i);
            long start = sec(assignment, "startSec");
            require(text(assignment, "orderNo").equals(Integer.toString(i + 1)), "ASSIGNMENT_ORDER");
            require(i == 0 || start >= previousEnd, "VISIT_OVERLAP");
            String location = text(assignment, "locationId");
            Long required = travel.get(List.of(previousLocation, location, text(visit, "mobilityProfile")));
            require(required != null && start - previousEnd >= required,
                    i == 0 ? "INITIAL_TRAVEL_INSUFFICIENT" : "ADJACENT_TRAVEL_INSUFFICIENT");
            previousEnd = sec(assignment, "endSec");
            previousLocation = location;
        }
    }

    private static void checkCapacity(JsonNode payload, Map<String, TreeMap<Long, BigInteger>> loads) {
        var limits = new HashMap<String, TreeMap<Long, BigInteger>>();
        for (var window : payload.get("capacityWindows")) {
            var changes = limits.computeIfAbsent(text(window, "checkpointId"), key -> new TreeMap<>());
            changes.putIfAbsent(sec(window, "endSec"), BigInteger.ZERO);
            changes.put(sec(window, "startSec"), window.get("capacity").bigIntegerValue());
        }
        for (var entry : loads.entrySet()) {
            var events = entry.getValue();
            var changes = limits.getOrDefault(entry.getKey(), new TreeMap<>());
            var endpoints = new TreeSet<>(events.keySet());
            endpoints.addAll(changes.keySet());
            BigInteger load = BigInteger.ZERO;
            BigInteger capacity = BigInteger.ZERO;
            for (long point : endpoints) {
                load = load.add(events.getOrDefault(point, BigInteger.ZERO));
                capacity = changes.getOrDefault(point, capacity);
                require(load.compareTo(capacity) <= 0, "STATION_CAPACITY_EXCEEDED");
            }
        }
    }

    private static void checkPrecedence(JsonNode payload, Map<String, JsonNode> assignments) {
        for (var rule : payload.get("constraints")) {
            var from = assignments.get(text(rule, "fromTaskId"));
            var to = assignments.get(text(rule, "toTaskId"));
            String fromAnchor = text(rule, "fromAnchor").equals("START") ? "startSec" : "endSec";
            String toAnchor = text(rule, "toAnchor").equals("START") ? "startSec" : "endSec";
            long lag = sec(to, toAnchor) - sec(from, fromAnchor);
            require(lag >= sec(rule, "minLagSec")
                    && (rule.get("maxLagSec").isNull() || lag <= sec(rule, "maxLagSec")), "HARD_PRECEDENCE");
        }
    }

    private static void checkFirstLast(JsonNode payload, Map<String, List<JsonNode>> routes,
                                       Map<String, JsonNode> tasks, Map<String, JsonNode> exams) {
        var forward = new HashMap<String, List<String>>();
        var reverse = new HashMap<String, List<String>>();
        for (var rule : payload.get("constraints")) {
            if (text(rule, "fromAnchor").equals("END") && text(rule, "toAnchor").equals("START")) {
                String from = text(rule, "fromTaskId");
                String to = text(rule, "toTaskId");
                forward.computeIfAbsent(from, key -> new ArrayList<>()).add(to);
                reverse.computeIfAbsent(to, key -> new ArrayList<>()).add(from);
            }
        }
        for (var route : routes.values()) {
            for (int i = 0; i < route.size(); i++) {
                String id = text(route.get(i), "taskId");
                String role = text(exams.get(text(tasks.get(id), "examDefId")), "flowRole");
                if (role.equals("NORMAL")) continue;
                require(Set.of("FIRST", "LAST").contains(role), "UNSUPPORTED_CAPABILITY");
                boolean first = role.equals("FIRST");
                require(i == (first ? 0 : route.size() - 1), "FIRST_LAST_ORDER");
                var edges = first ? forward : reverse;
                var seen = new HashSet<String>();
                var pending = new ArrayDeque<String>();
                pending.add(id);
                while (!pending.isEmpty()) {
                    String next = pending.remove();
                    if (seen.add(next)) pending.addAll(edges.getOrDefault(next, List.of()));
                }
                require(route.stream().allMatch(a -> seen.contains(text(a, "taskId"))), "FIRST_LAST_UNEXPANDED");
            }
        }
    }

    private static void checkObjective(JsonNode payload, JsonNode solver, Map<String, JsonNode> assignments) {
        var preferences = index(payload, "softPreferences", "preferenceId");
        var actual = index(solver, "components", "componentId");
        var expected = index(payload.get("objective"), "components", "componentId");
        require(actual.keySet().equals(expected.keySet()), "OBJECTIVE_MISMATCH");
        require(!expected.isEmpty(), "UNSUPPORTED_CAPABILITY");
        var total = BigInteger.ZERO;
        for (var entry : expected.entrySet()) {
            String id = entry.getKey();
            BigInteger value;
            if (id.equals("MAKESPAN")) {
                value = BigInteger.valueOf(assignments.values().stream()
                        .mapToLong(a -> sec(a, "endSec")).max().orElseThrow());
            } else {
                var preference = preferences.get(id.substring("END_BY:".length()));
                value = BigInteger.ZERO;
                var seen = new HashSet<String>();
                for (var task : preference.get("taskIds")) {
                    var a = assignments.get(task.asText());
                    require(seen.add(task.asText()), "UNSUPPORTED_CAPABILITY");
                    if (a != null) {
                        value = value.add(BigInteger.valueOf(Math.max(0,
                                sec(a, "endSec") - sec(preference, "targetSec"))));
                    }
                }
            }
            var weight = new BigInteger(text(entry.getValue(), "weight"));
            var weighted = value.multiply(weight);
            var returned = actual.get(id);
            exact(returned.get("value"), value);
            exact(returned.get("weight"), weight);
            exact(returned.get("weightedValue"), weighted);
            total = total.add(weighted);
        }
        checkScore(solver, total);
    }

    static void checkScore(JsonNode solver, BigInteger total) {
        exact(solver.get("objectiveValue"), total);
        require(text(solver, "gapFormula").equals("ABS_OBJ_BOUND_OVER_MAX_1_ABS_OBJ"), "UNSUPPORTED_CAPABILITY");
        var bound = solver.get("bestBound");
        var gap = solver.get("relativeGap");
        if (bound.isNull()) {
            require(gap.isNull(), "OBJECTIVE_MISMATCH");
        } else {
            var objective = new BigDecimal(total);
            var difference = objective.subtract(new BigDecimal(bound.asText()));
            require(difference.signum() >= 0 && (!text(solver, "solveStatus").equals("OPTIMAL")
                    || difference.signum() == 0), "OBJECTIVE_MISMATCH");
            var expectedGap = difference.divide(objective.abs().max(BigDecimal.ONE), 12, RoundingMode.HALF_EVEN);
            require(!gap.isNull() && expectedGap.compareTo(new BigDecimal(gap.asText())) == 0, "OBJECTIVE_MISMATCH");
        }
    }

    private static void exact(JsonNode node, BigInteger expected) {
        require(node.isTextual() && node.asText().equals(expected.toString()), "OBJECTIVE_MISMATCH");
    }

    private static Map<String, JsonNode> index(JsonNode parent, String array, String key) {
        return SchedulerCandidateValidator.index(parent.get(array), key);
    }

    private static long sec(JsonNode node, String key) {
        return node.get(key).longValue();
    }

    private static String text(JsonNode node, String key) {
        return node.get(key).asText();
    }

    private static void require(boolean condition, String code) {
        if (!condition) throw new SchedulerContractException("CHECK_FAILED", code, "$");
    }
}
