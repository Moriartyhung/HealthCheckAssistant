package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.*;
import static com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.check;

/** Adds source diagnostics before applying the existing Stage 05 fixed-assignment checks. */
final class OfflineExecutionEvidenceValidator {
    private OfflineExecutionEvidenceValidator() {}

    /** Returns the first execution estimate cutoff, or MAX_VALUE when none is active. */
    static int verify(JsonNode payload, int nowSec) {
        var facts = Facts.read(payload);
        verifyBaseline(facts);
        var attempts = new HashSet<String>();
        var activeVisits = new HashSet<String>();
        boolean queued = false;
        int earliestEstimateEndSec = Integer.MAX_VALUE;
        for (var entry : facts.tasks().entrySet()) {
            String taskId = entry.getKey();
            var task = entry.getValue();
            var state = text(task, "status");
            var observation = facts.history().get(taskId);
            var slot = facts.fixed().get(taskId);
            switch (state) {
                case "QUEUED" -> queued = true;
                case "IN_PROGRESS" -> {
                    int expectedEndSec = verifyActive(facts, task, observation, slot, nowSec);
                    earliestEstimateEndSec = Math.min(earliestEstimateEndSec, expectedEndSec);
                    conflict(attempts.add(text(observation, "attemptId")));
                    conflict(activeVisits.add(text(task, "visitId")));
                }
                case "COMPLETED" -> {
                    missing(observation != null && observation.path("actualEndSec").isIntegralNumber(),
                            "EXECUTION_HISTORY_MISSING", "executions");
                    conflict(slot == null);
                }
                case "PENDING" -> {
                    conflict(observation == null);
                    missing(!facts.locks().containsKey(taskId) || slot != null,
                            "FIXED_OCCUPANCY_MISSING", "locks");
                }
                case "CANCELLED", "SKIPPED" -> {
                    missing(observation != null && observation.path("reason").isTextual(),
                            "EXECUTION_HISTORY_MISSING", "executions");
                    conflict(slot == null && observation.path("expectedEndSec").isNull()
                            && (observation.path("actualStartSec").isNull()
                                || observation.path("actualEndSec").isIntegralNumber()));
                }
                default -> check(false, "INPUT_INVALID", "TASK_STATUS_INVALID", "executions");
            }
        }
        for (var constraint : facts.precedence()) {
            verifyAnchor(facts, constraint, "from");
            verifyAnchor(facts, constraint, "to");
        }
        verifyDepartureEvidence(facts, activeVisits);
        check(!queued, "POLICY_UNRESOLVED", "QUEUED_POLICY_UNRESOLVED", "policy");

        try {
            verifyHistory(facts);
        } catch (Refusal invalid) {
            if (!"CHECK_FAILED".equals(invalid.code())) throw invalid;
            missing(false, "EXECUTION_HISTORY_INVALID", "executions");
        }
        String runId = text(payload.path("baseline"), "baselineRunId");
        try {
            verifyFixedAssignments(facts, runId);
            verifyHistoricalLocks(facts, facts.fixed().keySet(), runId);
        } catch (Refusal invalid) {
            if (!"CHECK_FAILED".equals(invalid.code())) throw invalid;
            conflict(false);
        }
        for (var slot : facts.fixed().values()) {
            var offering = facts.offerings().get(text(slot, "offeringId"));
            missing(facts.capacities().containsKey(text(offering, "checkpointId")),
                    "CAPACITY_WINDOWS_MISSING", "calendar");
        }
        check(fixedCapacityConflict(payload) == null,
                "FIXED_ASSIGNMENT_CONFLICT", "FIXED_CAPACITY_CONFLICT", "calendar");

        for (var constraint : facts.precedence()) {
            var from = facts.tasks().get(text(constraint, "fromTaskId"));
            var to = facts.tasks().get(text(constraint, "toTaskId"));
            check(!terminal(from) || terminal(to),
                    "POLICY_UNRESOLVED", "TERMINAL_PRECEDENCE_UNRESOLVED", "policy");
        }
        return earliestEstimateEndSec;
    }

