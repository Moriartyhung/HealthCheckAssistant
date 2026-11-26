package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.Assignment;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.CapacityConflict;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Independent hard-constraint checker. All facts come from the pinned request, never the reply. */
final class DynamicReplanVerifier {
    private DynamicReplanVerifier() {}

    record Window(int start, int end) {}
    record Travel(String from, String to, String mobility) {}
    record Occurrence(String visit, String exam, int number) {}

    record Facts(int cutoff, int horizon, Map<String, JsonNode> visits, Map<String, JsonNode> tasks,
                         Map<String, JsonNode> offerings, Map<String, JsonNode> baseline, Map<String, JsonNode> fixed,
                         Map<String, JsonNode> locks, Map<String, JsonNode> candidates,
                         Map<String, JsonNode> departures, Map<String, JsonNode> history,
                         Map<String, List<Window>> serviceWindows, Map<String, List<JsonNode>> capacities,
                         Map<Travel, Integer> edges, JsonNode precedence) {
        static Facts read(JsonNode payload) {
            var facts = payload.path("facts");
            var observations = facts.path("observations");
            var edges = new LinkedHashMap<Travel, Integer>();
            for (var row : array(facts, "travelEdges")) {
                var travel = new Travel(text(row, "fromLocationId"), text(row, "toLocationId"),
                        text(row, "mobilityProfile"));
                require(edges.putIfAbsent(travel, number(row, "selectedSec")) == null, "CHECK_FAILED");
            }
            var windows = new LinkedHashMap<String, List<Window>>();
            for (var row : array(facts, "offerWindows")) {
                windows.computeIfAbsent(text(row, "offeringId"), key -> new ArrayList<>()).add(window(row));
            }
            var capacities = new LinkedHashMap<String, List<JsonNode>>();
            for (var row : array(facts, "capacityWindows")) {
                window(row);
                require(number(row, "capacity") > 0, "CHECK_FAILED");
                capacities.computeIfAbsent(text(row, "checkpointId"), key -> new ArrayList<>()).add(row);
            }
            capacities.values().forEach(segments -> {
                segments.sort(Comparator.comparingInt(segment -> number(segment, "startSec")));
                for (int i = 1; i < segments.size(); i++) {
                    require(number(segments.get(i - 1), "endSec") <= number(segments.get(i), "startSec"), "CHECK_FAILED");
                }
            });
            return new Facts(number(facts, "replanAtSec"), number(facts.path("time"), "horizonSec"),
                    index(facts, "visits", "visitId"), index(facts, "tasks", "taskId"),
                    index(facts, "offerings", "offeringId"), index(payload.path("baseline"), "assignments", "taskId"),
                    index(facts, "fixedOccupancies", "taskId"), index(facts, "locks", "taskId"),
                    index(payload, "candidates", "candidateId"), index(observations, "visits", "visitId"),
                    index(observations, "tasks", "taskId"), windows, capacities, edges, array(facts, "constraints"));
        }
    }

    static List<Assignment> verify(JsonNode payload, JsonNode rows) {
        Facts facts = Facts.read(payload);
        var expected = expectedTasks(facts);
        var assignments = new LinkedHashMap<String, Assignment>();
        for (var row : rows) {
            var assignment = assignment(row);
            require(expected.contains(assignment.taskId())
                    && assignments.putIfAbsent(assignment.taskId(), assignment) == null, "CHECK_FAILED");
            verifyAssignment(facts, assignment, payload.at("/baseline/baselineRunId").textValue());
        }
        require(assignments.keySet().equals(expected), "CHECK_FAILED");
        verifyLocksAndHistory(facts, assignments, payload.at("/baseline/baselineRunId").textValue());
        require(capacityConflict(facts, assignments.values()) == null, "CHECK_FAILED");
        verifyRoutes(facts, assignments.values());
        verifyEdgeCoverage(facts, assignments.values());
        verifyPrecedence(facts, assignments);
        return List.copyOf(assignments.values());
    }

