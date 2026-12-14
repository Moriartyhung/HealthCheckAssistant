
package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;

import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class IntegratedDemoFixture {
    /**
     * Bundled synthetic cohorts. Budgets are explicit ceilings: the solver wall time is passed to CP-SAT and the
     * Java subprocess budget adds a fixed transport margin. FEASIBLE is accepted only for multi-visit cohorts and
     * only after the independent Java hard-constraint verification.
     */
    enum Cohort {
        SINGLE("integrated-workflow", 1, 3, 3, 5),
        COHORT_10("integrated-cohort-10", 10, 3, 5, 5),
        SCALE_10("integrated-scale-010", 10, 5, 8, 5),
        SCALE_30("integrated-scale-030", 30, 5, 8, 10),
        SCALE_50("integrated-scale-050", 50, 5, 8, 20),
        // With the baseline warm start, 10 s replans gave the same verified result as 30 s on the reference machine.
        SCALE_100("integrated-scale-100", 100, 5, 8, 10);

        static final Duration TRANSPORT_MARGIN = Duration.ofSeconds(15);
        final String fixture;
        final int visits;
        final int minExams;
        final int maxExams;
        final int replanWallSec;

        Cohort(String fixture, int visits, int minExams, int maxExams, int replanWallSec) {
            this.fixture = fixture;
            this.visits = visits;
            this.minExams = minExams;
            this.maxExams = maxExams;
            this.replanWallSec = replanWallSec;
        }

        boolean multiVisit() { return this != SINGLE; }

        /** Operator choice of the demo size. 10 keeps the original ten-person fixture. */
        static Cohort forDemo(int visits) {
            return switch (visits) {
                case 1 -> SINGLE;
                case 10 -> COHORT_10;
                case 30 -> SCALE_30;
                case 50 -> SCALE_50;
                case 100 -> SCALE_100;
                default -> throw new IllegalArgumentException("Unsupported integrated demo cohort size");
            };
        }
    }

    static final String PATIENT_NAME = "受檢者";
    private static final List<String> EXAM_NAMES = List.of("抽血", "視力", "身高體重", "血壓", "心電圖", "影像檢查",
            "超音波", "聽力", "尿液", "骨密度");
    static final String STRATEGY = "MIN_MAKESPAN";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> SOURCES = List.of("baseline", "session", "ruleset", "calendar", "demands",
            "executions", "observations", "locks", "travel", "policy", "scope");

    record Station(String id, String name) {}
    record Exam(String id, String name) {}
    record ExamEntry(String taskId, String examId, String examName) {}
    record Slot(String taskId, String offeringId, int startSec, int endSec) {}
    /**
     * One completed occurrence on the session's simulated timeline (V2.1 F1): {@code startedSec} and
     * {@code completedSec} are the recorded simulated event times, never the plan's times and never clinical
     * measurements; {@code slot} stays the planned assignment the work was done under.
     */
    record Completion(Slot slot, int startedSec, int completedSec) {}

    record Visit(String id, String patientId, String name, List<ExamEntry> exams, List<ExamEntry> declined) {}

    final DemoScenarioCatalog.Scenario initial;
    final Cohort size;
    final boolean cohort;
    final int initialWallSec;
    final int selectedCount;
    private final JsonNode payload;
    final String sessionId;
    final OffsetDateTime epoch;
    final int horizon;
    final int replanWorkers;
    final List<Visit> visits;
    private final Map<String, Visit> byId = new LinkedHashMap<>();
    private final Map<String, Visit> byPatient = new LinkedHashMap<>();
    private final Map<String, Station> stations = new LinkedHashMap<>();
    private final Map<String, Exam> exams = new LinkedHashMap<>();

    IntegratedDemoFixture(boolean cohort) {
        this(cohort ? Cohort.COHORT_10 : Cohort.SINGLE);
    }

    IntegratedDemoFixture(Cohort size) {
        this(size, 1);
    }

    /** {@code initialWorkers} is the CP-SAT worker count of the initial comparison; replans keep one worker. */
    IntegratedDemoFixture(Cohort size, int initialWorkers) {
        this(size, initialWorkers, 1);
    }

    /** V2.3: {@code replanWorkers} CP-SAT workers per dynamic replan (1 for the V2.2 engine). */
    IntegratedDemoFixture(Cohort size, int initialWorkers, int replanWorkers) {
        this.size = size;
        this.replanWorkers = replanWorkers;
        this.cohort = size.multiVisit();
        initial = DemoScenarioCatalog.load(size.fixture, "三角色整合展示", "合成健檢場次",
                DemoScenarioCatalog.Limits.INTEGRATED).withSolverWorkers(initialWorkers);
        payload = initial.input().path("payload");
        sessionId = payload.at("/session/sessionId").asText();
        epoch = OffsetDateTime.parse(payload.at("/time/epochAt").asText());
        horizon = payload.at("/time/horizonSec").asInt();
        initialWallSec = payload.at("/run/solverLimits/wallTimeSec").asInt();
        if (initial.visits().size() != size.visits) {
            throw new IllegalStateException("Wrong integrated fixture cohort size");
        }
        if (cohort) {
            for (var row : payload.path("exams")) {
                int index = Integer.parseInt(row.path("examDefId").asText()) - 200;
                exams.put(row.path("examDefId").asText(), new Exam(String.format(Locale.ROOT, "E%03d", index + 1),
                        EXAM_NAMES.get(index)));
            }
            var lanes = new LinkedHashMap<String, Integer>();
            payload.path("offerings").forEach(row -> lanes.merge(row.path("examDefId").asText(), 1, Integer::sum));
            var lane = new LinkedHashMap<String, Integer>();
            for (var row : payload.path("offerings")) {
                String examDef = row.path("examDefId").asText();
                int number = lane.merge(examDef, 1, Integer::sum);
                String suffix = lanes.get(examDef) > 1 ? " " + (char) ('A' + number - 1) : "";
                String examName = exams.get(examDef).name();
                String stationName = "尿液".equals(examName) ? "尿檢站" : examName + "站";
                stations.put(row.path("checkpointId").asText(), new Station(
                        String.format(Locale.ROOT, "S%03d", stations.size() + 1),
                        stationName + suffix));
            }
        } else {
            stations.put("6", new Station("S001", "A 站"));
            stations.put("7", new Station("S002", "B 站"));
            exams.put("5", new Exam("E001", "抽血"));
            exams.put("6", new Exam("E002", "影像檢查"));
            exams.put("7", new Exam("E003", "心電圖"));
        }

        for (var row : payload.path("visits")) {
            String id = row.path("visitId").asText();
            String suffix = String.format(Locale.ROOT, "%03d", byId.size() + 1);
            var entries = new ArrayList<ExamEntry>();
            var declined = new ArrayList<ExamEntry>();
            for (var task : payload.path("tasks")) {
                if (!id.equals(task.path("visitId").asText())) continue;
                String taskId = task.path("taskId").asText();
                var exam = exam(taskId);
                (selected(task) ? entries : declined).add(new ExamEntry(taskId, exam.id(), exam.name()));
            }
            if (entries.size() < size.minExams || entries.size() > size.maxExams) {
                throw new IllegalStateException("Wrong number of exams in the integrated fixture");
            }
            var visit = new Visit(id, "P" + suffix, cohort ? PATIENT_NAME + " " + suffix : PATIENT_NAME,
                    List.copyOf(entries), List.copyOf(declined));
            byId.put(id, visit);
            byPatient.put(visit.patientId(), visit);
        }
        visits = List.copyOf(byId.values());
        selectedCount = visits.stream().mapToInt(visit -> visit.exams().size()).sum();
    }

    private static boolean selected(JsonNode task) {
        return "SELECTED".equals(task.path("selectionDecision").asText());
    }

    String timestamp(int seconds) { return epoch.plusSeconds(seconds).format(TIMESTAMP); }

    Station station(Slot slot) { return stations.get(offering(slot).path("checkpointId").asText()); }
    List<Station> stations() { return List.copyOf(stations.values()); }
    Exam exam(String taskId) { return exams.get(initial.tasks().get(taskId).path("examDefId").asText()); }
    Visit patient(String patientId) { return byPatient.get(patientId); }
    Visit owner(String taskId) {
        var task = initial.tasks().get(taskId);
        return task == null ? null : byId.get(task.path("visitId").asText());
    }

    boolean allowsStart(Slot slot, int at) {
        int duration = slot.endSec() - slot.startSec();
        for (var row : payload.path("candidates")) {
            if (slot.taskId().equals(row.path("taskId").asText())
                    && slot.offeringId().equals(row.path("offeringId").asText())
                    && at >= row.path("earliestSec").asInt()
                    && (long) at + duration <= row.path("latestEndSec").asInt()) return true;
        }
        return false;
    }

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

    /**
     * V2.1 F1: the replan cutoff is the latest recorded completion, so every observation the replan carries is at or
     * before it whatever order the completions arrived in (before F1 the cutoff was the last completion received).
     */
    static int replanAt(Map<String, Completion> completed) {
        return completed.values().stream().mapToInt(Completion::completedSec).max().orElseThrow();
    }

    /** V2.3: the replan time also follows the latest start of work in progress (a start is an observation). */
    static int replanAt(Map<String, Completion> completed, List<PlanStore.Start> started) {
        return Math.max(replanAt(completed), started.stream().mapToInt(PlanStore.Start::startedSec).max().orElse(0));
    }

    /**
     * V2.1 F1: the earliest simulated time {@code taskId}'s start (or end) may be recorded at so the fixture's hard
     * precedence rules (minimum lag from a completed predecessor) still hold on the recorded history. The fixture rules
     * are read, never changed; 0 when no completed predecessor constrains the task.
     */
    int precedenceFloor(String taskId, boolean start, Map<String, Completion> completions) {
        int floor = 0;
        for (var rule : payload.path("constraints")) {
            if (!taskId.equals(rule.path("toTaskId").asText())
                    || !(start ? "START" : "END").equals(rule.path("toAnchor").asText())) continue;
            var from = completions.get(rule.path("fromTaskId").asText());
            if (from == null) continue;
            int anchor = "START".equals(rule.path("fromAnchor").asText()) ? from.startedSec() : from.completedSec();
            floor = Math.max(floor, anchor + rule.path("minLagSec").asInt());
        }
        return floor;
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
        return prepare(baselineRun, baselineVersion, run, revision, baselineSlots, completed, last, List.of());
    }

    /**
     * V2.3: {@code started} work in progress enters the replan as IN_PROGRESS tasks with an ACTUAL fixed occupancy
     * from the recorded start to the expected end (start + planned duration, after the replan time), exactly the
     * dynamic contract's in-progress shape (scenario S02); V2.2 passes none.
     */
    byte[] prepare(String baselineRun, String baselineVersion, String run, long revision,
                   List<Slot> baselineSlots, Map<String, Completion> completed, Completion last,
                   List<PlanStore.Start> started) {
        int at = replanAt(completed, started);
        var open = new LinkedHashMap<String, PlanStore.Start>();
        started.forEach(start -> open.put(start.taskId(), start));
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
            boolean chosen = selected(task);
            // A declined optional exam stays visible to the dynamic contract as an unselected, never-started
            // occurrence: NOT_SELECTED tasks get no candidate, baseline slot or execution history.
            var target = tasks.addObject()
                    .put("status", chosen && completed.containsKey(id) ? "COMPLETED"
                            : chosen && open.containsKey(id) ? "IN_PROGRESS" : "PENDING")
                    .put("occurrenceNo", task.path("occurrenceNo").asInt())
                    .put("earliestSec", task.path("earliestStartSec").asInt())
                    .put("selectionDecision", chosen ? "SELECTED" : "NOT_SELECTED");
            copy(target, task, "taskId", "visitId", "examDefId", "variantCode", "required", "latestEndSec");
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
                    .put("observedAtSec", completion.completedSec()).put("actualStartSec", completion.startedSec())
                    .put("actualEndSec", completion.completedSec()).put("offeringId", slot.offeringId())
                    .putNull("expectedEndSec").putNull("reason");
        }
        var occupancies = facts.putArray("fixedOccupancies");
        for (var start : open.values()) {
            var slot = start.slot();
            int expected = Math.min(horizon, Math.max(start.startedSec() + slot.endSec() - slot.startSec(), at + 1));
            history.addObject().put("taskId", slot.taskId()).put("attemptId", "SYN-ATT-" + slot.taskId())
                    .put("observedAtSec", at).put("actualStartSec", start.startedSec()).putNull("actualEndSec")
                    .put("expectedEndSec", expected).put("offeringId", slot.offeringId()).putNull("reason");
            occupancies.addObject().put("taskId", slot.taskId()).put("offeringId", slot.offeringId())
                    .put("startSec", start.startedSec()).put("endSec", expected).put("lockKind", "ACTUAL");
        }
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
        execution.putObject("solverLimits").put("wallTimeSec", size.replanWallSec).put("numWorkers", replanWorkers)
                .put("randomSeed", 7);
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
