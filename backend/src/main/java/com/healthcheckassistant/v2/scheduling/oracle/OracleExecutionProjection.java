package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerTimeBounds;
import com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Attempt;
import com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.ExecutionEvent;
import com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.ExecutionRead;

import java.math.BigInteger;
import java.util.ArrayList;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.refused;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.number;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.string;

/** A partial projection. A complete Stage 05 request still requires all eleven verified sources. */
public final class OracleExecutionProjection {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String session;
    private final OracleSchedulingReadRepository.Version version;
    private final SourceEvidence proof;
    private final String grantRevision;
    private final OffsetDateTime epoch;
    private final String timezone;
    private final Instant capture;
    private final int horizon;
    private final List<Task> tasks;
    private final Map<String, String> visits;
    private final ArrayNode history;
    private final ArrayNode fixed;
    private final OracleDemandSelectionReconciler.Result demand;
    private final OracleSchedulingReadRepository.Facts facts;

    private OracleExecutionProjection(String session, OracleSchedulingReadRepository.Version version,
            SourceEvidence proof, String grantRevision, OffsetDateTime epoch, String timezone, Instant capture, int horizon,
            List<Task> tasks, Map<String, String> visits, ArrayNode history, ArrayNode fixed,
            OracleDemandSelectionReconciler.Result demand, OracleSchedulingReadRepository.Facts facts) {
        this.session = session;
        this.version = version;
        this.proof = proof;
        this.grantRevision = grantRevision;
        this.epoch = epoch;
        this.timezone = timezone;
        this.capture = capture;
        this.horizon = horizon;
        this.tasks = tasks;
        this.visits = Map.copyOf(visits);
        this.history = history;
        this.fixed = fixed;
        this.demand = demand;
        this.facts = facts;
    }

    /** True only when the 06D-6B demand/selection gate reconciled this read. */
    public boolean demandsReconciled() { return demand != null; }

    /** The reconciled demand result bound to this read, or {@code null} for an ungated read. */
    OracleDemandSelectionReconciler.Result demand() { return demand; }

    /** The Facts of the same read-only transaction this projection was verified against. */
    OracleSchedulingReadRepository.Facts facts() { return facts; }

    /**
     * COMPLETED task ID to its verified actual [start, end] in session seconds: only tasks whose attempt, STARTED and
     * TASK_COMPLETED events and COMPLETED_AT were all corroborated by {@link #project}.
     */
    /**
     * SKIPPED task ID to its verified termination second: only tasks with no attempt whose termination evidence (state,
     * reason, source, time) was corroborated by {@link #project}.
     */
    Map<String, Integer> skippedTerminations() {
        var skipped = new HashSet<String>();
        for (var task : tasks) if ("SKIPPED".equals(task.status())) skipped.add(task.id());
        var result = new LinkedHashMap<String, Integer>();
        for (var row : history) {
            String id = row.path("taskId").textValue();
            if (skipped.contains(id) && row.path("attemptId").isNull() && row.path("actualStartSec").isNull()
                    && row.path("actualEndSec").isNull() && row.path("reason").isTextual() && row.path("observedAtSec").isInt()) {
                result.put(id, row.path("observedAtSec").intValue());
            }
        }
        return result;
    }

    Map<String, int[]> completedWindows() {
        var completed = new HashSet<String>();
        for (var task : tasks) if ("COMPLETED".equals(task.status())) completed.add(task.id());
        var result = new LinkedHashMap<String, int[]>();
        for (var row : history) {
            String id = row.path("taskId").textValue();
            if (completed.contains(id) && row.path("actualStartSec").isInt() && row.path("actualEndSec").isInt()
                    && row.path("reason").isNull()) {
                result.put(id, new int[]{row.path("actualStartSec").intValue(), row.path("actualEndSec").intValue()});
            }
        }
        return result;
    }