    private static Set<String> expectedTasks(Facts facts) {
        var occurrences = new HashSet<Occurrence>();
        var subjects = new HashSet<String>();
        var expected = new HashSet<String>();
        for (var visit : facts.visits().values()) {
            require(subjects.add(text(visit, "subjectRef")), "CHECK_FAILED");
        }
        for (var entry : facts.tasks().entrySet()) {
            var task = entry.getValue();
            String id = entry.getKey();
            String visit = text(task, "visitId");
            int occurrence = number(task, "occurrenceNo");
            require(facts.visits().containsKey(visit) && occurrence > 0
                    && occurrences.add(new Occurrence(visit, text(task, "examDefId"), occurrence)), "CHECK_FAILED");
            String state = text(task, "status");
            String selection = text(task, "selectionDecision");
            require(Set.of("PENDING", "IN_PROGRESS", "COMPLETED", "CANCELLED", "SKIPPED").contains(state)
                    && Set.of("SELECTED", "NOT_SELECTED").contains(selection)
                    && task.path("required").isBoolean(), "CHECK_FAILED");
            boolean selected = "SELECTED".equals(selection);
            require(!task.path("required").booleanValue() || selected, "CHECK_FAILED");
            require(facts.baseline().containsKey(id) == selected, "CHECK_FAILED");
            if (selected && Set.of("PENDING", "IN_PROGRESS").contains(state)) expected.add(id);
            if ("IN_PROGRESS".equals(state)) require(facts.fixed().containsKey(id) && selected, "CHECK_FAILED");
            if ("PENDING".equals(state)) require(!facts.history().containsKey(id), "CHECK_FAILED");
        }
        require(expected.containsAll(facts.fixed().keySet())
                && facts.tasks().keySet().containsAll(facts.baseline().keySet()), "CHECK_FAILED");
        return expected;
    }

    private static Assignment assignment(JsonNode row) {
        exact(row, "taskId visitId occurrenceNo candidateId offeringId checkpointId startSec endSec orderNo lockKind");
        return new Assignment(text(row, "taskId"), text(row, "visitId"), number(row, "occurrenceNo"),
                row.path("candidateId").isNull() ? null : text(row, "candidateId"), text(row, "offeringId"),
                text(row, "checkpointId"), number(row, "startSec"), number(row, "endSec"),
                number(row, "orderNo"), text(row, "lockKind"));
    }

    private static void verifyAssignment(Facts facts, Assignment row, String baselineRunId) {
        var task = facts.tasks().get(row.taskId());
        String visitId = text(task, "visitId");
        var visit = facts.visits().get(visitId);
        var offer = lookup(facts.offerings(), row.offeringId());
        require(row.visitId().equals(visitId) && row.occurrenceNo() == number(task, "occurrenceNo")
                && row.checkpointId().equals(text(offer, "checkpointId"))
                && task.path("examDefId").equals(offer.path("examDefId")), "CHECK_FAILED");
        require(row.startSec() < row.endSec() && row.endSec() > facts.cutoff() && row.endSec() <= facts.horizon()
                && row.startSec() >= Math.max(number(task, "earliestSec"), number(visit, "releaseSec"))
                && row.endSec() <= Math.min(number(task, "latestEndSec"), number(visit, "deadlineSec")),
                "CHECK_FAILED");
        require(covers(facts.serviceWindows().getOrDefault(row.offeringId(), List.of()),
                Math.max(facts.cutoff(), row.startSec()), row.endSec()), "CHECK_FAILED");

        var fixed = facts.fixed().get(row.taskId());
        if (fixed == null) {
            require(row.candidateId() != null && "NONE".equals(row.lockKind())
                    && "PENDING".equals(text(task, "status")) && row.startSec() >= facts.cutoff()
                    && !facts.locks().containsKey(row.taskId()), "CHECK_FAILED");
            var candidate = lookup(facts.candidates(), row.candidateId());
            require(row.taskId().equals(text(candidate, "taskId"))
                    && row.offeringId().equals(text(candidate, "offeringId"))
                    && row.startSec() >= number(candidate, "earliestSec")
                    && row.endSec() <= number(candidate, "latestEndSec")
                    && row.endSec() - row.startSec() == number(offer, "durationSec"), "CHECK_FAILED");
            return;
        }

        require(row.candidateId() == null && row.lockKind().equals(text(fixed, "lockKind")) && matches(row, fixed),
                "CHECK_FAILED");
        boolean actual = "ACTUAL".equals(row.lockKind());
        if (actual) {
            var observation = lookup(facts.history(), row.taskId());
            require("IN_PROGRESS".equals(text(task, "status"))
                    && row.offeringId().equals(text(observation, "offeringId"))
                    && row.startSec() == number(observation, "actualStartSec")
                    && row.endSec() == number(observation, "expectedEndSec")
                    && row.startSec() <= number(observation, "observedAtSec")
                    && number(observation, "observedAtSec") <= facts.cutoff()
                    && observation.path("actualEndSec").isNull(), "CHECK_FAILED");
            text(observation, "attemptId");
        } else {
            require("MANUAL".equals(row.lockKind()) && "PENDING".equals(text(task, "status"))
                    && row.startSec() >= facts.cutoff()
                    && row.endSec() - row.startSec() == number(offer, "durationSec")
                    && facts.locks().containsKey(row.taskId()), "CHECK_FAILED");
        }
        if (facts.locks().containsKey(row.taskId())) {
            var lock = facts.locks().get(row.taskId());
            require(baselineRunId.equals(text(lock, "baselineRunId")) && matches(row, lock)
                    && matches(row, lookup(facts.baseline(), row.taskId())), "CHECK_FAILED");
        }
    }

