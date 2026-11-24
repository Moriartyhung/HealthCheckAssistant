package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.Assignment;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.Facts;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.Occurrence;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.Travel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.*;
import static com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis.*;

final class DynamicRouteProjection {
    private static final Comparator<Stop> CHRONOLOGICAL = Comparator.comparingInt(Stop::startSec)
            .thenComparing(Stop::taskId);
    private static final String BASELINE = "BASELINE_PLAN";
    private static final String CANDIDATE = "REPLAN_CANDIDATE";
    private static final String PUBLICATION = "NOT_PUBLISHED";
    private static final Set<String> STATES = Set.of("PENDING", "QUEUED", "IN_PROGRESS", "COMPLETED",
            "CANCELLED", "SKIPPED");
    private final JsonNode payload;
    private final Facts facts;
    private final List<Stop> original;
    private final List<Stop> remaining;

    record Anchor(String location, int seconds) {}

    DynamicRouteProjection(JsonNode payload) {
        this.payload = payload;
        facts = Facts.read(payload);
        require(facts.baseline().keySet().stream().allMatch(facts.tasks()::containsKey), "DATA_INCOMPLETE");
        var before = new ArrayList<Stop>();
        for (var entry : facts.baseline().entrySet()) {
            String id = entry.getKey();
            var slot = entry.getValue();
            var fixed = facts.fixed().get(id);
            before.add(stop(id, text(slot, "offeringId"), number(slot, "startSec"), number(slot, "endSec"), 0,
                    fixed == null ? "NONE" : text(fixed, "lockKind")));
        }
        original = enumerate(before);
        remaining = enumerate(original.stream().filter(stop -> active(task(stop.taskId()))).toList());
    }

    List<Stop> candidate(List<Assignment> assignments) {
        return assignments.stream().map(row -> stop(row.taskId(), row.offeringId(), row.startSec(), row.endSec(),
                row.orderNo(), row.lockKind())).sorted(Comparator.comparing(Stop::visitId).thenComparingInt(Stop::orderNo))
                .toList();
    }

    private Stop stop(String taskId, String offeringId, int start, int end, int order, String lock) {
        var task = task(taskId);
        var offer = facts.offerings().get(offeringId);
        require(offer != null && facts.visits().containsKey(text(task, "visitId")), "DATA_INCOMPLETE");
        return new Stop(text(task, "visitId"), taskId, text(task, "examDefId"), number(task, "occurrenceNo"),
                offeringId, text(offer, "checkpointId"), text(offer, "locationId"), start, end, order, lock);
    }

    private JsonNode task(String id) {
        JsonNode task = facts.tasks().get(id);
        require(task != null, "DATA_INCOMPLETE");
        return task;
    }

    private static boolean selected(JsonNode task) { return "SELECTED".equals(text(task, "selectionDecision")); }

    private static boolean active(JsonNode task) {
        return selected(task) && Set.of("PENDING", "IN_PROGRESS", "QUEUED").contains(text(task, "status"));
    }

    private static List<Stop> enumerate(List<Stop> stops) {
        var result = new ArrayList<Stop>();
        for (var route : routes(stops).values()) {
            for (int i = 0; i < route.size(); i++) {
                var stop = route.get(i);
                result.add(new Stop(stop.visitId(), stop.taskId(), stop.examDefId(), stop.occurrenceNo(),
                        stop.offeringId(), stop.checkpointId(), stop.locationId(), stop.startSec(), stop.endSec(),
                        i + 1, stop.lockKind()));
            }
        }
        return List.copyOf(result);
    }

    private static Map<String, List<Stop>> routes(List<Stop> stops) {
        return stops.stream().sorted(Comparator.comparing(Stop::visitId).thenComparing(CHRONOLOGICAL))
                .collect(Collectors.groupingBy(Stop::visitId, LinkedHashMap::new, Collectors.toList()));
    }