    /** Returns a copy of an existing synthetic draft, with execution observations and ACTUAL occupancies replaced. */
    public ObjectNode applyTo(ObjectNode draft) {
        var payload = draft.at("/payload");
        var facts = payload.path("facts");
        if (!"SYNTHETIC".equals(facts.path("dataClass").textValue())
                || !"SYNTHETIC_REFERENCE".equals(payload.at("/baseline/baselineKind").textValue())
                || !session.equals(facts.path("sessionId").textValue())
                || !session.equals(payload.at("/baseline/sessionId").textValue())) {
            throw refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        }
        var time = facts.path("time");
        if (!version.rulesetRowVersion().equals(facts.path("rulesetRevision").textValue())
                || !version.calendarRev().equals(facts.path("calendarRevision").textValue())
                || !capture.equals(timestamp(facts.path("capturedAt").textValue()).toInstant())
                || !epoch.toInstant().equals(timestamp(time.path("epochAt").textValue()).toInstant())
                || !timezone.equals(time.path("timezoneRegion").textValue()) || horizon != time.path("horizonSec").asInt(-1)) {
            throw refused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        }
        if (!grantRevision.equals(facts.at("/revisionVector/scope").textValue())) {
            throw refused("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        }
        checkDraftSource(facts);
        if (demand != null) checkDraftDemands(facts);
        verifyDraftVisits(facts.path("visits"));
        verifyTasks(facts.path("tasks"));

        var copy = draft.deepCopy();
        var target = (ObjectNode) copy.at("/payload/facts");
        if (!(target.path("observations") instanceof ObjectNode observations)
                || !observations.path("visits").isArray() || !target.path("fixedOccupancies").isArray()) {
            throw refused("DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING");
        }
        var projected = fixed.deepCopy();
        for (var row : target.path("fixedOccupancies")) {
            String lockKind = row.path("lockKind").textValue();
            if (!"ACTUAL".equals(lockKind) && !"MANUAL".equals(lockKind)) {
                throw refused("INPUT_INVALID", "FIXED_OCCUPANCY_INVALID");
            }
            var actual = findTask(fixed, row.path("taskId").textValue());
            if (actual == null) {
                if ("ACTUAL".equals(lockKind)) conflict();
                projected.add(row);
            } else if (!sameSlot(actual, row)) {
                conflict();
            }
        }
        observations.set("tasks", history.deepCopy());
        target.set("fixedOccupancies", projected);
        return copy;
    }

    private static boolean sameSlot(JsonNode left, JsonNode right) {
        return left.path("offeringId").equals(right.path("offeringId"))
                && left.path("startSec").equals(right.path("startSec"))
                && left.path("endSec").equals(right.path("endSec"));
    }

    private void checkDraftSource(JsonNode facts) {
        int matches = 0;
        boolean matched = false;
        for (var row : facts.path("sources")) {
            if (!"executions".equals(row.path("kind").textValue())) continue;
            matches++;
            matched = proof.proof().revision().equals(row.path("revision").textValue())
                    && proof.digest().equals(row.path("contentHash").textValue())
                    && proof.sourceRef().equals(row.path("sourceRef").textValue())
                    && proof.lifecycle().ref().equals(row.path("revocationRef").textValue())
                    && session.equals(row.path("sessionId").textValue())
                    && row.path("complete").asBoolean(false);
        }
        if (matches != 1 || !matched
                || !proof.proof().revision().equals(facts.at("/revisionVector/executions").textValue())
                || !proof.dependencies().get("demands").equals(facts.at("/revisionVector/demands").textValue())) {
            throw refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        }
    }

    /** The draft must carry exactly the reconciled demand revision, commitment and per-Task decisions. */
    private void checkDraftDemands(JsonNode facts) {
        int matches = 0;
        boolean matched = false;
        for (var row : facts.path("sources")) {
            if (!OracleDemandSelectionReconciler.KIND.equals(row.path("kind").textValue())) continue;
            matches++;
            matched = demand.demandRevision().equals(row.path("revision").textValue())
                    && demand.digest().equals(row.path("contentHash").textValue());
        }
        if (matches != 1 || !matched || !demand.demandRevision().equals(facts.at("/revisionVector/demands").textValue())) {
            throw refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        }
        var rows = facts.path("tasks");
        if (!rows.isArray() || rows.size() != demand.selection().size()) throw refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        for (var row : rows) {
            String decision = demand.selection().get(row.path("taskId").textValue());
            if (decision == null || !decision.equals(row.path("selectionDecision").textValue())) {
                throw refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
            }
        }
    }

    private void verifyDraftVisits(JsonNode rows) {
        var observed = new LinkedHashMap<String, String>();
        if (!rows.isArray() || rows.size() != visits.size()) throw refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        for (var row : rows) {
            String id = row.path("visitId").textValue();
            String alias = row.path("subjectRef").textValue();
            if (id == null || alias == null || observed.putIfAbsent(id, alias) != null) {
                throw refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            }
        }
        if (!visits.equals(observed)) throw refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
    }

    private void verifyTasks(JsonNode rows) {
        if (!rows.isArray() || rows.size() != tasks.size()) throw refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        for (var task : tasks) {
            var row = findTask(rows, task.id());
            if (row == null || !task.visit().equals(row.path("visitId").textValue())) {
                throw refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            }
            if (!task.exam().equals(row.path("examDefId").textValue())
                    || !task.occurrence().equals(row.path("occurrenceNo").asText())
                    || !task.status().equals(row.path("status").textValue())) {
                throw refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
            }
        }
    }

    private static JsonNode findTask(JsonNode rows, String id) {
        for (var row : rows) if (Objects.equals(id, row.path("taskId").textValue())) return row;
        return null;
    }

    static OracleExecutionProjection project(ExecutionRead read, OracleExecutionSnapshotService.ReadEvidence evidence,
                                              Instant capture, Instant checkedAt) {
        return project(read, evidence, capture, checkedAt, null);
    }

    static OracleExecutionProjection project(ExecutionRead read, OracleExecutionSnapshotService.ReadEvidence evidence,
                                              Instant capture, Instant checkedAt,
                                              OracleDemandSelectionReconciler.Result demand) {
        var base = read.base().facts().orElseThrow();
        var session = evidence.manifest().grant().scope().sessionId();
        var proof = evidence.manifest().sources().get("executions");
        var tasks = tasks(read);
        if (proof.coverage().memberCount() != tasks.size()) {
            throw refused("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        }
        if (!proof.digest().equals(digest(read, evidence.estimates(), evidence.terminations()))) {
            throw refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        }

        var epoch = timestamp(string(base.session(), "STARTS_AT"));
        var end = timestamp(string(base.session(), "ENDS_AT"));
        long span = SchedulerTimeBounds.seconds(epoch, end);
        if (span <= 0 || span > Integer.MAX_VALUE) missing("SESSION_WINDOW_MISSING");
        int horizon = (int) span;
        var timezone = string(base.session(), "TIMEZONE_REGION");
        if (blank(timezone)) missing("SESSION_WINDOW_MISSING");
        var visits = new LinkedHashMap<String, String>();
        for (var visit : base.rows().get(OracleSchedulingReadRepository.Relation.VISITS)) {
            visits.put(number(visit, "VISIT_ID"), string(visit, "SUBJECT_REF"));
        }
        var clock = new SessionTime(epoch, horizon, capture, checkedAt);
        var history = JSON.createArrayNode();
        var fixed = JSON.createArrayNode();
        var byTask = new LinkedHashMap<String, List<Attempt>>();
        for (var attempt : read.attempts()) {
            byTask.computeIfAbsent(attempt.taskId(), ignored -> new ArrayList<>()).add(attempt);
        }
        var activeVisits = new HashSet<String>();
        for (var task : tasks) {
            var attempts = byTask.getOrDefault(task.id(), List.of());
            if (demand != null) requireSelectedForExecution(task, attempts, demand);
            projectTask(task, attempts, read, evidence, clock, history, fixed, activeVisits);
        }
        return new OracleExecutionProjection(session, base.version(), proof, evidence.manifest().grant().revision(), epoch,
                timezone, capture, horizon, tasks, visits, history, fixed, demand, base);
    }

    private static void projectTask(Task task, List<Attempt> attempts, ExecutionRead read,
            OracleExecutionSnapshotService.ReadEvidence evidence, SessionTime clock, ArrayNode history,
            ArrayNode fixed, Set<String> activeVisits) {
        var attemptNumbers = new HashSet<String>();
        var current = attempts.stream().filter(row -> !"ABORTED".equals(row.status())).toList();
        if (current.size() > 1) conflict();
        for (var attempt : attempts) {
            if (!attemptNumbers.add(attempt.attemptNo())) conflict();
            if (!"LIVE".equals(attempt.sourceKind())) missing("EXECUTION_HISTORY_MISSING");
            verifyEventState(attempt, read.events());
            if ("ABORTED".equals(attempt.status())) abortedEnd(attempt, read.events(), clock);
        }
        var live = current.isEmpty() ? null : current.get(0);
        switch (task.status()) {
            case "PENDING" -> {
                if (live != null) conflict();
            }
            case "QUEUED" -> {
                expect(live, "QUEUED");
                if (live.startedAt() != null || live.endedAt() != null) conflict();
                corroborated(live, "QUEUED", live.queuedAt(), read.events(), clock);
                throw refused("POLICY_UNRESOLVED", "QUEUED_POLICY_UNRESOLVED");
            }
            case "IN_PROGRESS" -> {
                expect(live, "IN_PROGRESS");
                if (live.endedAt() != null || !activeVisits.add(task.visit())) conflict();
                int start = corroborated(live, "STARTED", live.startedAt(), read.events(), clock);
                var estimate = evidence.estimates().get(live.id());
                if (estimate == null || !live.id().equals(estimate.attemptId())
                        || !Objects.equals(live.offeringId(), estimate.offeringId())
                        || blank(estimate.sourceRef()) || blank(estimate.methodRef()) || estimate.validUntil() == null
                        || estimate.expectedEndAt() == null || estimate.observedAt() == null) {
                    missing("EXECUTION_ESTIMATE_MISSING");
                }
                int observed = clock.observed(estimate.observedAt());
                if (observed < start) missing("EXECUTION_ESTIMATE_MISSING");
                int expected = clock.offset(estimate.expectedEndAt());
                if (!clock.checkedAt().isBefore(estimate.validUntil())
                        || !clock.checkedAt().isBefore(timestamp(estimate.expectedEndAt()).toInstant())) {
                    throw refused("STALE_SNAPSHOT", "EXECUTION_ESTIMATE_INACTIVE");
                }
                // The complete Stage 05 validator rechecks this proof during transport.
                if (evidence.manifest().sources().get("executions").proof().expiresAt().isAfter(estimate.validUntil())) {
                    missing("EXECUTION_ESTIMATE_MISSING");
                }
                requireOffering(read, live);
                observation(history, task.id(), live, observed, start, null, expected, null);
                fixed.addObject().put("taskId", task.id()).put("offeringId", live.offeringId())
                        .put("startSec", start).put("endSec", expected).put("lockKind", "ACTUAL");
            }
            case "COMPLETED" -> {
                expect(live, "COMPLETED");
                int start = corroborated(live, "STARTED", live.startedAt(), read.events(), clock);
                int end = corroborated(live, "TASK_COMPLETED", live.endedAt(), read.events(), clock);
                if (start >= end) missing("EXECUTION_HISTORY_INVALID");
                if (task.completedAt() == null || clock.observed(task.completedAt()) != end) {
                    missing("EXECUTION_HISTORY_MISSING");
                }
                requireOffering(read, live);
                observation(history, task.id(), live, end, start, end, null, null);
            }
            case "CANCELLED", "SKIPPED" -> {
                if (live != null) conflict();
                var termination = evidence.terminations().get(task.id());
                if (termination == null || !task.status().equals(termination.state())
                        || blank(termination.reason()) || blank(termination.sourceRef()) || termination.occurredAt() == null) {
                    missing("EXECUTION_HISTORY_MISSING");
                }
                int observed = clock.observed(termination.occurredAt());
                var last = attempts.stream().max(Comparator.comparing(row -> new BigInteger(row.attemptNo()))).orElse(null);
                Integer start = last == null || last.startedAt() == null ? null : clock.observed(last.startedAt());
                Integer end = last == null ? null : clock.observed(last.endedAt());
                if (end != null && end > observed) conflict();
                observation(history, task.id(), last, observed, start, end, null, termination.reason());
            }
            default -> throw refused("INPUT_INVALID", "TASK_STATUS_INVALID");
        }
    }

    /** A NOT_SELECTED occurrence can never be queued, running or turned into an ACTUAL occupancy. */
    private static void requireSelectedForExecution(Task task, List<Attempt> attempts,
                                                    OracleDemandSelectionReconciler.Result demand) {
        String decision = demand.selection().get(task.id());
        if (decision == null) {
            throw OracleDemandSelectionReconciler.refused("DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
        }
        boolean active = attempts.stream().anyMatch(row -> !"ABORTED".equals(row.status()));
        if ("NOT_SELECTED".equals(decision)
                && (active || "IN_PROGRESS".equals(task.status()) || "QUEUED".equals(task.status()))) {
            conflict();
        }
    }

    private static void expect(Attempt attempt, String state) {
        if (attempt == null) missing("EXECUTION_HISTORY_MISSING");
        if (!state.equals(attempt.status())) conflict();
    }

    private static void verifyEventState(Attempt attempt, List<ExecutionEvent> events) {
        var allowed = switch (attempt.status() == null ? "" : attempt.status()) {
            case "QUEUED" -> Set.of("QUEUED");
            case "IN_PROGRESS" -> Set.of("QUEUED", "STARTED");
            case "COMPLETED" -> Set.of("QUEUED", "STARTED", "TASK_COMPLETED");
            case "ABORTED" -> Set.of("QUEUED", "STARTED", "ABORTED");
            default -> throw refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_INVALID");
        };
        for (var event : events) {
            if (attempt.id().equals(event.attemptId()) && "V2".equals(event.sourceKind())
                    && Set.of("QUEUED", "STARTED", "TASK_COMPLETED", "ABORTED").contains(event.type())
                    && !allowed.contains(event.type())) conflict();
        }
    }

    private static void abortedEnd(Attempt attempt, List<ExecutionEvent> events, SessionTime clock) {
        int end = corroborated(attempt, "ABORTED", attempt.endedAt(), events, clock);
        if (attempt.startedAt() != null && corroborated(attempt, "STARTED", attempt.startedAt(), events, clock) >= end) {
            missing("EXECUTION_HISTORY_INVALID");
        }
    }

    private static int corroborated(Attempt attempt, String kind, String occurred, List<ExecutionEvent> events,
                                    SessionTime clock) {
        var matching = events.stream().filter(event -> attempt.id().equals(event.attemptId())
                && kind.equals(event.type()) && "V2".equals(event.sourceKind())).toList();
        if (matching.size() > 1) conflict();
        if (occurred == null || matching.isEmpty()) missing("EXECUTION_HISTORY_MISSING");
        var event = matching.get(0);
        if (event.occurredAt() == null || event.recordedAt() == null || blank(event.payloadHash())
                || !timestamp(event.occurredAt()).toInstant().equals(timestamp(occurred).toInstant())) {
            missing("EXECUTION_HISTORY_MISSING");
        }
        var recorded = timestamp(event.recordedAt()).toInstant();
        var happened = timestamp(occurred).toInstant();
        if (recorded.isBefore(happened) || recorded.isAfter(clock.capture())) missing("EXECUTION_HISTORY_INVALID");
        return clock.observed(occurred);
    }

    private static void requireOffering(ExecutionRead read, Attempt attempt) {
        if (attempt.offeringId() == null || read.base().facts().orElseThrow().rows()
                .get(OracleSchedulingReadRepository.Relation.OFFERINGS).stream().noneMatch(row ->
                        attempt.offeringId().equals(number(row, "OFFERING_ID"))
                        && attempt.examId().equals(number(row, "EXAM_DEF_ID")))) {
            missing("EXECUTION_HISTORY_MISSING");
        }
    }

    private static void observation(ArrayNode rows, String task, Attempt attempt, int observed,
                                    Integer start, Integer end, Integer expected, String reason) {
        rows.addObject().put("taskId", task).put("attemptId", attempt == null ? null : attempt.id())
                .put("offeringId", attempt == null ? null : attempt.offeringId()).put("observedAtSec", observed)
                .put("actualStartSec", start).put("actualEndSec", end).put("expectedEndSec", expected).put("reason", reason);
    }

    static String digest(ExecutionRead read, Map<String, OracleExecutionSnapshotService.Estimate> estimates,
                         Map<String, OracleExecutionSnapshotService.Termination> terminations) {
        var facts = JSON.createObjectNode();
        facts.set("tasks", JSON.valueToTree(tasks(read)));
        facts.set("attempts", JSON.valueToTree(read.attempts().stream().sorted(Comparator.comparing(Attempt::id)).toList()));
        facts.set("events", JSON.valueToTree(read.events().stream().sorted(Comparator.comparing(ExecutionEvent::id)).toList()));
        var estimateRows = facts.putObject("estimates");
        estimates.forEach((key, estimate) -> estimateRows.putObject(key).put("attemptId", estimate.attemptId())
                .put("offeringId", estimate.offeringId()).put("observedAt", estimate.observedAt())
                .put("expectedEndAt", estimate.expectedEndAt()).put("validUntil",
                        estimate.validUntil() == null ? null : estimate.validUntil().toString())
                .put("sourceRef", estimate.sourceRef()).put("methodRef", estimate.methodRef()));
        facts.set("terminations", JSON.valueToTree(terminations));
        return SchedulerContractHashes.hash(facts);
    }

    private static List<Task> tasks(ExecutionRead read) {
        return read.base().facts().orElseThrow().rows().get(OracleSchedulingReadRepository.Relation.TASKS).stream()
                .map(row -> new Task(number(row, "TASK_ID"), number(row, "VISIT_ID"), number(row, "EXAM_DEF_ID"),
                        number(row, "OCCURRENCE_NO"), string(row, "STATUS"), string(row, "COMPLETED_AT"),
                        number(row, "ROW_VERSION")))
                .sorted(Comparator.comparing(Task::id)).toList();
    }

    private record Task(String id, String visit, String exam, String occurrence, String status, String completedAt,
                        String rowVersion) {}

    private record SessionTime(OffsetDateTime epoch, int horizon, Instant capture, Instant checkedAt) {
        int offset(String raw) {
            long value = SchedulerTimeBounds.seconds(epoch, timestamp(raw));
            if (value < 0 || value > horizon) missing("EXECUTION_HISTORY_INVALID");
            return (int) value;
        }

        int observed(String raw) {
            if (timestamp(raw).toInstant().isAfter(capture)) missing("EXECUTION_HISTORY_INVALID");
            return offset(raw);
        }
    }

    private static OffsetDateTime timestamp(String raw) {
        if (raw == null) missing("EXECUTION_HISTORY_MISSING");
        return SchedulerTimeBounds.timestamp(raw);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static void conflict() { throw refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT"); }

    private static void missing(String code) { throw refused("DATA_INCOMPLETE", code); }
}
