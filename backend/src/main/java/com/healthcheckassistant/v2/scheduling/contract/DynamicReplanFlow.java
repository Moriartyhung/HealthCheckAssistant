package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.*;

/**
 * Offline synthetic flow. The caller supplies the pinned fixture hash and a fresh trusted
 * version/time observation before and after the existing byte transport.
 */
public final class DynamicReplanFlow {
    public static final String VERSION = "hc-scheduler-dynamic/0.1";
    private static final String PROFILE = "JCS-SHA256";
    private static final String FACTS_PROFILE = "hc-scheduler-dynamic-facts/0.1";
    static final String NOT_PUBLISHED = "NOT_PUBLISHED";
    /** Explicit synthetic dynamic ceilings, shared with scheduler-offline/dynamic_contract.py. */
    static final int MAX_BYTES = 2_000_000;
    static final int MAX_VISITS = 100;
    static final int MAX_TASKS = 800;
    static final int MAX_CANDIDATES = 2_000;
    static final int MAX_WALL_TIME_SEC = 30;
    /** V2.2 replans use one CP-SAT worker; the V2.3 engine may use up to eight (a run parameter, not a fact). */
    static final int MAX_WORKERS = 8;
    static final Set<String> REVISIONS = Set.of("baseline", "session", "ruleset", "calendar", "demands",
            "executions", "observations", "locks", "travel", "policy", "scope");
    private static final Set<String> PREFLIGHT_CODES = Set.of("DATA_INCOMPLETE", "STALE_SNAPSHOT",
            "POLICY_UNRESOLVED", "FIXED_ASSIGNMENT_CONFLICT", "ACCESS_DENIED", "INPUT_INVALID",
            "UNSUPPORTED_CAPABILITY", "NO_REMAINING_TASKS");
    private static final Set<String> STRATEGIES = Set.of("MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN",
            "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS");

    public record SnapshotEvidence(String inputHash, String revisionHash, int currentSec, boolean authorized) {}
    public record Assignment(String taskId, String visitId, int occurrenceNo, String candidateId, String offeringId,
                             String checkpointId, int startSec, int endSec, int orderNo, String lockKind) {}
    public record CapacityConflict(String checkpointId, int startSec, int endSec) {}
    public record Result(String outcome, String solverStatus, String javaValidation, String publicationStatus,
                         String baselineRunId, String baselineRevision, String candidateRunId,
                         String terminationReason, List<Assignment> assignments, CapacityConflict capacityConflict) {
        public Result { assignments = List.copyOf(assignments); }
    }

    private static final List<String> BINDINGS = List.of(
            "contractVersion", "hashProfile", "correlationId", "snapshotId", "snapshotHash", "inputHash");
    private final SolverAdapter adapter;

    public DynamicReplanFlow(SolverAdapter adapter) {
        this.adapter = Objects.requireNonNull(adapter);
    }

    /** Recheck a pinned synthetic snapshot for a read-only analysis. */
    static JsonNode readVerifiedSnapshot(byte[] raw, SnapshotEvidence live) {
        require(raw != null && raw.length <= MAX_BYTES, "INPUT_INVALID");
        try {
            JsonNode request = StrictSchedulerJsonReader.parse(raw);
            verifyCurrent(request, validateEnvelope(request), live);
            return request;
        } catch (SchedulerContractException | java.time.DateTimeException | ArithmeticException invalid) {
            throw new Refusal("INPUT_INVALID");
        }
    }

    /**
     * Fill derived windows, candidates and content hashes for a synthetic draft.
     * The caller must separately authorize and pin its output before use.
     */
    public static byte[] prepare(byte[] rawDraft) {
        require(rawDraft != null && rawDraft.length <= MAX_BYTES, "INPUT_INVALID");
        var draft = StrictSchedulerJsonReader.parse(rawDraft);
        require(draft.isObject() && draft.path("payload").isObject()
                && draft.at("/payload/baseline").isObject() && draft.at("/payload/facts").isObject(),
                "INPUT_INVALID");
        var envelope = (ObjectNode) draft;
        var payload = (ObjectNode) envelope.path("payload");
        var baseline = (ObjectNode) payload.path("baseline");
        var facts = payload.path("facts");
        require("SYNTHETIC".equals(text(facts, "dataClass"))
                && "SYNTHETIC_REFERENCE".equals(text(baseline, "baselineKind")), "ACCESS_DENIED");
        deriveCandidates(payload);
        baseline.put("baselineResultHash", SchedulerContractHashes.hash(baseline.path("assignments")));
        envelope.put("snapshotHash", snapshotHash(baseline, facts));
        envelope.put("inputHash", SchedulerContractHashes.inputHash(envelope));
        validateEnvelope(envelope);
        byte[] prepared = SchedulerContractHashes.canonical(envelope);
        require(prepared.length <= MAX_BYTES, "INPUT_INVALID");
        return prepared;
    }