    Metrics metrics(List<Stop> stops) {
        var routes = routes(stops);
        if (routes.isEmpty()) return null;
        var due = payload.at("/objectivePolicy/visitDueSec");
        boolean comparableDue = routes.keySet().stream().allMatch(due::has);
        long total = 0, max = 0, tardiness = 0;
        int finish = 0, tardyVisits = 0;
        for (var entry : routes.entrySet()) {
            String visitId = entry.getKey();
            var route = entry.getValue();
            Anchor anchor = departure(visitId, route);
            require(anchor != null, "DATA_INCOMPLETE");
            int end = anchor.seconds();
            String location = anchor.location();
            long wait = 0;
            for (var stop : route) {
                if ("ACTUAL".equals(stop.lockKind())) continue;
                Integer move = travel(visitId, location, stop.locationId());
                require(move != null, "DATA_INCOMPLETE");
                long gap = (long) stop.startSec() - end - move;
                require(gap >= 0, "CHECK_FAILED");
                wait += gap;
                end = stop.endSec();
                location = stop.locationId();
            }
            total += wait;
            max = Math.max(max, wait);
            finish = Math.max(finish, end);
            if (comparableDue) {
                int late = Math.max(0, end - number(due, visitId));
                tardiness += late;
                if (late > 0) tardyVisits++;
            }
        }
        String average = BigDecimal.valueOf(total)
                .divide(BigDecimal.valueOf(routes.size()), 3, RoundingMode.HALF_UP).toPlainString();
        long objective = switch (text(payload, "strategy")) {
            case "MIN_TOTAL_WAITING_TIME" -> total;
            case "MIN_MAX_WAITING_TIME" -> max;
            case "MIN_MAKESPAN" -> finish;
            case "MIN_TOTAL_TARDINESS" -> {
                require(comparableDue, "DATA_INCOMPLETE");
                yield tardiness;
            }
            default -> throw new Refusal("UNSUPPORTED_CAPABILITY");
        };
        return new Metrics(routes.size(), total, average, max, finish, finish,
                comparableDue ? tardiness : null, comparableDue ? tardyVisits : null, objective);
    }

    private Anchor departure(String visitId, List<Stop> route) {
        for (var stop : route) {
            if ("ACTUAL".equals(stop.lockKind())) {
                var fixed = facts.fixed().get(stop.taskId());
                if (fixed == null) return null;
                var offer = facts.offerings().get(text(fixed, "offeringId"));
                return offer == null ? null : new Anchor(text(offer, "locationId"), number(fixed, "endSec"));
            }
        }
        var observed = facts.departures().get(visitId);
        if (observed == null || !observed.hasNonNull("locationId") || !observed.hasNonNull("observedAtSec")
                || !observed.hasNonNull("availableAtSec")) return null;
        int observedAt = number(observed, "observedAtSec");
        int available = number(observed, "availableAtSec");
        if (observedAt > facts.cutoff() || observedAt > available || available > facts.horizon()) return null;
        for (var entry : facts.tasks().entrySet()) {
            var task = entry.getValue();
            if (!visitId.equals(text(task, "visitId")) || !"COMPLETED".equals(text(task, "status"))) continue;
            Integer end = actual(entry.getKey(), "END");
            if (end == null || end > observedAt) return null;
        }
        return new Anchor(text(observed, "locationId"), available);
    }

    private Integer travel(String visitId, String from, String to) {
        return facts.edges().get(new Travel(from, to, text(facts.visits().get(visitId), "mobilityProfile")));
    }

    private Integer actual(String taskId, String anchor) {
        var evidence = facts.history().get(taskId);
        String key = "START".equals(anchor) ? "actualStartSec" : "actualEndSec";
        if (evidence == null || !evidence.hasNonNull(key) || !evidence.hasNonNull("observedAtSec")) return null;
        int known = number(evidence, key);
        int observed = number(evidence, "observedAtSec");
        return known <= observed && observed <= facts.cutoff() ? known : null;
    }

