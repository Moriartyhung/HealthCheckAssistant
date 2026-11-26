
package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class IntegratedDemoFixture {
    static final String PATIENT_NAME = "合成受檢者";
    static final String STRATEGY = "MIN_MAKESPAN";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> SOURCES = List.of("baseline", "session", "ruleset", "calendar", "demands",
            "executions", "observations", "locks", "travel", "policy", "scope");

    record Station(String id, String name) {}
    record Exam(String id, String name) {}
    record ExamEntry(String taskId, String examId, String examName) {}
    record Slot(String taskId, String offeringId, int startSec, int endSec) {}
    record Completion(Slot slot, int completedSec) {}

    record Visit(String id, String patientId, String name, List<ExamEntry> exams) {}

    final DemoScenarioCatalog.Scenario initial;
    final boolean cohort;
    private final JsonNode payload;
    final String sessionId;
    final OffsetDateTime epoch;
    final int horizon;
    final List<Visit> visits;
    private final Map<String, Visit> byId = new LinkedHashMap<>();
    private final Map<String, Visit> byPatient = new LinkedHashMap<>();
    private final Map<String, Station> stations = new LinkedHashMap<>();
    private final Map<String, Exam> exams = new LinkedHashMap<>();

    IntegratedDemoFixture(boolean cohort) {
        this.cohort = cohort;
        initial = DemoScenarioCatalog.load(cohort ? "integrated-cohort-10" : "integrated-workflow",
                "三角色整合展示", "合成健檢場次");
        payload = initial.input().path("payload");
        sessionId = payload.at("/session/sessionId").asText();
        epoch = OffsetDateTime.parse(payload.at("/time/epochAt").asText());
        horizon = payload.at("/time/horizonSec").asInt();
        if (initial.visits().size() != (cohort ? 10 : 1)) {
            throw new IllegalStateException("Wrong integrated fixture cohort size");
        }
        if (cohort) {
            String[] names = {"抽血", "視力", "身高體重", "血壓", "心電圖", "影像檢查", "超音波", "聽力"};
            for (int i = 0; i < names.length; i++) {
                String suffix = String.format(Locale.ROOT, "%03d", i + 1);
                stations.put(Integer.toString(300 + i), new Station("S" + suffix, "合成" + names[i] + "站"));
                exams.put(Integer.toString(200 + i), new Exam("E" + suffix, names[i]));
            }
        } else {
            stations.put("6", new Station("S001", "合成 A 站"));
            stations.put("7", new Station("S002", "合成 B 站"));
            exams.put("5", new Exam("E001", "抽血"));
            exams.put("6", new Exam("E002", "影像檢查"));
            exams.put("7", new Exam("E003", "心電圖"));
        }

        for (var row : payload.path("visits")) {
            String id = row.path("visitId").asText();
            String suffix = String.format(Locale.ROOT, "%03d", byId.size() + 1);
            var entries = new ArrayList<ExamEntry>();
            for (var task : payload.path("tasks")) {
                if (!id.equals(task.path("visitId").asText())) continue;
                String taskId = task.path("taskId").asText();
                var exam = exam(taskId);
                entries.add(new ExamEntry(taskId, exam.id(), exam.name()));
            }
            if ((!cohort && entries.size() != 3) || (cohort && (entries.size() < 3 || entries.size() > 5))) {
                throw new IllegalStateException("Wrong number of exams in the integrated fixture");
            }
            var visit = new Visit(id, "P" + suffix, cohort ? PATIENT_NAME + " " + suffix : PATIENT_NAME,
                    List.copyOf(entries));
            byId.put(id, visit);
            byPatient.put(visit.patientId(), visit);
        }
        visits = List.copyOf(byId.values());
    }

    String timestamp(int seconds) { return epoch.plusSeconds(seconds).format(TIMESTAMP); }

    Station station(Slot slot) { return stations.get(offering(slot).path("checkpointId").asText()); }
    List<Station> stations() { return List.copyOf(stations.values()); }
    Exam exam(String taskId) { return exams.get(initial.tasks().get(taskId).path("examDefId").asText()); }
    Visit patient(String patientId) { return byPatient.get(patientId); }
    Visit owner(String taskId) { return byId.get(initial.tasks().get(taskId).path("visitId").asText()); }

    private JsonNode offering(Slot slot) {
        for (var item : payload.path("offerings")) {
            if (slot.offeringId().equals(item.path("offeringId").asText())) return item;
        }
        throw new IllegalStateException("Verified demo assignment has an unknown offering");
    }

    private String location(String checkpoint) {
        for (var item : payload.path("stations")) {
            if (checkpoint.equals(item.path("checkpointId").asText())) return item.path("locationId").asText();
        }
        throw new IllegalStateException("Demo checkpoint has an unknown location");
    }

    boolean prerequisitesMet(String taskId, Map<String, Completion> completions) {
        for (var rule : payload.path("constraints")) {
            if (taskId.equals(rule.path("toTaskId").asText())
                    && !completions.containsKey(rule.path("fromTaskId").asText())) return false;
        }
        return true;
    }

    byte[] prepare(String baselineRun, String baselineVersion, String run, long revision,
                   List<Slot> baselineSlots, Map<String, Completion> completed, Completion last) {
        int at = last.completedSec();
        var time = JSON.createObjectNode().put("epochAt", timestamp(0))
                .put("timezoneRegion", "Asia/Taipei").put("horizonSec", horizon);
        var envelope = JSON.createObjectNode().put("contractVersion", DynamicReplanFlow.VERSION)
                .put("hashProfile", "JCS-SHA256").put("correlationId", run).put("snapshotId", run);
        var draft = envelope.putObject("payload").put("executionMode", "DYNAMIC_REPLAN").put("strategy", STRATEGY);
        var baseline = draft.putObject("baseline").put("baselineRunId", baselineRun)
                .put("baselineRevision", baselineVersion).put("baselineKind", "SYNTHETIC_REFERENCE")
                .put("sessionId", sessionId);
        baseline.set("time", time);
        baseline.set("assignments", JSON.valueToTree(baselineSlots));

        var facts = draft.putObject("facts").put("dataClass", "SYNTHETIC").put("sessionId", sessionId)
                .put("capturedAt", timestamp(at)).put("replanAtSec", at)
                .put("rulesetRevision", "1").put("calendarRevision", "1");
        facts.set("time", time);
        var factsVisits = facts.putArray("visits");
        for (var source : payload.path("visits")) {
            copy(factsVisits.addObject().put("deadlineSec", source.path("dueSec").asInt()), source,
                    "visitId", "subjectRef", "mobilityProfile", "releaseSec");
        }
        var tasks = facts.putArray("tasks");
        for (var task : payload.path("tasks")) {
            String id = task.path("taskId").asText();
            var target = tasks.addObject().put("status", completed.containsKey(id) ? "COMPLETED" : "PENDING")
                    .put("occurrenceNo", task.path("occurrenceNo").asInt())
                    .put("earliestSec", task.path("earliestStartSec").asInt());
            copy(target, task, "taskId", "visitId", "examDefId", "variantCode", "required", "selectionDecision",
                    "latestEndSec");
        }

        var observations = facts.putObject("observations");
        var observedVisits = observations.putArray("visits");
        var lastByVisit = new LinkedHashMap<String, Completion>();
        completed.values().forEach(event -> lastByVisit.put(owner(event.slot().taskId()).id(), event));
        for (var visit : visits) {
            var source = initial.visits().get(visit.id());
            var arrival = source.path("initialObservation");
            var previous = lastByVisit.get(visit.id());
            var observed = observedVisits.addObject().put("visitId", visit.id());
            if (previous == null) {
                int available = arrival.path("atSec").asInt();
                observed.put("observedAtSec", Math.min(available, at)).put("availableAtSec", available)
                        .put("locationId", arrival.path("locationId").asText());
            } else {
                observed.put("observedAtSec", previous.completedSec()).put("availableAtSec", previous.completedSec())
                        .put("locationId", location(offering(previous.slot()).path("checkpointId").asText()));
            }
        }
        var history = observations.putArray("tasks");
        for (var completion : completed.values()) {
            var slot = completion.slot();
            history.addObject().put("taskId", slot.taskId()).put("attemptId", "SYN-ATT-" + slot.taskId())
                    .put("observedAtSec", completion.completedSec()).put("actualStartSec", slot.startSec())
                    .put("actualEndSec", completion.completedSec()).put("offeringId", slot.offeringId())
                    .putNull("expectedEndSec").putNull("reason");
        }
        facts.putArray("fixedOccupancies");
        facts.putArray("locks");
        var offers = facts.putArray("offerings");
        for (var offer : payload.path("offerings")) {
            copy(offers.addObject().put("locationId", location(offer.path("checkpointId").asText())),
                    offer, "offeringId", "examDefId", "checkpointId", "durationSec", "resourceDemand");
        }
        project(facts, "capacityWindows", "capacityWindows", "checkpointId", "startSec", "endSec", "capacity");
        project(facts, "offerWindows", "effectiveOfferWindows", "offeringId", "startSec", "endSec");
        project(facts, "travelEdges", "travelEdges", "fromLocationId", "toLocationId", "mobilityProfile", "selectedSec");
        project(facts, "constraints", "constraints", "fromTaskId", "toTaskId", "fromAnchor", "toAnchor",
                "minLagSec", "maxLagSec");

        var versions = facts.putObject("revisionVector");
        for (String kind : SOURCES) {
            versions.put(kind, switch (kind) {
                case "baseline" -> baselineVersion;
                case "executions", "observations" -> Long.toString(revision);
                default -> "1";
            });
        }
        String factHash = SchedulerContractHashes.hash(facts);
        var sources = facts.putArray("sources");
        for (String kind : SOURCES) {
            sources.addObject().put("kind", kind).put("sourceRef", "SYN-" + kind)
                    .put("revision", versions.path(kind).asText()).put("contentHash", factHash)
                    .put("sessionId", sessionId).put("validFromSec", 0).put("validUntilSec", horizon + 1)
                    .put("complete", true).put("revocationRef", "SYN-ACTIVE-" + kind);
        }

        var execution = draft.putObject("run").put("runId", run).put("parentRunId", baselineRun);
        execution.putArray("capabilities").add("DYNAMIC_REPLAN");
        execution.putObject("solverLimits").put("wallTimeSec", 5).put("numWorkers", 1).put("randomSeed", 7);
        draft.putObject("objectivePolicy").put("acceptFeasible", cohort).putObject("visitDueSec");
        draft.putArray("effectiveOfferWindows");
        draft.putArray("candidates");
        return DynamicReplanFlow.prepare(SchedulerContractHashes.canonical(envelope));
    }

    DynamicReplanFlow.SnapshotEvidence evidence(byte[] prepared, int at) throws IOException {
        var request = JSON.readTree(prepared);
        return new DynamicReplanFlow.SnapshotEvidence(request.path("inputHash").asText(),
                SchedulerContractHashes.hash(request.at("/payload/facts/revisionVector")), at, true);
    }

    private void project(ObjectNode target, String name, String input, String... keys) {
        var output = target.putArray(name);
        payload.path(input).forEach(row -> copy(output.addObject(), row, keys));
    }

    private static void copy(ObjectNode target, JsonNode source, String... keys) {
        for (String key : keys) target.set(key, source.get(key));
    }
}