    static void verifyLocksAndHistory(Facts facts, Map<String, Assignment> assignments, String baselineRunId) {
        verifyHistory(facts);
        verifyHistoricalLocks(facts, assignments.keySet(), baselineRunId);
    }

    static void verifyHistory(Facts facts) {
        var attempts = new HashSet<String>();
        require(facts.tasks().keySet().containsAll(facts.history().keySet()), "CHECK_FAILED");
        for (var entry : facts.tasks().entrySet()) {
            var observation = facts.history().get(entry.getKey());
            var task = entry.getValue();
            String state = text(task, "status");
            if ("PENDING".equals(state)) continue;
            require(observation != null, "CHECK_FAILED");
            exact(observation, "taskId attemptId observedAtSec actualStartSec actualEndSec expectedEndSec offeringId reason");
            int observed = number(observation, "observedAtSec");
            require(observed <= facts.cutoff(), "CHECK_FAILED");
            var start = optionalNumber(observation, "actualStartSec");
            var end = optionalNumber(observation, "actualEndSec");
            var expectedEnd = optionalNumber(observation, "expectedEndSec");
            require((start == null || start <= observed) && (end == null || end <= observed)
                    && (start == null || end == null || start < end), "CHECK_FAILED");
            if (!observation.path("attemptId").isNull()) {
                require(attempts.add(text(observation, "attemptId")), "CHECK_FAILED");
            }
            if (!observation.path("offeringId").isNull()) {
                var offering = lookup(facts.offerings(), text(observation, "offeringId"));
                require(offering.path("examDefId").equals(task.path("examDefId")), "CHECK_FAILED");
            }
            if ("IN_PROGRESS".equals(state)) {
                require(start != null && end == null && expectedEnd != null && expectedEnd > facts.cutoff(),
                        "CHECK_FAILED");
            } else if ("COMPLETED".equals(state)) {
                require(end != null && expectedEnd == null, "CHECK_FAILED");
            } else {
                text(observation, "reason");
                require(expectedEnd == null && (start == null || end != null), "CHECK_FAILED");
            }
        }
    }

    static void verifyHistoricalLocks(Facts facts, Set<String> assignedTaskIds, String baselineRunId) {
        for (var entry : facts.locks().entrySet()) {
            if (assignedTaskIds.contains(entry.getKey())) continue;
            var task = lookup(facts.tasks(), entry.getKey());
            var observation = lookup(facts.history(), entry.getKey());
            var lock = entry.getValue();
            var baseline = lookup(facts.baseline(), entry.getKey());
            require("COMPLETED".equals(text(task, "status")) && baselineRunId.equals(text(lock, "baselineRunId"))
                    && lock.path("offeringId").equals(observation.path("offeringId"))
                    && lock.path("startSec").equals(observation.path("actualStartSec"))
                    && lock.path("endSec").equals(observation.path("actualEndSec"))
                    && lock.path("offeringId").equals(baseline.path("offeringId"))
                    && lock.path("startSec").equals(baseline.path("startSec"))
                    && lock.path("endSec").equals(baseline.path("endSec")), "CHECK_FAILED");
        }
    }