    Next baselineNext(String visitId, int now, Versions versions, List<Issue> issues) {
        Versions baseline = new Versions(versions.baselineRunId(), versions.baselineRevision(), null, null,
                versions.snapshotHash());
        if (!facts.visits().containsKey(visitId)) return unavailable(BASELINE, "UNKNOWN_VISIT", visitId, baseline);
        var missing = issues.stream().filter(issue -> issue.code().startsWith("MISSING_")).findFirst();
        if (missing.isPresent()) return unavailable(BASELINE, "DATA_INCOMPLETE", visitId, baseline, missing.get().code());
        if (!issues.isEmpty()) return unavailable(BASELINE, "BASELINE_INVALID", visitId, baseline, issues.get(0).code());
        return next(BASELINE, remaining, visitId, now, baseline, List.of());
    }

    Next candidateNext(List<Stop> candidate, String visitId, int now, Versions versions, List<Change> changes) {
        return next(CANDIDATE, candidate, visitId, now, versions, changes);
    }

    private Next next(String source, List<Stop> stops, String visitId, int now, Versions versions, List<Change> changes) {
        if (!facts.visits().containsKey(visitId)) return unavailable(source, "UNKNOWN_VISIT", visitId, versions);
        var route = stops.stream().filter(stop -> visitId.equals(stop.visitId())).sorted(CHRONOLOGICAL).toList();
        var stop = route.stream().filter(row -> "PENDING".equals(text(task(row.taskId()), "status")))
                .findFirst().orElse(null);
        if (stop == null) {
            if (!route.isEmpty()) return unavailable(source, "IN_PROGRESS", visitId, versions);
            var selected = facts.tasks().values().stream()
                    .filter(task -> visitId.equals(text(task, "visitId")) && selected(task)).toList();
            boolean allCompleted = !selected.isEmpty()
                    && selected.stream().allMatch(task -> "COMPLETED".equals(text(task, "status")));
            return unavailable(source, allCompleted ? "ALL_COMPLETED" : "NO_REMAINING_TASKS", visitId, versions);
        }
        Anchor anchor = departure(visitId, route);
        Integer move = anchor == null ? null : travel(visitId, anchor.location(), stop.locationId());
        if (move == null) return unavailable(source, "DATA_INCOMPLETE", visitId, versions);
        if ((route.stream().anyMatch(row -> "ACTUAL".equals(row.lockKind())) && now >= anchor.seconds())
                || hasElapsedOccupancy(stop.checkpointId(), now)) {
            return unavailable(source, "AWAITING_EXECUTION_COMPLETION", visitId, versions);
        }
        String invalid = BASELINE.equals(source) ? "BASELINE_INVALID" : "CANDIDATE_INVALID";
        if (now > stop.startSec() || Math.max((long) now, anchor.seconds()) + move > stop.startSec()) {
            return unavailable(source, invalid, visitId, versions);
        }
        for (var edge : facts.precedence()) {
            if (!stop.taskId().equals(text(edge, "toTaskId"))) continue;
            String predecessor = text(edge, "fromTaskId");
            String anchorKind = text(edge, "fromAnchor");
            var status = text(task(predecessor), "status");
            boolean eligible = "COMPLETED".equals(status) || "IN_PROGRESS".equals(status) && "START".equals(anchorKind);
            if (!eligible || actual(predecessor, anchorKind) == null) {
                return new Next(source, planKind(source), "PRECEDENCE_BLOCKED", visitId, stop, null, null,
                        "HARD_ANCHOR_UNOBSERVED", versions, PUBLICATION);
            }
        }
        int planned = Math.max(anchor.seconds(), stop.startSec() - move);
        String status = now < planned ? "WAIT_TO_DEPART" : "GO_NOW";
        String reason = BASELINE.equals(source) ? "BASELINE_ORDER" : changes.stream()
                .filter(change -> stop.taskId().equals(change.taskId())).map(Change::reason)
                .findFirst().orElse("VERIFIED_CANDIDATE_ORDER");
        return new Next(source, planKind(source), status, visitId, stop, anchor.seconds(), planned, reason,
                versions, PUBLICATION);
    }

