package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.healthcheckassistant.v2.registration.DemandSource;
import com.healthcheckassistant.v2.registration.VisitRegistrationRequest.ExamRequirement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Preflight for source projection. The only enabled execution path is explicitly synthetic. */
public final class FormalSnapshotAssembler {
    private final Clock clock;
    private final FormalSchedulingSource source;
    private final DemandSource demandSource;
    private final OfflineSnapshotExporter exporter;

    public FormalSnapshotAssembler(Clock clock, FormalSchedulingSource source, DemandSource demandSource,
                                   OfflineSnapshotExporter exporter) {
        this.clock = Objects.requireNonNull(clock);
        this.source = Objects.requireNonNull(source);
        this.demandSource = Objects.requireNonNull(demandSource);
        this.exporter = Objects.requireNonNull(exporter);
    }

    public enum Mode { SYNTHETIC, FORMAL }

    public OfflineSnapshotExporter.Export assemble(String sessionId, Mode mode) {
        if (mode != Mode.SYNTHETIC) {
            throw reject("ACCESS_DENIED", "FORMAL_AUTHORIZATION_UNAVAILABLE", "$/payload/session");
        }
        var before = current(sessionId);
        var demands = validateSources(sessionId, before);
        OfflineSnapshotExporter.Export result;
        try {
            result = exporter.export(before.projection());
        } catch (SchedulerContractException ex) {
            if ("WINDOW_COVERAGE_INVALID".equals(ex.code())) {
                throw reject("DATA_INCOMPLETE", "CAPACITY_WINDOW_GAP", "$/payload/capacityWindows");
            }
            throw ex;
        }
        var after = source.current(sessionId).orElseThrow(() ->
                reject("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", "$/payload"));
        if (!before.equals(after)) {
            throw reject("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", "$/payload");
        }
        try {
            if (!demands.equals(validateSources(sessionId, after))) {
                throw reject("STALE_SNAPSHOT", "DEMAND_VERSION_CHANGED", "$/payload/visits");
            }
        } catch (SchedulerContractException ex) {
            if ("DEMAND_UNAPPROVED".equals(ex.code())) {
                throw reject("STALE_SNAPSHOT", "DEMAND_VERSION_CHANGED", "$/payload/visits");
            }
            throw ex;
        }
        return result;
    }

    private FormalSchedulingSource.View current(String sessionId) {
        return source.current(sessionId).orElseThrow(() ->
                reject("DATA_INCOMPLETE", "SOURCE_MISSING", "$/payload"));
    }

    private Map<String, DemandSource.Snapshot> validateSources(String sessionId, FormalSchedulingSource.View view) {
        requireEvidence(view.evidence(), "$/payload");
        var payload = view.projection().payload();
        if (!"SYNTHETIC".equals(text(payload, "dataClass"))) {
            throw reject("ACCESS_DENIED", "SYNTHETIC_SOURCE_REQUIRED", "$/payload/dataClass");
        }
        if (!Objects.equals(sessionId, text(payload.path("session"), "sessionId"))) {
            throw reject("ACCESS_DENIED", "SESSION_SCOPE_MISMATCH", "$/payload/session");
        }
        if (!view.rulesExpanded()) {
            throw reject("DATA_INCOMPLETE", "RULES_NOT_EXPANDED", "$/payload/constraints");
        }

        var ruleset = payload.path("ruleset");
        var exams = new HashMap<String, String>();
        payload.path("exams").forEach(exam -> exams.put(text(exam, "examDefId"), text(exam, "examCode")));
        var tasksByVisit = new HashMap<String, List<JsonNode>>();
        for (var task : payload.path("tasks")) {
            if (!Objects.equals(sessionId, text(task, "sessionId"))) {
                throw reject("ACCESS_DENIED", "SESSION_SCOPE_MISMATCH", "$/payload/tasks");
            }
            tasksByVisit.computeIfAbsent(text(task, "visitId"), ignored -> new ArrayList<>()).add(task);
        }
        var demands = new HashMap<String, DemandSource.Snapshot>();
        for (var visit : payload.path("visits")) {
            String visitId = text(visit, "visitId");
            var binding = view.subjects().get(visitId);
            if (binding == null || binding.patientId() == null || binding.patientId().isBlank()
                    || !Objects.equals(binding.subjectRef(), text(visit, "subjectRef"))
                    || !Objects.equals(binding.occurrenceNo(), text(visit, "occurrenceNo"))) {
                throw reject("ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH", "$/payload/visits");
            }
            if (!Objects.equals(sessionId, text(visit, "sessionId"))) {
                throw reject("ACCESS_DENIED", "SESSION_SCOPE_MISMATCH", "$/payload/visits");
            }
            var observation = visit.path("initialObservation");
            requireEvidence(view.observations().get(visitId), "$/payload/visits/initialObservation");
            if (observation.isMissingNode() || observation.isNull()) {
                throw reject("DATA_INCOMPLETE", "OBSERVATION_MISSING", "$/payload/visits/initialObservation");
            }
            if (!Objects.equals(view.observations().get(visitId).revision(),
                    text(observation.path("source"), "revision"))) {
                throw reject("STALE_SNAPSHOT", "OBSERVATION_VERSION_CHANGED", "$/payload/visits/initialObservation");
            }
            var demand = resolveDemand(sessionId, ruleset, visit.path("demandSource"), binding.patientId());
            matchOccurrences(demand.requirements(), tasksByVisit.getOrDefault(visitId, List.of()), exams);
            demands.put(visitId, demand);
        }
        return demands;
    }