    private static boolean matches(Assignment row, JsonNode slot) {
        return row.offeringId().equals(text(slot, "offeringId")) && row.startSec() == number(slot, "startSec")
                && row.endSec() == number(slot, "endSec");
    }

    static void verifyFixedAssignments(Facts facts, String baselineRunId) {
        for (var entry : facts.fixed().entrySet()) {
            String taskId = entry.getKey();
            var task = lookup(facts.tasks(), taskId);
            var slot = entry.getValue();
            String offeringId = text(slot, "offeringId");
            var offering = lookup(facts.offerings(), offeringId);
            var assignment = new Assignment(taskId, text(task, "visitId"), number(task, "occurrenceNo"),
                    null, offeringId, text(offering, "checkpointId"), number(slot, "startSec"),
                    number(slot, "endSec"), 0, text(slot, "lockKind"));
            verifyAssignment(facts, assignment, baselineRunId);
        }
    }

    static CapacityConflict fixedCapacityConflict(JsonNode payload) {
        Facts facts = Facts.read(payload);
        var occupancies = new ArrayList<Assignment>();
        for (var entry : facts.fixed().entrySet()) {
            var slot = entry.getValue();
            String offeringId = text(slot, "offeringId");
            String station = text(lookup(facts.offerings(), offeringId), "checkpointId");
            occupancies.add(new Assignment(entry.getKey(), null, 0, null, offeringId, station,
                    number(slot, "startSec"), number(slot, "endSec"), 0, text(slot, "lockKind")));
        }
        return capacityConflict(facts, occupancies);
    }

    static CapacityConflict capacityConflict(Facts facts, Iterable<Assignment> assignments) {
        var stations = new LinkedHashMap<String, List<Assignment>>();
        for (var row : assignments) stations.computeIfAbsent(row.checkpointId(), key -> new ArrayList<>()).add(row);
        for (var entry : stations.entrySet()) {
            var segments = facts.capacities().getOrDefault(entry.getKey(), List.of());
            var points = new TreeSet<Integer>();
            points.add(facts.cutoff());
            for (var row : entry.getValue()) {
                points.add(Math.max(row.startSec(), facts.cutoff()));
                points.add(row.endSec());
            }
            for (var segment : segments) {
                points.add(Math.max(facts.cutoff(), number(segment, "startSec")));
                points.add(Math.max(facts.cutoff(), number(segment, "endSec")));
            }
            var ticks = List.copyOf(points);
            for (int i = 0; i + 1 < ticks.size(); i++) {
                int point = ticks.get(i);
                long load = 0;
                for (var row : entry.getValue()) {
                    if (row.startSec() <= point && point < row.endSec()) {
                        int demand = number(facts.offerings().get(row.offeringId()), "resourceDemand");
                        require(demand > 0, "CHECK_FAILED");
                        load += demand;
                    }
                }
                int available = segments.stream().filter(segment -> number(segment, "startSec") <= point
                        && point < number(segment, "endSec")).findFirst().map(segment -> number(segment, "capacity"))
                        .orElse(0);
                if (load > available) return new CapacityConflict(entry.getKey(), point, ticks.get(i + 1));
            }
        }
        return null;
    }

