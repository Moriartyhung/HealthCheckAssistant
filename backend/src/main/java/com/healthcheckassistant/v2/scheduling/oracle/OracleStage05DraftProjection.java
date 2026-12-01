package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerTimeBounds;
import com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Facts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.CAPACITY_WINDOWS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.EVENTS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.OFFERINGS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.OFFERING_WINDOWS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.STATIONS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.TASKS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.TRAVEL;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.VISITS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.number;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.string;

/**
 * Stage 06D-6C: maps the Oracle rows of one read-only transaction into the existing Stage 05
 * {@code hc-scheduler-dynamic/0.1} draft. Extracted from the 06D-1 test projection; the wire and Solver contract
 * are unchanged.
 *
 * <p>Only sections that the Oracle rows determine are written here: time, identifiers and the session, ruleset and
 * calendar revisions, visits, tasks (with the reconciled 06D-6A selection), location observations, offerings,
 * capacity windows, ALLOW-minus-BLOCK offer windows and travel edges carrying one approved value. Everything with
 * no Oracle source or no approved policy (the envelope template, rule expansion, departure availability, baseline
 * assignments, visit due times) must come through an explicitly trusted {@link Supplement}. Nothing is defaulted:
 * a missing supplement, an ambiguous row or an unapproved choice is refused. The template must be
 * {@code SYNTHETIC} with a {@code SYNTHETIC_REFERENCE} baseline; formal Solver and publication stay out of scope.</p>
 */
public final class OracleStage05DraftProjection {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String PATH = "projection";

    /** Per-occurrence rule expansion. Unapproved in production; a test policy may supply it. */
    @FunctionalInterface
    public interface RuleExpansion {
        ArrayNode constraints(Facts facts, ArrayNode tasks);
    }

    /** Departure availability for an observed location. {@code null} means the policy is unresolved. */
    @FunctionalInterface
    public interface AvailabilityPolicy {
        Integer availableAtSec(String visitId, int observedAtSec);
    }

    /**
     * Trusted inputs with no Oracle source. {@code template} is a complete Stage 05 dynamic envelope whose other
     * sections (run, strategy, policies, locks, sources, baseline metadata) are owned by that authority.
     */
    /**
     * How a travel edge with MIN_SEC &lt; MAX_SEC becomes the single {@code selectedSec} of the Stage 05 wire. Only
     * {@link #NONE} exists for formal use: a range stays {@code POLICY_UNRESOLVED}. {@link #SYNTHETIC_MAX} is the
     * SYNTHETIC_TEST_ONLY policy C2 (take the maximum of the approved range) and is honoured only for a SYNTHETIC draft.
     */
    public enum TravelSelection { NONE, SYNTHETIC_MAX }

    /**
     * Where the window of an ended task comes from when Oracle has none. {@link #REQUIRED} keeps the original rule
     * (every task needs EARLIEST_START_AT and LATEST_END_AT). {@link #SYNTHETIC_VERIFIED_HISTORY} lets a COMPLETED task
     * whose Execution history was verified by the gated read use its actual [start, end] as the window the Stage 05
     * contract requires; SYNTHETIC_TEST_ONLY, only on the execution path, never for PENDING, QUEUED, IN_PROGRESS,
     * CANCELLED or SKIPPED tasks, and never when Oracle supplies a window.
     */
    public enum EndedTaskWindow { REQUIRED, SYNTHETIC_VERIFIED_HISTORY }

    /**
     * Where the window of a SKIPPED task comes from when Oracle has none. {@link #REQUIRED} keeps the original rule.
     * {@link #SYNTHETIC_VERIFIED_TERMINATION} (SYNTHETIC_TEST_ONLY, approved 2026-12-01 15:14) lets a SKIPPED task that
     * was never attempted and whose termination evidence was verified by the gated read use the zero-length range
     * [occurredAt, occurredAt] the Stage 05 contract requires. It is a termination point, not an allowed exam window;
     * the task stays SKIPPED (never COMPLETED) and never becomes a candidate. CANCELLED is not covered.
     */
    public enum TerminatedTaskWindow { REQUIRED, SYNTHETIC_VERIFIED_TERMINATION }