    private boolean hasElapsedOccupancy(String station, int now) {
        for (var fixed : facts.fixed().values()) {
            if (!"ACTUAL".equals(text(fixed, "lockKind")) || number(fixed, "endSec") > now) continue;
            var offer = facts.offerings().get(text(fixed, "offeringId"));
            if (offer != null && station.equals(text(offer, "checkpointId"))) return true;
        }
        return false;
    }

    Comparison compare(List<Stop> candidate, Metrics candidateMetrics, Versions versions) {
        List<Issue> issues = baselineIssues();
        var originalPlan = new Plan(versions.baselineRunId(), versions.baselineRevision(), "SYNTHETIC_REFERENCE",
                issues.isEmpty(), issues, groups(original, Stop::visitId, this::visitLabel),
                groups(original, Stop::checkpointId, id -> "站點 " + id), issues.isEmpty() ? metrics(remaining) : null);
        var candidatePlan = new Plan(versions.candidateRunId(), versions.candidateRevision(), "SYNTHETIC_CANDIDATE",
                true, List.of(), groups(candidate, Stop::visitId, this::visitLabel),
                groups(candidate, Stop::checkpointId, id -> "站點 " + id), candidateMetrics);
        var changes = differences(candidate);
        long count = changes.stream().filter(change -> !change.fields().isEmpty()).count();
        return new Comparison(versions, facts.cutoff(), text(payload.at("/facts/time"), "epochAt"),
                text(payload, "strategy"), originalPlan, candidatePlan, changes, count, originalPlan.metrics() != null);
    }

    private String visitLabel(String id) { return text(facts.visits().get(id), "subjectRef"); }