    private static void verifyRoutes(Facts facts, Iterable<Assignment> assignments) {
        var visits = new LinkedHashMap<String, List<Assignment>>();
        for (var row : assignments) visits.computeIfAbsent(row.visitId(), key -> new ArrayList<>()).add(row);
        for (var entry : visits.entrySet()) {
            String visitId = entry.getKey();
            var route = entry.getValue();
            route.sort(Comparator.comparingInt(Assignment::startSec));
            String mobility = text(facts.visits().get(visitId), "mobilityProfile");
            String location = null;
            int available = 0;
            if (!"ACTUAL".equals(route.get(0).lockKind())) {
                var observation = lookup(facts.departures(), visitId);
                location = text(observation, "locationId");
                available = number(observation, "availableAtSec");
                int observed = number(observation, "observedAtSec");
                require(observed <= facts.cutoff() && observed <= available, "CHECK_FAILED");
                for (var historical : facts.history().entrySet()) {
                    var task = facts.tasks().get(historical.getKey());
                    if (visitId.equals(text(task, "visitId")) && "COMPLETED".equals(text(task, "status"))) {
                        require(number(historical.getValue(), "actualEndSec") <= observed, "CHECK_FAILED");
                    }
                }
            }
            for (int i = 0; i < route.size(); i++) {
                var row = route.get(i);
                var destination = text(facts.offerings().get(row.offeringId()), "locationId");
                require(row.orderNo() == i + 1, "CHECK_FAILED");
                if ("ACTUAL".equals(row.lockKind())) {
                    require(i == 0, "CHECK_FAILED");
                } else {
                    var travel = facts.edges().get(new Travel(location, destination, mobility));
                    require(travel != null && (long) available + travel <= row.startSec(), "CHECK_FAILED");
                }
                available = row.endSec();
                location = destination;
            }
        }
    }

    private static void verifyEdgeCoverage(Facts facts, Iterable<Assignment> assignments) {
        var choices = new LinkedHashMap<String, Map<String, Set<String>>>();
        var activeLocations = new LinkedHashMap<String, String>();
        var byTask = new LinkedHashMap<String, Set<String>>();
        for (var candidate : facts.candidates().values()) {
            var offer = lookup(facts.offerings(), text(candidate, "offeringId"));
            byTask.computeIfAbsent(text(candidate, "taskId"), key -> new HashSet<>()).add(text(offer, "locationId"));
        }
        for (var assignment : assignments) {
            String visitId = assignment.visitId();
            String location = text(lookup(facts.offerings(), assignment.offeringId()), "locationId");
            if ("ACTUAL".equals(assignment.lockKind())) {
                activeLocations.put(visitId, location);
            } else {
                var locations = "MANUAL".equals(assignment.lockKind()) ? Set.of(location)
                        : byTask.get(assignment.taskId());
                choices.computeIfAbsent(visitId, key -> new LinkedHashMap<>()).put(assignment.taskId(), locations);
            }
        }
        for (var visit : choices.entrySet()) {
            String visitId = visit.getKey();
            String initial = activeLocations.get(visitId);
            if (initial == null) initial = text(lookup(facts.departures(), visitId), "locationId");
            String mobility = text(lookup(facts.visits(), visitId), "mobilityProfile");
            for (var destination : visit.getValue().entrySet()) {
                requireEdges(facts, Set.of(initial), destination.getValue(), mobility);
                for (var origin : visit.getValue().entrySet()) {
                    if (!origin.getKey().equals(destination.getKey())) {
                        requireEdges(facts, origin.getValue(), destination.getValue(), mobility);
                    }
                }
            }
        }
    }

    private static void requireEdges(Facts facts, Set<String> origins, Set<String> destinations, String mobility) {
        for (String origin : origins) {
            for (String destination : destinations) {
                require(facts.edges().containsKey(new Travel(origin, destination, mobility)), "CHECK_FAILED");
            }
        }
    }

    private static void verifyPrecedence(Facts facts, Map<String, Assignment> assignments) {
        for (var edge : facts.precedence()) {
            String left = text(edge, "fromTaskId");
            String right = text(edge, "toTaskId");
            var before = lookup(facts.tasks(), left);
            var after = lookup(facts.tasks(), right);
            require(!left.equals(right) && before.path("visitId").equals(after.path("visitId"))
                    && "SELECTED".equals(text(before, "selectionDecision"))
                    && "SELECTED".equals(text(after, "selectionDecision")), "CHECK_FAILED");
            if (removed(after)) continue;
            require(!removed(before), "CHECK_FAILED");
            int elapsed = anchor(facts, assignments, right, text(edge, "toAnchor"))
                    - anchor(facts, assignments, left, text(edge, "fromAnchor"));
            require(elapsed >= number(edge, "minLagSec")
                    && (edge.path("maxLagSec").isNull() || elapsed <= number(edge, "maxLagSec")), "CHECK_FAILED");
        }
    }