    public Result solve(byte[] raw, Supplier<SnapshotEvidence> source, Duration transportBudget) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(transportBudget);
        JsonNode request;
        byte[] frozen;
        int capturedSec;
        try {
            require(raw != null && raw.length <= MAX_BYTES, "INPUT_INVALID");
            frozen = raw.clone();
            request = StrictSchedulerJsonReader.parse(frozen);
            capturedSec = validateEnvelope(request);
            verifyCurrent(request, capturedSec, source.get());
        } catch (Refusal refused) {
            return rejected(refused.code(), "NOT_RUN", "NOT_RUN");
        } catch (SchedulerContractException | java.time.DateTimeException | ArithmeticException invalid) {
            return rejected("INPUT_INVALID", "NOT_RUN", "NOT_RUN");
        }

        byte[] reply;
        try {
            reply = adapter.solve(frozen.clone(), transportBudget);
        } catch (TimeoutException timeout) {
            return rejected("SOLVER_TIMEOUT", null, "NOT_RUN");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return rejected("SOLVER_ERROR", null, "NOT_RUN");
        } catch (IOException | SolverAdapter.Unavailable unavailable) {
            return rejected("SOLVER_ERROR", null, "NOT_RUN");
        }

        try {
            verifyCurrent(request, capturedSec, source.get());
        } catch (Refusal refused) {
            return rejected(refused.code(), null, "NOT_RUN");
        }
        try {
            require(reply != null && reply.length <= MAX_BYTES, "CHECK_FAILED");
            return accept(request, StrictSchedulerJsonReader.parse(reply));
        } catch (Refusal | SchedulerContractException invalid) {
            return rejected("CHECK_FAILED", null, "FAILED");
        }
    }

    static int validateEnvelope(JsonNode request) {
        exact(request, "contractVersion hashProfile correlationId snapshotId snapshotHash inputHash payload");
        require(VERSION.equals(text(request, "contractVersion")) && PROFILE.equals(text(request, "hashProfile")),
                "UNSUPPORTED_CONTRACT");
        JsonNode payload = request.path("payload");
        exact(payload, "executionMode baseline facts effectiveOfferWindows candidates run strategy objectivePolicy");
        require("DYNAMIC_REPLAN".equals(text(payload, "executionMode")), "UNSUPPORTED_CAPABILITY");
        JsonNode baseline = payload.path("baseline");
        JsonNode facts = payload.path("facts");
        exact(baseline, "baselineRunId baselineRevision baselineResultHash baselineKind sessionId time assignments");
        exact(facts, "dataClass capturedAt time replanAtSec sessionId rulesetRevision calendarRevision visits tasks "
                + "observations fixedOccupancies locks offerings capacityWindows offerWindows travelEdges constraints "
                + "revisionVector sources");
        require(facts.path("visits").isArray() && facts.path("visits").size() <= MAX_VISITS
                && facts.path("tasks").isArray() && facts.path("tasks").size() <= MAX_TASKS
                && payload.path("candidates").isArray() && payload.path("candidates").size() <= MAX_CANDIDATES,
                "INPUT_INVALID");
        require("SYNTHETIC".equals(text(facts, "dataClass"))
                && "SYNTHETIC_REFERENCE".equals(text(baseline, "baselineKind")), "ACCESS_DENIED");
        require(facts.path("sessionId").equals(baseline.path("sessionId"))
                && facts.path("time").equals(baseline.path("time")), "INPUT_INVALID");
        require(snapshotHash(baseline, facts).equals(text(request, "snapshotHash"))
                && SchedulerContractHashes.inputHash(request).equals(text(request, "inputHash"))
                && SchedulerContractHashes.hash(baseline.path("assignments")).equals(text(baseline, "baselineResultHash")),
                "INPUT_INVALID");
        var run = payload.path("run");
        exact(run, "runId parentRunId capabilities solverLimits");
        require(!text(run, "runId").equals(text(baseline, "baselineRunId"))
                && run.path("parentRunId").equals(baseline.path("baselineRunId")), "INPUT_INVALID");
        require(run.path("capabilities").isArray() && run.path("capabilities").size() == 1
                && "DYNAMIC_REPLAN".equals(run.path("capabilities").path(0).textValue()), "UNSUPPORTED_CAPABILITY");
        var limits = run.path("solverLimits");
        exact(limits, "wallTimeSec numWorkers randomSeed");
        require(number(limits, "wallTimeSec") >= 1 && number(limits, "wallTimeSec") <= MAX_WALL_TIME_SEC
                && number(limits, "numWorkers") >= 1 && number(limits, "numWorkers") <= MAX_WORKERS, "INPUT_INVALID");
        number(limits, "randomSeed");
        var time = facts.path("time");
        exact(time, "epochAt timezoneRegion horizonSec");
        var epoch = OffsetDateTime.parse(text(time, "epochAt"));
        var captured = OffsetDateTime.parse(text(facts, "capturedAt"));
        var zone = ZoneId.of(text(time, "timezoneRegion"));
        require(epoch.atZoneSameInstant(zone).getOffset().equals(epoch.getOffset())
                && captured.atZoneSameInstant(zone).getOffset().equals(captured.getOffset()), "INPUT_INVALID");
        var elapsed = Duration.between(epoch.toInstant(), captured.toInstant());
        int capture = Math.toIntExact(elapsed.getSeconds());
        int horizon = number(time, "horizonSec");
        require(horizon > 0 && horizon <= 14_400 && elapsed.getNano() == 0
                && number(facts, "replanAtSec") <= capture && capture <= horizon, "INPUT_INVALID");
        validatePolicy(payload, facts, horizon);
        return capture;
    }

    private static void validatePolicy(JsonNode payload, JsonNode facts, int horizon) {
        String strategy = text(payload, "strategy");
        require(STRATEGIES.contains(strategy), "UNSUPPORTED_CAPABILITY");
        var policy = payload.path("objectivePolicy");
        exact(policy, "visitDueSec acceptFeasible");
        require(policy.path("acceptFeasible").isBoolean() && policy.path("visitDueSec").isObject(),
                "INPUT_INVALID");
        var due = policy.path("visitDueSec");
        var visits = index(facts, "visits", "visitId");
        due.fieldNames().forEachRemaining(visit -> require(visits.containsKey(visit)
                && number(due, visit) <= horizon, "INPUT_INVALID"));
        if ("MIN_TOTAL_TARDINESS".equals(strategy)) {
            for (var task : array(facts, "tasks")) {
                if ("SELECTED".equals(text(task, "selectionDecision"))
                        && Set.of("PENDING", "IN_PROGRESS").contains(text(task, "status"))) {
                    require(due.has(text(task, "visitId")), "DATA_INCOMPLETE");
                }
            }
        }
    }

    private static String snapshotHash(JsonNode baseline, JsonNode facts) {
        var projection = JsonNodeFactory.instance.objectNode().put("snapshotProfile", FACTS_PROFILE);
        projection.set("baseline", baseline);
        projection.set("facts", facts);
        return SchedulerContractHashes.hash(projection);
    }

    static void verifyCurrent(JsonNode request, int capturedSec, SnapshotEvidence live) {
        require(live != null && live.authorized(), "ACCESS_DENIED");
        var facts = request.at("/payload/facts");
        var baseline = request.at("/payload/baseline");
        var revisions = facts.path("revisionVector");
        exact(revisions, String.join(" ", REVISIONS));
        require(live.inputHash() != null && live.inputHash().equals(text(request, "inputHash"))
                && Objects.equals(live.revisionHash(), SchedulerContractHashes.hash(revisions))
                && live.currentSec() >= capturedSec
                && revisions.path("baseline").equals(baseline.path("baselineRevision"))
                && revisions.path("calendar").equals(facts.path("calendarRevision"))
                && revisions.path("ruleset").equals(facts.path("rulesetRevision")), "STALE_SNAPSHOT");
        var sources = index(facts, "sources", "kind");
        require(sources.keySet().equals(REVISIONS), "DATA_INCOMPLETE");
        for (var entry : sources.entrySet()) {
            var row = entry.getValue();
            exact(row, "kind sourceRef revision contentHash sessionId validFromSec validUntilSec complete revocationRef");
            require(row.path("sessionId").equals(facts.path("sessionId")), "ACCESS_DENIED");
            require(row.path("complete").isBoolean() && row.path("complete").booleanValue(), "DATA_INCOMPLETE");
            text(row, "sourceRef");
            text(row, "revocationRef");
            require(text(row, "contentHash").matches("[0-9a-f]{64}"), "DATA_INCOMPLETE");
            require(revisions.path(entry.getKey()).equals(row.path("revision"))
                    && number(row, "validFromSec") <= capturedSec
                    && live.currentSec() < number(row, "validUntilSec"), "STALE_SNAPSHOT");
        }
        for (var lock : array(facts, "locks")) {
            require(revisions.path("locks").equals(lock.path("lockRevision"))
                    && number(lock, "validFromSec") <= number(facts, "replanAtSec")
                    && live.currentSec() < number(lock, "validUntilSec"), "STALE_SNAPSHOT");
        }
    }

    private static Result accept(JsonNode request, JsonNode reply) {
        exact(reply, "contractVersion hashProfile correlationId snapshotId snapshotHash inputHash baseRevisionHash "
                + "baselineRunId baselineRevision runId solverStatus outcome terminationReason assignments publicationStatus");
        for (String key : BINDINGS) require(reply.path(key).equals(request.path(key)), "CHECK_FAILED");
        JsonNode baseline = request.at("/payload/baseline");
        require(reply.path("baselineRunId").equals(baseline.path("baselineRunId"))
                && reply.path("baselineRevision").equals(baseline.path("baselineRevision"))
                && reply.path("runId").equals(request.at("/payload/run/runId"))
                && text(reply, "baseRevisionHash").equals(
                        SchedulerContractHashes.hash(request.at("/payload/facts/revisionVector")))
                && NOT_PUBLISHED.equals(text(reply, "publicationStatus")), "CHECK_FAILED");

        String outcome = text(reply, "outcome");
        String status = text(reply, "solverStatus");
        String reason = text(reply, "terminationReason");
        JsonNode rows = array(reply, "assignments");
        if ("CANDIDATE_READY".equals(outcome)) {
            require(("OPTIMAL".equals(status) && "PROVEN_OPTIMAL".equals(reason))
                    || ("FEASIBLE".equals(status) && "UNSPECIFIED".equals(reason)), "CHECK_FAILED");
            if ("FEASIBLE".equals(status) && !request.at("/payload/objectivePolicy/acceptFeasible").booleanValue()) {
                return rejected("POLICY_UNRESOLVED", status, "NOT_RUN");
            }
            verifyCandidateUniverse(request.path("payload"));
            List<Assignment> assignments = verify(request.path("payload"), rows);
            require(!assignments.isEmpty(), "CHECK_FAILED");
            return new Result(outcome, status, "PASSED", NOT_PUBLISHED, text(baseline, "baselineRunId"),
                    text(baseline, "baselineRevision"), text(reply, "runId"), reason, assignments, null);
        }
        require(rows.isEmpty() && supportedRefusal(outcome, status, reason), "CHECK_FAILED");
        if ("NO_REMAINING_TASKS".equals(outcome)) verify(request.path("payload"), rows);
        if ("HARD_WINDOW_EMPTY".equals(reason)) {
            require(hasEmptyHardWindow(request.path("payload")), "CHECK_FAILED");
        }
        CapacityConflict conflict = "FIXED_ASSIGNMENT_CONFLICT".equals(outcome)
                ? fixedCapacityConflict(request.path("payload")) : null;
        return new Result(outcome, status, "NOT_RUN", NOT_PUBLISHED, text(baseline, "baselineRunId"),
                text(baseline, "baselineRevision"), null, reason, List.of(), conflict);
    }

    private static boolean supportedRefusal(String outcome, String status, String reason) {
        return switch (outcome) {
            case "INFEASIBLE" -> ("INFEASIBLE".equals(status) && "PROVEN_INFEASIBLE".equals(reason))
                    || ("NOT_RUN".equals(status) && "HARD_WINDOW_EMPTY".equals(reason));
            case "UNKNOWN" -> "UNKNOWN".equals(status) && "UNSPECIFIED".equals(reason);
            case "SOLVER_ERROR" -> ("MODEL_INVALID".equals(status) && "MODEL_REJECTED".equals(reason))
                    || ("NOT_RUN".equals(status) && "NOT_STARTED".equals(reason));
            default -> PREFLIGHT_CODES.contains(outcome) && "NOT_RUN".equals(status) && "NOT_STARTED".equals(reason);
        };
    }

    private static Result rejected(String outcome, String status, String javaStatus) {
        return new Result(outcome, status, javaStatus, NOT_PUBLISHED, null, null, null, null, List.of(), null);
    }
}