    private DemandSource.Snapshot resolveDemand(String sessionId, JsonNode ruleset, JsonNode wire, String patientId) {
        String reference = text(wire, "reference");
        if (reference == null) {
            throw reject("DATA_INCOMPLETE", "DEMAND_SOURCE_MISSING", "$/payload/visits/demandSource");
        }
        var query = new DemandSource.Query(reference, sessionId, text(ruleset, "rulesetId"),
                text(ruleset, "versionCode"), patientId);
        var demand = demandSource.resolve(query).filter(DemandSource.Snapshot::confirmed).orElseThrow(() ->
                reject("DATA_INCOMPLETE", "DEMAND_UNAPPROVED", "$/payload/visits/demandSource"));
        if (!Objects.equals(query.patientId(), demand.patientId())
                || !Objects.equals(query.sessionId(), demand.sessionId())
                || !Objects.equals(query.rulesetId(), demand.rulesetId())
                || !Objects.equals(query.versionCode(), demand.versionCode())
                || !Objects.equals(query.reference(), demand.reference())) {
            throw reject("INPUT_INVALID", "DEMAND_SCOPE_MISMATCH", "$/payload/visits/demandSource");
        }
        if (!Objects.equals(text(wire, "revision"), demand.revision())
                || !Objects.equals(text(wire, "contentHash"), demand.contentHash())
                || !Objects.equals(text(ruleset, "rowVersion"), demand.rulesetRowVersion())) {
            throw reject("STALE_SNAPSHOT", "DEMAND_VERSION_CHANGED", "$/payload/visits/demandSource");
        }
        return demand;
    }

    private record Occurrence(String exam, String number, String variant, Boolean required) {}

    private static void matchOccurrences(List<ExamRequirement> requirements, List<JsonNode> tasks,
                                         Map<String, String> exams) {
        var expected = new HashSet<Occurrence>();
        var actual = new HashSet<Occurrence>();
        if (requirements == null || requirements.isEmpty()) {
            throw reject("DATA_INCOMPLETE", "DEMAND_OCCURRENCES_MISSING", "$/payload/visits/demandSource");
        }
        for (var row : requirements) {
            expected.add(new Occurrence(row.examCode(), row.occurrenceNo(), row.variantCode(), row.required()));
        }
        for (var task : tasks) {
            var required = task.path("required");
            actual.add(new Occurrence(exams.get(text(task, "examDefId")), text(task, "occurrenceNo"),
                    text(task, "variantCode"), required.isBoolean() ? required.booleanValue() : null));
        }
        if (expected.size() != requirements.size() || actual.size() != tasks.size() || !expected.equals(actual)) {
            throw reject("INPUT_INVALID", "TASK_DEMAND_MISMATCH", "$/payload/tasks");
        }
    }

    private void requireEvidence(FormalSchedulingSource.Evidence evidence, String path) {
        if (evidence == null || evidence.approval() == null || evidence.revision() == null
                || evidence.revision().isBlank() || evidence.validFrom() == null || evidence.expiresAt() == null) {
            throw reject("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", path);
        }
        var now = clock.instant();
        if (evidence.approval() == FormalSchedulingSource.Approval.REVOKED
                || now.isBefore(evidence.validFrom()) || !now.isBefore(evidence.expiresAt())) {
            throw reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE", path);
        }
        if (evidence.approval() == FormalSchedulingSource.Approval.UNAPPROVED) {
            throw reject("DATA_INCOMPLETE", "SOURCE_UNAPPROVED", path);
        }
        if (evidence.approval() != FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY) {
            throw reject("ACCESS_DENIED", "SYNTHETIC_EVIDENCE_REQUIRED", path);
        }
    }

    private static String text(JsonNode row, String field) {
        return row.path(field).textValue();
    }

    private static SchedulerContractException reject(String status, String code, String path) {
        return new SchedulerContractException(status, code, path);
    }
}