    private static boolean removed(JsonNode task) {
        return Set.of("CANCELLED", "SKIPPED").contains(text(task, "status"));
    }

    private static int anchor(Facts facts, Map<String, Assignment> assignments, String taskId, String anchor) {
        require(Set.of("START", "END").contains(anchor), "CHECK_FAILED");
        boolean start = "START".equals(anchor);
        var assigned = assignments.get(taskId);
        if (assigned != null) return start ? assigned.startSec() : assigned.endSec();
        require("COMPLETED".equals(text(lookup(facts.tasks(), taskId), "status")), "CHECK_FAILED");
        var observation = lookup(facts.history(), taskId);
        int time = number(observation, start ? "actualStartSec" : "actualEndSec");
        require(time <= number(observation, "observedAtSec"), "CHECK_FAILED");
        return time;
    }

    static boolean hasEmptyHardWindow(JsonNode payload) {
        Facts facts = Facts.read(payload);
        return expectedTasks(facts).stream().filter(id -> !facts.fixed().containsKey(id))
                .anyMatch(id -> cannotFit(facts, id));
    }

    static void deriveCandidates(ObjectNode payload) {
        var derived = payload.putArray("effectiveOfferWindows");
        var candidates = payload.putArray("candidates");
        Facts facts = Facts.read(payload);
        var byOffering = new LinkedHashMap<String, List<Window>>();
        for (var entry : facts.offerings().entrySet()) {
            var windows = effectiveWindows(facts, entry.getKey(), entry.getValue());
            byOffering.put(entry.getKey(), windows);
            for (var window : windows) {
                derived.addObject().put("offeringId", entry.getKey()).put("startSec", window.start())
                        .put("endSec", window.end());
            }
        }
        for (var entry : facts.tasks().entrySet()) {
            var task = entry.getValue();
            if (!"PENDING".equals(text(task, "status")) || !"SELECTED".equals(text(task, "selectionDecision"))
                    || facts.fixed().containsKey(entry.getKey())) continue;
            var visit = lookup(facts.visits(), text(task, "visitId"));
            for (var offer : facts.offerings().entrySet()) {
                if (!offer.getValue().path("examDefId").equals(task.path("examDefId"))) continue;
                for (var window : byOffering.get(offer.getKey())) {
                    int start = Math.max(window.start(), Math.max(facts.cutoff(),
                            Math.max(number(task, "earliestSec"), number(visit, "releaseSec"))));
                    int end = Math.min(window.end(), Math.min(number(task, "latestEndSec"), number(visit, "deadlineSec")));
                    if ((long) start + number(offer.getValue(), "durationSec") > end) continue;
                    require(candidates.size() < DynamicReplanFlow.MAX_CANDIDATES, "INPUT_INVALID");
                    candidates.addObject().put("candidateId", "C-" + (candidates.size() + 1))
                            .put("taskId", entry.getKey()).put("offeringId", offer.getKey())
                            .put("earliestSec", start).put("latestEndSec", end);
                }
            }
        }
    }

    static void verifyCandidateUniverse(JsonNode payload) {
        ObjectNode generated = payload.deepCopy();
        deriveCandidates(generated);
        require(windowSet(array(generated, "effectiveOfferWindows"), false)
                        .equals(windowSet(array(payload, "effectiveOfferWindows"), false))
                && windowSet(array(generated, "candidates"), true)
                        .equals(windowSet(array(payload, "candidates"), true)), "CHECK_FAILED");
    }

    private static Set<JsonNode> windowSet(JsonNode rows, boolean candidate) {
        var result = new HashSet<JsonNode>();
        for (var raw : rows) {
            exact(raw, candidate ? "candidateId taskId offeringId earliestSec latestEndSec"
                    : "offeringId startSec endSec");
            ObjectNode row = raw.deepCopy();
            if (candidate) row.remove("candidateId");
            require(result.add(row), "CHECK_FAILED");
        }
        return result;
    }