    public record Supplement(ObjectNode template, RuleExpansion rules, AvailabilityPolicy availability,
                             ArrayNode baselineAssignments, Map<String, Integer> visitDueSec,
                             TravelSelection travelSelection, EndedTaskWindow endedTaskWindow,
                             TerminatedTaskWindow terminatedTaskWindow) {
        public Supplement {
            template = template == null ? null : template.deepCopy();
            baselineAssignments = baselineAssignments == null ? null : baselineAssignments.deepCopy();
            visitDueSec = visitDueSec == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(visitDueSec));
            travelSelection = travelSelection == null ? TravelSelection.NONE : travelSelection;
            endedTaskWindow = endedTaskWindow == null ? EndedTaskWindow.REQUIRED : endedTaskWindow;
            terminatedTaskWindow = terminatedTaskWindow == null ? TerminatedTaskWindow.REQUIRED : terminatedTaskWindow;
        }

        /** 06D-2 B (first round): travel and completed-task policies only; SKIPPED tasks still need an Oracle window. */
        public Supplement(ObjectNode template, RuleExpansion rules, AvailabilityPolicy availability,
                          ArrayNode baselineAssignments, Map<String, Integer> visitDueSec,
                          TravelSelection travelSelection, EndedTaskWindow endedTaskWindow) {
            this(template, rules, availability, baselineAssignments, visitDueSec, travelSelection, endedTaskWindow,
                    TerminatedTaskWindow.REQUIRED);
        }

        /** The original five-part supplement: no synthetic travel selection, every task needs an Oracle window. */
        public Supplement(ObjectNode template, RuleExpansion rules, AvailabilityPolicy availability,
                          ArrayNode baselineAssignments, Map<String, Integer> visitDueSec) {
            this(template, rules, availability, baselineAssignments, visitDueSec, TravelSelection.NONE,
                    EndedTaskWindow.REQUIRED, TerminatedTaskWindow.REQUIRED);
        }