    private static void verifyBaseline(Facts facts) {
        var selected = new HashSet<String>();
        var occurrences = new HashSet<Occurrence>();
        for (var entry : facts.tasks().entrySet()) {
            var task = entry.getValue();
            String visit = text(task, "visitId");
            missing(facts.visits().containsKey(visit), "VISIT_EVIDENCE_MISSING", "session");
            int occurrence = number(task, "occurrenceNo");
            check(occurrence > 0 && occurrences.add(new Occurrence(visit, text(task, "examDefId"), occurrence)),
                    "INPUT_INVALID", "TASK_OCCURRENCE_INVALID", "demands");

            String decision = task.path("selectionDecision").textValue();
            boolean isSelected = "SELECTED".equals(decision);
            missing(task.path("required").isBoolean() && (isSelected
                            || ("NOT_SELECTED".equals(decision) && !task.path("required").booleanValue())),
                    "SELECTION_EVIDENCE_MISSING", "demands");
            if (isSelected) selected.add(entry.getKey());
        }
        missing(facts.baseline().keySet().equals(selected), "BASELINE_ASSIGNMENT_MISSING", "baseline");
        for (var entry : facts.baseline().entrySet()) {
            var slot = entry.getValue();
            var task = facts.tasks().get(entry.getKey());
            var offering = facts.offerings().get(text(slot, "offeringId"));
            int start = number(slot, "startSec");
            int end = number(slot, "endSec");
            check(offering != null && offering.path("examDefId").equals(task.path("examDefId"))
                            && start < end && end <= facts.horizon() && end - start == number(offering, "durationSec"),
                    "INPUT_INVALID", "BASELINE_ASSIGNMENT_INVALID", "baseline");
        }
    }

    private static int verifyActive(Facts facts, JsonNode task, JsonNode observation, JsonNode slot, int nowSec) {
        missing(observation != null && observation.path("attemptId").isTextual()
                        && observation.path("offeringId").isTextual()
                        && observation.path("actualStartSec").isIntegralNumber(),
                "EXECUTION_HISTORY_MISSING", "executions");
        missing(observation.path("expectedEndSec").isIntegralNumber(), "EXECUTION_ESTIMATE_MISSING", "executions");
        int expectedEndSec = number(observation, "expectedEndSec");
        check(expectedEndSec > Math.max(facts.cutoff(), nowSec),
                "STALE_SNAPSHOT", "EXECUTION_ESTIMATE_INACTIVE", "executions");
        missing(slot != null, "FIXED_OCCUPANCY_MISSING", "executions");
        conflict("SELECTED".equals(text(task, "selectionDecision")) && observation.path("actualEndSec").isNull());
        return expectedEndSec;
    }

    private static void verifyAnchor(Facts facts, JsonNode constraint, String side) {
        String taskId = text(constraint, side + "TaskId");
        var task = facts.tasks().get(taskId);
        missing(task != null, "PRECEDENCE_TASK_MISSING", "ruleset");
        if ("COMPLETED".equals(text(task, "status"))) {
            String anchor = text(constraint, side + "Anchor").toLowerCase(Locale.ROOT);
            String field = "start".equals(anchor) ? "actualStartSec" : "actualEndSec";
            missing(facts.history().get(taskId).path(field).isIntegralNumber(),
                    "EXECUTION_HISTORY_MISSING", "executions");
        }
    }

    private static void verifyDepartureEvidence(Facts facts, Set<String> activeVisits) {
        for (var task : facts.tasks().values()) {
            String status = text(task, "status");
            if (!"PENDING".equals(status) || !"SELECTED".equals(text(task, "selectionDecision"))) continue;
            String visit = text(task, "visitId");
            if (activeVisits.contains(visit)) continue;
            var departure = facts.departures().get(visit);
            missing(departure != null && departure.path("locationId").isTextual(),
                    "OBSERVATION_MISSING", "observations");
            int seen = number(departure, "observedAtSec");
            missing(seen <= facts.cutoff() && number(departure, "availableAtSec") >= seen,
                    "OBSERVATION_INVALID", "observations");
            for (var entry : facts.history().entrySet()) {
                var historicalTask = facts.tasks().get(entry.getKey());
                if (historicalTask != null && "COMPLETED".equals(text(historicalTask, "status"))
                        && visit.equals(text(historicalTask, "visitId"))) {
                    missing(number(entry.getValue(), "actualEndSec") <= seen,
                            "OBSERVATION_AFTER_COMPLETION_MISSING", "observations");
                }
            }
        }
    }

    private static boolean terminal(JsonNode task) {
        return Set.of("CANCELLED", "SKIPPED").contains(text(task, "status"));
    }

    private static void missing(boolean condition, String code, String kind) {
        check(condition, "DATA_INCOMPLETE", code, kind);
    }

    private static void conflict(boolean condition) {
        check(condition, "FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT", "executions");
    }
}