    private static List<Group> groups(List<Stop> rows, Function<Stop, String> key, Function<String, String> label) {
        return rows.stream().collect(Collectors.groupingBy(key)).entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> new Group(entry.getKey(), label.apply(entry.getKey()),
                        entry.getValue().stream().sorted(CHRONOLOGICAL).toList())).toList();
    }

    private static Map<String, Stop> byTask(List<Stop> stops) {
        return stops.stream().collect(Collectors.toMap(Stop::taskId, Function.identity()));
    }

    private List<Change> differences(List<Stop> candidate) {
        var before = byTask(original);
        var activeBefore = byTask(remaining);
        var after = byTask(candidate);
        var result = new ArrayList<Change>();
        for (var entry : facts.tasks().entrySet()) {
            String id = entry.getKey();
            var task = entry.getValue();
            Stop left = before.get(id), right = after.get(id);
            String state = text(task, "status");
            var fields = new ArrayList<String>();
            String reason;
            if (right == null) {
                if (left != null) fields.add("REMOVED");
                var event = facts.history().get(id);
                reason = event != null && event.hasNonNull("reason") ? text(event, "reason") : state;
                state = switch (state) {
                    case "COMPLETED" -> "COMPLETED_SINCE_BASELINE";
                    case "CANCELLED" -> "CANCELLED_SINCE_BASELINE";
                    case "SKIPPED" -> "SKIPPED_SINCE_BASELINE";
                    default -> "NOT_SELECTED";
                };
                if ("NOT_SELECTED".equals(state)) reason = state;
            } else {
                require(left != null, "CHECK_FAILED");
                if (!left.checkpointId().equals(right.checkpointId())) fields.add("STATION");
                if (!left.locationId().equals(right.locationId())) fields.add("LOCATION");
                if (!left.offeringId().equals(right.offeringId())) fields.add("OFFERING");
                if (left.startSec() != right.startSec() || left.endSec() != right.endSec()) fields.add("TIME");
                if (activeBefore.get(id).orderNo() != right.orderNo()) fields.add("ORDER");
                state = fields.isEmpty() ? "UNCHANGED" : "MOVED";
                reason = switch (right.lockKind()) {
                    case "ACTUAL" -> "FIXED_EXECUTION_OBSERVATION";
                    case "MANUAL" -> "MANUAL_LOCK";
                    default -> fields.isEmpty() ? "VERIFIED_CANDIDATE_ORDER" : "CURRENT_SNAPSHOT_REPLAN";
                };
            }
            result.add(new Change(text(task, "visitId"), id, text(task, "examDefId"), number(task, "occurrenceNo"),
                    state, left, right, fields, reason));
        }
        return List.copyOf(result);
    }

    List<Issue> baselineIssues() {
        var result = new ArrayList<Issue>();
        var planned = byTask(remaining);
        var occurrences = new HashSet<Occurrence>();
        var subjects = new HashSet<String>();
        var stationLocations = new LinkedHashMap<String, String>();
        for (var offering : facts.offerings().values()) {
            String station = text(offering, "checkpointId");
            String location = text(offering, "locationId");
            String previous = stationLocations.putIfAbsent(station, location);
            if (previous != null && !previous.equals(location)) {
                result.add(new Issue("INVALID_STATION_LOCATION", null, null, station, null, null));
            }
        }
        for (var visit : facts.visits().values()) {
            if (!subjects.add(text(visit, "subjectRef"))) result.add(issue("DUPLICATE_SUBJECT", null, null));
        }
        for (var entry : facts.tasks().entrySet()) {
            String id = entry.getKey();
            var task = entry.getValue();
            String state = text(task, "status");
            String visit = text(task, "visitId");
            int occurrence = number(task, "occurrenceNo");
            if (!facts.visits().containsKey(visit) || occurrence == 0
                    || !occurrences.add(new Occurrence(visit, text(task, "examDefId"), occurrence))) {
                result.add(issue("INVALID_OCCURRENCE_IDENTITY", id, null));
            }
            if (!STATES.contains(state)) result.add(issue("POLICY_UNRESOLVED", id, null));
            var fixed = facts.fixed().get(id);
            if (fixed != null && (!active(task) || !Set.of("MANUAL", "ACTUAL").contains(text(fixed, "lockKind"))
                    || "ACTUAL".equals(text(fixed, "lockKind")) != "IN_PROGRESS".equals(state))) {
                result.add(issue("FIXED_ASSIGNMENT_CONFLICT", id, null));
            }
            if ("PENDING".equals(state) && facts.history().containsKey(id)) {
                result.add(issue("FIXED_ASSIGNMENT_CONFLICT", id, null));
            }
            if (!Set.of("SELECTED", "NOT_SELECTED").contains(text(task, "selectionDecision"))
                    || !task.path("required").isBoolean() || facts.baseline().containsKey(id) && !selected(task)
                    || !selected(task) && task.path("required").asBoolean()) {
                result.add(issue("INVALID_TASK_SELECTION", id, null));
            }
            if (!selected(task)) continue;
            if (active(task) && !planned.containsKey(id)) result.add(issue("MISSING_BASELINE_ASSIGNMENT", id, null));
            if ("QUEUED".equals(state)) result.add(issue("POLICY_UNRESOLVED", id, null));
            if ("COMPLETED".equals(state) && actual(id, "END") == null) {
                result.add(issue("MISSING_COMPLETION_OBSERVATION", id, null));
            }
            if (Set.of("CANCELLED", "SKIPPED").contains(state)) {
                var event = facts.history().get(id);
                if (event == null || !event.hasNonNull("reason") || !event.hasNonNull("observedAtSec")) {
                    result.add(issue("MISSING_TERMINATION_OBSERVATION", id, null));
                } else if (event.hasNonNull("expectedEndSec")
                        || event.hasNonNull("actualStartSec") && !event.hasNonNull("actualEndSec")) {
                    result.add(issue("FIXED_ASSIGNMENT_CONFLICT", id, null));
                }
            }
        }
        if (!facts.tasks().keySet().containsAll(facts.fixed().keySet())
                || !facts.tasks().keySet().containsAll(facts.locks().keySet())
                || !facts.tasks().keySet().containsAll(facts.history().keySet())) {
            result.add(issue("FIXED_ASSIGNMENT_CONFLICT", null, null));
        }
        try {
            var assigned = remaining.stream().map(DynamicRouteProjection::assignment)
                    .collect(Collectors.toMap(Assignment::taskId, Function.identity()));
            verifyLocksAndHistory(facts, assigned, text(payload.path("baseline"), "baselineRunId"));
        } catch (Refusal failure) {
            result.add(issue("INVALID_EXECUTION_OR_LOCK_EVIDENCE", null, null));
        }
        for (var stop : remaining) checkBaselineSlot(stop, result);
        for (var entry : routes(remaining).entrySet()) checkBaselineRoute(entry.getKey(), entry.getValue(), result);
        for (var station : groups(remaining, Stop::checkpointId, Function.identity())) {
            var rows = station.assignments().stream().filter(stop -> stop.endSec() > facts.cutoff()
                    && stop.endSec() > stop.startSec()).map(DynamicRouteProjection::assignment).toList();
            var conflict = capacityConflict(facts, rows);
            if (conflict != null) result.add(new Issue("CAPACITY_EXCEEDED", null, null, conflict.checkpointId(),
                    conflict.startSec(), conflict.endSec()));
        }
        for (var edge : facts.precedence()) {
            String from = text(edge, "fromTaskId"), to = text(edge, "toTaskId");
            if (from.equals(to) || !task(from).path("visitId").equals(task(to).path("visitId"))
                    || !selected(task(from)) || !selected(task(to))) {
                result.add(issue("INVALID_HARD_PRECEDENCE_RELATION", to, from));
                continue;
            }
            if (Set.of("CANCELLED", "SKIPPED").contains(text(task(to), "status"))) continue;
            if (Set.of("CANCELLED", "SKIPPED").contains(text(task(from), "status"))) {
                result.add(issue("HARD_PRECEDENCE_BLOCKED", to, from));
                continue;
            }
            Integer left = time(planned.get(from), from, text(edge, "fromAnchor"));
            Integer right = time(planned.get(to), to, text(edge, "toAnchor"));
            if (left == null || right == null) result.add(issue("MISSING_HARD_ANCHOR", to, from));
            else if (right - left < number(edge, "minLagSec")
                    || edge.hasNonNull("maxLagSec") && right - left > number(edge, "maxLagSec")) {
                result.add(issue("HARD_PRECEDENCE_VIOLATION", to, from));
            }
        }
        return List.copyOf(result);
    }

    private void checkBaselineSlot(Stop stop, List<Issue> result) {
        String id = stop.taskId();
        var task = task(id);
        var visit = facts.visits().get(stop.visitId());
        var offer = facts.offerings().get(stop.offeringId());
        var fixed = facts.fixed().get(id);
        String state = text(task, "status");
        if ("IN_PROGRESS".equals(state)) {
            var event = facts.history().get(id);
            Integer start = actual(id, "START");
            if (fixed == null || start == null || event == null || !event.hasNonNull("attemptId")
                    || !event.hasNonNull("expectedEndSec") || !event.hasNonNull("offeringId")) {
                result.add(issue("MISSING_EXECUTION_OBSERVATION", id, null));
            } else if (!"ACTUAL".equals(stop.lockKind()) || !event.path("offeringId").equals(fixed.path("offeringId"))
                    || start != number(fixed, "startSec") || number(event, "expectedEndSec") != number(fixed, "endSec")
                    || number(fixed, "endSec") <= facts.cutoff() || event.hasNonNull("actualEndSec")) {
                result.add(issue("FIXED_ASSIGNMENT_CONFLICT", id, null));
            }
        }
        if (fixed != null && (!stop.offeringId().equals(text(fixed, "offeringId"))
                || stop.startSec() != number(fixed, "startSec") || stop.endSec() != number(fixed, "endSec"))) {
            result.add(issue("FIXED_ASSIGNMENT_CONFLICT", id, null));
        }
        var lock = facts.locks().get(id);
        if (("MANUAL".equals(stop.lockKind()) || lock != null) && (fixed == null || lock == null)) {
            result.add(issue("FIXED_ASSIGNMENT_CONFLICT", id, null));
        }
        if (lock != null && (!stop.offeringId().equals(text(lock, "offeringId"))
                || stop.startSec() != number(lock, "startSec") || stop.endSec() != number(lock, "endSec")
                || !text(payload.path("baseline"), "baselineRunId").equals(text(lock, "baselineRunId")))) {
            result.add(issue("FIXED_ASSIGNMENT_CONFLICT", id, null));
        }
        if (!"ACTUAL".equals(stop.lockKind()) && (stop.startSec() < facts.cutoff()
                || stop.endSec() - stop.startSec() != number(offer, "durationSec"))) {
            result.add(issue("ELAPSED_OR_INVALID_SLOT", id, null));
        }
        if (stop.startSec() >= stop.endSec() || stop.endSec() > facts.horizon()
                || !offer.path("examDefId").equals(task.path("examDefId"))
                || stop.startSec() < Math.max(number(visit, "releaseSec"), number(task, "earliestSec"))
                || stop.endSec() > Math.min(number(visit, "deadlineSec"), number(task, "latestEndSec"))) {
            result.add(issue("TASK_OR_VISIT_WINDOW", id, null));
        }
        if (stop.endSec() <= facts.cutoff() || !covers(facts.serviceWindows().getOrDefault(stop.offeringId(), List.of()),
                Math.max(facts.cutoff(), stop.startSec()), stop.endSec())) {
            result.add(issue("OFFERING_WINDOW", id, null));
        }
    }

    private void checkBaselineRoute(String visitId, List<Stop> route, List<Issue> result) {
        Anchor initial = departure(visitId, route);
        if (initial == null) {
            result.add(issue("MISSING_DEPARTURE_OBSERVATION", route.get(0).taskId(), null));
            return;
        }
        int end = initial.seconds();
        String location = initial.location(), previous = null;
        for (var stop : route) {
            if ("ACTUAL".equals(stop.lockKind())) {
                if (previous != null) result.add(issue("FIXED_ASSIGNMENT_CONFLICT", stop.taskId(), previous));
            } else {
                Integer move = travel(visitId, location, stop.locationId());
                if (move == null) result.add(issue("MISSING_TRAVEL_EDGE", stop.taskId(), previous));
                else if ((long) end + move > stop.startSec()) {
                    String code = end > stop.startSec() && previous != null ? "VISIT_OVERLAP" : "TRAVEL_TIME_VIOLATION";
                    result.add(issue(code, stop.taskId(), previous));
                }
                end = stop.endSec();
                location = stop.locationId();
            }
            previous = stop.taskId();
        }
    }

    private static Assignment assignment(Stop stop) {
        return new Assignment(stop.taskId(), stop.visitId(), stop.occurrenceNo(), null, stop.offeringId(),
                stop.checkpointId(), stop.startSec(), stop.endSec(), stop.orderNo(), stop.lockKind());
    }

    private Integer time(Stop slot, String id, String kind) {
        require(Set.of("START", "END").contains(kind), "DATA_INCOMPLETE");
        if (slot == null) return actual(id, kind);
        return "START".equals(kind) ? slot.startSec() : slot.endSec();
    }

    private static Issue issue(String code, String id, String related) {
        return new Issue(code, id, related, null, null, null);
    }
}
