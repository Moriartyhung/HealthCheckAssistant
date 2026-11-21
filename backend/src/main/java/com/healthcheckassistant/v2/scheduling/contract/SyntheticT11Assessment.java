package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.require;

/** Applicability and evidence only. Dynamic T11 weighting still requires policy approval. */
public final class SyntheticT11Assessment {
    private static final Set<String> EXAMS = Set.of("BLOOD_DRAW", "ABDOMINAL_US", "PET", "CORONARY_CT");
    private static final ObjectMapper JSON = new ObjectMapper();

    public enum EventType { FOOD_INTAKE, MEAL_PICKUP }

    public record Event(String visitId, EventType type, int atSec, String sourceRef) {
        public Event {
            require(visitId != null && !visitId.isBlank() && type != null && atSec >= 0 && sourceRef != null
                    && sourceRef.matches("SYN-[A-Za-z0-9_-]{1,124}"), "INPUT_INVALID");
        }
    }

    /** Companion facts supplied by the trusted synthetic catalog, never by a solver or presentation. */
    public record Evidence(String snapshotHash, String rulesetRevision, String observationRevision,
                           Map<String, String> examCodes, List<Event> events) {
        public Evidence {
            examCodes = Map.copyOf(examCodes);
            events = List.copyOf(events);
        }
    }

    public record Finding(String visitId, String taskId, int occurrenceNo, String applicability, String evidence,
                          Integer foodIntakeAtSec, String strength, String dynamicScoring) {}

    private SyntheticT11Assessment() {}

    static String rulesetDigest(Map<String, String> codes) {
        var projection = JSON.createObjectNode().put("profile", "synthetic-t11-exams/0.1");
        projection.set("examCodes", JSON.valueToTree(codes));
        return SchedulerContractHashes.hash(projection);
    }

    static String observationDigest(JsonNode observations, List<Event> events) {
        var projection = JSON.createObjectNode().put("profile", "synthetic-t11-observations/0.1");
        projection.set("observations", observations);
        projection.set("foodEvents", JSON.valueToTree(events));
        return SchedulerContractHashes.hash(projection);
    }

    static Finding evaluate(DynamicRouteAnalysis.Stop stop, String examCode, String variant, List<Event> events) {
        boolean applies = EXAMS.contains(examCode) || "MRI".equals(examCode) && "ABDOMEN".equals(variant);
        if (!applies) return new Finding(stop.visitId(), stop.taskId(), stop.occurrenceNo(),
                "NOT_APPLICABLE", "NOT_REQUIRED", null, "SOFT", "NOT_APPLICABLE");
        var intake = events.stream().filter(event -> event.type() == EventType.FOOD_INTAKE).toList();
        String evidence = switch (intake.size()) {
            case 0 -> events.stream().anyMatch(event -> event.type() == EventType.MEAL_PICKUP)
                    ? "PICKUP_WITHOUT_INTAKE" : "NO_FOOD_INTAKE_EVIDENCE";
            case 1 -> "FOOD_INTAKE_OBSERVED";
            default -> "MULTIPLE_FOOD_INTAKE_EVENTS";
        };
        return new Finding(stop.visitId(), stop.taskId(), stop.occurrenceNo(), "APPLICABLE", evidence,
                intake.size() == 1 ? intake.get(0).atSec() : null, "SOFT", "POLICY_UNRESOLVED");
    }
}