        @Override public String toString() { return "Stage05DraftSupplement[redacted]"; }
    }

    private OracleStage05DraftProjection() {}

    /**
     * Projects Facts and the reconciled demand into a draft. Execution history and ACTUAL occupancies are not
     * produced; {@link #project(OracleExecutionProjection, Supplement)} applies verified execution evidence.
     */
    public static ObjectNode project(Facts facts, OracleDemandSelectionReconciler.Result demand, Supplement supplement) {
        return project(facts, demand, supplement, Map.of(), Map.of());
    }

    /**
     * {@code verifiedEnded}: COMPLETED task ID to its verified actual [start, end]; {@code verifiedSkipped}: never-attempted
     * SKIPPED task ID to its verified termination second. Both come from the gated execution read only.
     */
    private static ObjectNode project(Facts facts, OracleDemandSelectionReconciler.Result demand, Supplement supplement,
                                      Map<String, int[]> verifiedEnded, Map<String, Integer> verifiedSkipped) {
        Objects.requireNonNull(facts);
        check(demand != null, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
        check(supplement != null && supplement.template() != null, "DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING");
        check(supplement.rules() != null, "POLICY_UNRESOLVED", "RULE_EXPANSION_UNRESOLVED");
        check(supplement.availability() != null, "POLICY_UNRESOLVED", "DEPARTURE_POLICY_UNRESOLVED");
        check(supplement.baselineAssignments() != null && supplement.visitDueSec() != null,
                "DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING");

        var request = supplement.template().deepCopy();
        check(request.path("payload") instanceof ObjectNode && request.at("/payload/baseline") instanceof ObjectNode
                        && request.at("/payload/facts") instanceof ObjectNode
                        && request.at("/payload/objectivePolicy") instanceof ObjectNode
                        && request.at("/payload/facts/revisionVector") instanceof ObjectNode
                        && request.at("/payload/facts/sources").isArray(),
                "DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING");
        var payload = (ObjectNode) request.path("payload");
        var baseline = (ObjectNode) payload.path("baseline");
        var target = (ObjectNode) payload.path("facts");
        check("SYNTHETIC".equals(target.path("dataClass").textValue())
                        && "SYNTHETIC_REFERENCE".equals(baseline.path("baselineKind").textValue()),
                "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");

        var header = facts.session();
        String sessionId = number(header, "SESSION_ID");
        check(sessionId != null, "DATA_INCOMPLETE", "SOURCE_VERSION_MISSING");
        var clock = new Clock(string(header, "STARTS_AT"), string(header, "ENDS_AT"));
        String timezone = string(header, "TIMEZONE_REGION");
        check(timezone != null && !timezone.isBlank(), "DATA_INCOMPLETE", "SESSION_WINDOW_MISSING");

        var time = JSON.createObjectNode().put("epochAt", clock.epochText()).put("timezoneRegion", timezone)
                .put("horizonSec", clock.horizon());
        target.set("time", time);
        baseline.set("time", time);
        target.put("sessionId", sessionId).put("rulesetRevision", facts.version().rulesetRowVersion())
                .put("calendarRevision", facts.version().calendarRev());
        baseline.put("sessionId", sessionId);
        var revisions = (ObjectNode) target.path("revisionVector");
        revisions.put("session", facts.version().sessionRowVersion()).put("ruleset", facts.version().rulesetRowVersion())
                .put("calendar", facts.version().calendarRev());
        for (var source : target.path("sources")) {
            String revision = revisions.path(source.path("kind").textValue()).textValue();
            check(source instanceof ObjectNode && revision != null, "DATA_INCOMPLETE", "SOURCE_VERSION_MISSING");
            ((ObjectNode) source).put("sessionId", sessionId).put("revision", revision);
        }

        var visitIds = new ArrayList<String>();
        var visits = target.putArray("visits");
        for (var visit : rows(facts, VISITS)) {
            String id = number(visit, "VISIT_ID");
            String subject = string(visit, "SUBJECT_REF");
            check(id != null && subject != null && !subject.isBlank() && !visitIds.contains(id),
                    "ACCESS_DENIED", "VISIT_SCOPE_MISMATCH");
            visitIds.add(id);
            visits.addObject().put("visitId", id).put("subjectRef", subject)
                    .put("mobilityProfile", required(string(visit, "MOBILITY_PROFILE"), "VISIT_EVIDENCE_MISSING"))
                    .put("releaseSec", clock.offset(visit.get("RELEASE_AT"), "VISIT_EVIDENCE_MISSING"))
                    .put("deadlineSec", clock.offset(visit.get("DUE_AT"), "VISIT_EVIDENCE_MISSING"));
        }
        check(!visitIds.isEmpty(), "DATA_INCOMPLETE", "SCOPED_VISITS_MISSING");

        var observations = target.putObject("observations");
        var observedVisits = observations.putArray("visits");
        for (String visitId : visitIds) {
            var located = rows(facts, EVENTS).stream().filter(event -> visitId.equals(number(event, "VISIT_ID"))
                    && "LOCATION_OBSERVED".equals(string(event, "EVENT_TYPE"))).toList();
            check(!located.isEmpty(), "DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_MISSING");
            // Choosing among several location observations is an unapproved policy.
            check(located.size() == 1, "POLICY_UNRESOLVED", "OBSERVATION_POLICY_UNRESOLVED");
            var event = located.get(0);
            int observed = clock.offset(event.get("OCCURRED_AT"), "OBSERVATION_EVIDENCE_MISSING");
            Integer available = supplement.availability().availableAtSec(visitId, observed);
            check(available != null, "POLICY_UNRESOLVED", "DEPARTURE_POLICY_UNRESOLVED");
            check(available >= observed && available <= clock.horizon(), "INPUT_INVALID", "TIME_WINDOW_INVALID");
            observedVisits.addObject().put("visitId", visitId).put("observedAtSec", observed)
                    .put("availableAtSec", available.intValue())
                    .put("locationId", required(number(event, "LOCATION_ID"), "OBSERVATION_EVIDENCE_MISSING"));
        }
        observations.putArray("tasks");

        var tasks = target.putArray("tasks");
        var seen = new HashSet<String>();
        boolean historyWindows = supplement.endedTaskWindow() == EndedTaskWindow.SYNTHETIC_VERIFIED_HISTORY;
        boolean terminationWindows = supplement.terminatedTaskWindow() == TerminatedTaskWindow.SYNTHETIC_VERIFIED_TERMINATION;
        for (var task : rows(facts, TASKS)) {
            String taskId = number(task, "TASK_ID");
            String flag = string(task, "REQUIRED");
            check(taskId != null && seen.add(taskId) && visitIds.contains(number(task, "VISIT_ID")),
                    "ACCESS_DENIED", "VISIT_SCOPE_MISMATCH");
            check("Y".equals(flag) || "N".equals(flag), "INPUT_INVALID", "TASK_REQUIRED_INVALID");
            String decision = demand.selection().get(taskId);
            if (decision == null) {
                throw OracleDemandSelectionReconciler.refused("DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
            }
            String status = required(string(task, "STATUS"), "TASK_EVIDENCE_MISSING");
            int earliest;
            int latest;
            int[] actual = verifiedEnded.get(taskId);
            Integer terminated = verifiedSkipped.get(taskId);
            boolean noOracleWindow = task.get("EARLIEST_START_AT") == null && task.get("LATEST_END_AT") == null;
            if (terminationWindows && "SKIPPED".equals(status) && terminated != null && noOracleWindow) {
                // SYNTHETIC_TEST_ONLY: a termination point, not an allowed window; the task stays SKIPPED.
                check(terminated >= 0 && terminated <= clock.horizon(), "DATA_INCOMPLETE", "EXECUTION_HISTORY_INVALID");
                earliest = terminated;
                latest = terminated;
            } else if (historyWindows && "COMPLETED".equals(status) && actual != null
                    && task.get("EARLIEST_START_AT") == null && task.get("LATEST_END_AT") == null) {
                // SYNTHETIC_TEST_ONLY: the verified actual interval of a completed task; it schedules nothing.
                check(actual[0] >= 0 && actual[0] < actual[1] && actual[1] <= clock.horizon(),
                        "DATA_INCOMPLETE", "EXECUTION_HISTORY_INVALID");
                earliest = actual[0];
                latest = actual[1];
            } else {
                earliest = clock.offset(task.get("EARLIEST_START_AT"), "TASK_EVIDENCE_MISSING");
                latest = clock.offset(task.get("LATEST_END_AT"), "TASK_EVIDENCE_MISSING");
            }
            tasks.addObject().put("taskId", taskId).put("visitId", number(task, "VISIT_ID"))
                    .put("examDefId", required(number(task, "EXAM_DEF_ID"), "TASK_EVIDENCE_MISSING"))
                    .put("occurrenceNo", integer(task, "OCCURRENCE_NO", "TASK_EVIDENCE_MISSING"))
                    .put("status", status)
                    .put("variantCode", required(string(task, "VARIANT_CODE"), "TASK_EVIDENCE_MISSING"))
                    .put("required", "Y".equals(flag)).put("selectionDecision", decision)
                    .put("earliestSec", earliest)
                    .put("latestEndSec", latest);
        }
        check(!seen.isEmpty(), "DATA_INCOMPLETE", "SCOPED_TASKS_MISSING");
        if (!seen.equals(demand.selection().keySet())) {
            throw OracleDemandSelectionReconciler.refused("INPUT_INVALID", "TASK_DEMAND_MISMATCH");
        }

        var locations = new HashMap<String, String>();
        for (var station : rows(facts, STATIONS)) {
            check(locations.putIfAbsent(number(station, "CHECKPOINT_ID"), number(station, "LOCATION_ID")) == null,
                    "INPUT_INVALID", "OFFERING_INPUT_INVALID");
        }
        var offerings = target.putArray("offerings");
        var offeringIds = new HashSet<String>();
        for (var offer : rows(facts, OFFERINGS)) {
            String checkpoint = number(offer, "CHECKPOINT_ID");
            String id = required(number(offer, "OFFERING_ID"), "OFFERING_INPUT_MISSING");
            check(offeringIds.add(id), "INPUT_INVALID", "OFFERING_INPUT_INVALID");
            offerings.addObject().put("offeringId", id)
                    .put("examDefId", required(number(offer, "EXAM_DEF_ID"), "OFFERING_INPUT_MISSING"))
                    .put("checkpointId", required(checkpoint, "OFFERING_INPUT_MISSING"))
                    .put("locationId", required(locations.get(checkpoint), "OFFERING_INPUT_MISSING"))
                    .put("durationSec", integer(offer, "DURATION_SEC", "OFFERING_INPUT_MISSING"))
                    .put("resourceDemand", integer(offer, "RESOURCE_DEMAND", "OFFERING_INPUT_MISSING"));
        }

        var capacities = target.putArray("capacityWindows");
        for (var window : rows(facts, CAPACITY_WINDOWS)) {
            int start = clock.offset(window.get("OPENS_AT"), "CAPACITY_WINDOWS_MISSING");
            int end = clock.offset(window.get("CLOSES_AT"), "CAPACITY_WINDOWS_MISSING");
            check(start < end, "INPUT_INVALID", "TIME_WINDOW_INVALID");
            capacities.addObject().put("checkpointId", required(number(window, "CHECKPOINT_ID"), "CAPACITY_WINDOWS_MISSING"))
                    .put("startSec", start).put("endSec", end)
                    .put("capacity", integer(window, "CAPACITY", "CAPACITY_WINDOWS_MISSING"));
        }
        check(!capacities.isEmpty(), "DATA_INCOMPLETE", "CAPACITY_WINDOWS_MISSING");

        target.set("offerWindows", offerWindows(facts, clock, offeringIds));

        var travel = target.putArray("travelEdges");
        for (var edge : rows(facts, TRAVEL)) {
            int min = integer(edge, "MIN_SEC", "TRAVEL_EDGES_MISSING");
            int max = integer(edge, "MAX_SEC", "TRAVEL_EDGES_MISSING");
            check(min >= 0 && min <= max, "INPUT_INVALID", "TRAVEL_EDGE_INVALID");
            // Selecting a value within a range is a policy. Formally unresolved; only the SYNTHETIC_TEST_ONLY C2 policy
            // (maximum of the approved range) may select, and only for this SYNTHETIC draft (checked above).
            check(min == max || supplement.travelSelection() == TravelSelection.SYNTHETIC_MAX,
                    "POLICY_UNRESOLVED", "TRAVEL_SELECTION_UNRESOLVED");
            travel.addObject().put("fromLocationId", required(number(edge, "FROM_LOCATION_ID"), "TRAVEL_EDGES_MISSING"))
                    .put("toLocationId", required(number(edge, "TO_LOCATION_ID"), "TRAVEL_EDGES_MISSING"))
                    .put("mobilityProfile", required(string(edge, "MOBILITY_PROFILE"), "TRAVEL_EDGES_MISSING"))
                    .put("selectedSec", max);
        }
        check(!travel.isEmpty(), "DATA_INCOMPLETE", "TRAVEL_EDGES_MISSING");

        var constraints = supplement.rules().constraints(facts, tasks.deepCopy());
        check(constraints != null, "POLICY_UNRESOLVED", "RULE_EXPANSION_UNRESOLVED");
        var selected = new HashSet<String>();
        demand.selection().forEach((task, decision) -> { if ("SELECTED".equals(decision)) selected.add(task); });
        for (var constraint : constraints) {
            check(selected.contains(constraint.path("fromTaskId").textValue())
                            && selected.contains(constraint.path("toTaskId").textValue()),
                    "INPUT_INVALID", "CONSTRAINT_ON_UNSELECTED_TASK");
        }
        target.set("constraints", constraints.deepCopy());

        baseline.set("assignments", supplement.baselineAssignments().deepCopy());
        var due = ((ObjectNode) payload.path("objectivePolicy")).putObject("visitDueSec");
        supplement.visitDueSec().forEach((visit, second) -> {
            check(visitIds.contains(visit) && second != null && second >= 0 && second <= clock.horizon(),
                    "INPUT_INVALID", "TIME_WINDOW_INVALID");
            due.put(visit, second.intValue());
        });

        requireSelectedOccupancy(target, demand);
        return request;
    }

    /**
     * Projects from an evidence-gated 06D-6B execution read: the same transaction's Facts and the demand result it
     * reconciled, then applies its verified execution history and ACTUAL occupancies. An ungated read is refused.
     */
    public static ObjectNode project(OracleExecutionProjection execution, Supplement supplement) {
        Objects.requireNonNull(execution);
        check(execution.demandsReconciled() && execution.facts() != null,
                "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
        var demand = execution.demand();
        var projected = execution.applyTo(project(execution.facts(), demand, supplement, execution.completedWindows(),
                execution.skippedTerminations()));
        requireSelectedOccupancy((ObjectNode) projected.at("/payload/facts"), demand);
        return projected;
    }

    /** Runs the existing Stage 05 preparation (derived windows, candidates, hashes and envelope validation). */
    public static byte[] prepare(ObjectNode draft) {
        try {
            return DynamicReplanFlow.prepare(JSON.writeValueAsBytes(draft));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** No fixed occupancy (ACTUAL or MANUAL) may refer to a NOT_SELECTED or unknown task. */
    private static void requireSelectedOccupancy(ObjectNode facts, OracleDemandSelectionReconciler.Result demand) {
        for (String section : List.of("fixedOccupancies", "locks")) {
            for (var row : facts.path(section)) {
                String task = row.path("taskId").textValue();
                if (task != null && !"SELECTED".equals(demand.selection().get(task))) {
                    throw new SchedulerContractException("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT", PATH);
                }
            }
        }
    }

    /** ALLOW windows minus contained BLOCK windows, per offering, in ALLOW order; half-open intervals. */
    private static ArrayNode offerWindows(Facts facts, Clock clock, Set<String> offeringIds) {
        record Window(String offering, int start, int end) {}
        var allows = new ArrayList<Window>();
        var blocks = new ArrayList<Window>();
        for (var row : rows(facts, OFFERING_WINDOWS)) {
            String offering = required(number(row, "OFFERING_ID"), "OFFERING_INPUT_MISSING");
            check(offeringIds.contains(offering), "INPUT_INVALID", "OFFER_WINDOW_INVALID");
            var window = new Window(offering, clock.offset(row.get("OPENS_AT"), "OFFERING_INPUT_MISSING"),
                    clock.offset(row.get("CLOSES_AT"), "OFFERING_INPUT_MISSING"));
            check(window.start() < window.end(), "INPUT_INVALID", "OFFER_WINDOW_INVALID");
            switch (String.valueOf(string(row, "WINDOW_KIND"))) {
                case "ALLOW" -> allows.add(window);
                case "BLOCK" -> blocks.add(window);
                default -> check(false, "INPUT_INVALID", "OFFER_WINDOW_INVALID");
            }
        }
        check(!allows.isEmpty(), "DATA_INCOMPLETE", "OFFERING_INPUT_MISSING");
        for (int i = 0; i < allows.size(); i++) {
            for (int j = i + 1; j < allows.size(); j++) {
                var a = allows.get(i);
                var b = allows.get(j);
                check(!a.offering().equals(b.offering()) || a.end() <= b.start() || b.end() <= a.start(),
                        "INPUT_INVALID", "OFFER_WINDOW_INVALID");
            }
        }
        var owned = new HashMap<Window, List<Window>>();
        for (var block : blocks) {
            var hosts = allows.stream().filter(allow -> allow.offering().equals(block.offering())
                    && allow.start() <= block.start() && block.end() <= allow.end()).toList();
            check(hosts.size() == 1, "INPUT_INVALID", "OFFER_WINDOW_INVALID");
            owned.computeIfAbsent(hosts.get(0), key -> new ArrayList<>()).add(block);
        }
        var service = JSON.createArrayNode();
        for (var allow : allows) {
            var cuts = new ArrayList<>(owned.getOrDefault(allow, List.of()));
            cuts.sort((x, y) -> Integer.compare(x.start(), y.start()));
            int cursor = allow.start();
            for (var block : cuts) {
                check(block.start() >= cursor, "INPUT_INVALID", "OFFER_WINDOW_INVALID");
                if (block.start() > cursor) {
                    service.addObject().put("offeringId", allow.offering()).put("startSec", cursor).put("endSec", block.start());
                }
                cursor = block.end();
            }
            if (cursor < allow.end()) {
                service.addObject().put("offeringId", allow.offering()).put("startSec", cursor).put("endSec", allow.end());
            }
        }
        return service;
    }

    private static List<Map<String, Object>> rows(Facts facts, OracleSchedulingReadRepository.Relation relation) {
        return facts.rows().getOrDefault(relation, List.of());
    }

    private static <T> T required(T value, String code) {
        check(value != null, "DATA_INCOMPLETE", code);
        return value;
    }

    private static int integer(Map<String, Object> row, String key, String code) {
        String value = number(row, key);
        check(value != null, "DATA_INCOMPLETE", code);
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException overflow) {
            throw new SchedulerContractException("INPUT_INVALID", "INTEGER_RANGE_INVALID", PATH);
        }
    }

    private static void check(boolean valid, String status, String code) {
        if (!valid) throw new SchedulerContractException(status, code, PATH);
    }

    /** Exact whole-second offsets from the session start; sub-second or out-of-horizon values are refused. */
    private static final class Clock {
        private final String epochText;
        private final OffsetDateTime epoch;
        private final int horizon;

        Clock(String starts, String ends) {
            check(starts != null && ends != null, "DATA_INCOMPLETE", "SESSION_WINDOW_MISSING");
            epochText = starts;
            epoch = SchedulerTimeBounds.timestamp(starts);
            long span = SchedulerTimeBounds.seconds(epoch, SchedulerTimeBounds.timestamp(ends));
            check(span > 0 && span <= Integer.MAX_VALUE, "DATA_INCOMPLETE", "SESSION_WINDOW_MISSING");
            horizon = (int) span;
        }

        String epochText() { return epochText; }
        int horizon() { return horizon; }

        int offset(Object raw, String missingCode) {
            check(raw instanceof String, "DATA_INCOMPLETE", missingCode);
            long value = SchedulerTimeBounds.seconds(epoch, SchedulerTimeBounds.timestamp((String) raw));
            check(value >= 0 && value <= horizon, "INPUT_INVALID", "TIME_WINDOW_INVALID");
            return (int) value;
        }
    }
}