    private static boolean cannotFit(Facts facts, String id) {
        var task = facts.tasks().get(id);
        var visit = lookup(facts.visits(), text(task, "visitId"));
        int lower = Math.max(facts.cutoff(), Math.max(number(task, "earliestSec"), number(visit, "releaseSec")));
        int upper = Math.min(number(task, "latestEndSec"), number(visit, "deadlineSec"));
        var matches = facts.offerings().entrySet().stream()
                .filter(entry -> entry.getValue().path("examDefId").equals(task.path("examDefId"))).toList();
        require(!matches.isEmpty(), "CHECK_FAILED");
        for (var entry : matches) {
            var offer = entry.getValue();
            int duration = number(offer, "durationSec");
            for (var window : effectiveWindows(facts, entry.getKey(), offer)) {
                if ((long) Math.max(lower, window.start()) + duration <= Math.min(upper, window.end())) return false;
            }
        }
        return true;
    }

    private static List<Window> effectiveWindows(Facts facts, String offeringId, JsonNode offer) {
        var raw = facts.serviceWindows().getOrDefault(offeringId, List.of());
        var open = facts.capacities().getOrDefault(text(offer, "checkpointId"), List.of())
                .stream().map(DynamicReplanVerifier::window).toList();
        require(raw.isEmpty() || !open.isEmpty(), "DATA_INCOMPLETE");
        var result = new ArrayList<Window>();
        var stationWindows = merge(open);
        for (var service : merge(raw)) {
            for (var station : stationWindows) {
                int start = Math.max(service.start(), station.start());
                int end = Math.min(service.end(), station.end());
                if (start < end) result.add(new Window(start, end));
            }
        }
        return result;
    }

    static boolean covers(List<Window> windows, int start, int end) {
        return merge(windows).stream().anyMatch(window -> window.start() <= start && end <= window.end());
    }

    private static List<Window> merge(List<Window> windows) {
        var result = new ArrayList<Window>();
        for (var window : windows.stream().sorted(Comparator.comparingInt(Window::start)).toList()) {
            if (result.isEmpty() || result.get(result.size() - 1).end() < window.start()) {
                result.add(window);
            } else {
                int last = result.size() - 1;
                var previous = result.get(last);
                result.set(last, new Window(previous.start(), Math.max(previous.end(), window.end())));
            }
        }
        return result;
    }

    private static Window window(JsonNode row) {
        int start = number(row, "startSec");
        int end = number(row, "endSec");
        require(start < end, "CHECK_FAILED");
        return new Window(start, end);
    }

    private static JsonNode lookup(Map<String, JsonNode> items, String key) {
        var result = items.get(key);
        require(result != null, "CHECK_FAILED");
        return result;
    }

    static Map<String, JsonNode> index(JsonNode parent, String array, String key) {
        var result = new LinkedHashMap<String, JsonNode>();
        for (var node : array(parent, array)) {
            require(node.isObject() && result.putIfAbsent(text(node, key), node) == null, "INPUT_INVALID");
        }
        return result;
    }

    static JsonNode array(JsonNode parent, String name) {
        var node = parent.path(name);
        require(node.isArray() && node.size() <= 10_000, "INPUT_INVALID");
        return node;
    }

    static void exact(JsonNode row, String fields) {
        var expected = Set.of(fields.split(" "));
        require(row.isObject() && row.size() == expected.size() && expected.stream().allMatch(row::has),
                "INPUT_INVALID");
    }

    static String text(JsonNode node, String field) {
        var value = node.path(field).textValue();
        require(value != null && !value.isBlank() && value.length() <= 128, "INPUT_INVALID");
        return value;
    }

    static int number(JsonNode node, String field) {
        var value = node.path(field);
        require(value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0, "INPUT_INVALID");
        return value.intValue();
    }

    private static Integer optionalNumber(JsonNode node, String field) {
        return node.path(field).isNull() ? null : number(node, field);
    }

    static void require(boolean condition, String code) {
        if (!condition) throw new Refusal(code);
    }

    static final class Refusal extends RuntimeException {
        Refusal(String code) { super(code); }
        String code() { return getMessage(); }
    }
}
