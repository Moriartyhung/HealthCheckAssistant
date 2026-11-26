package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.*;
import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.*;

/** Read-only synthetic route presentation. This boundary never publishes a candidate. */
public final class DynamicRouteAnalysis {
    public static final String VERSION = "hc-scheduler-dynamic-analysis/0.1";
    private static final String PUBLICATION = "NOT_PUBLISHED";
    private static final int MAX_REPLY_BYTES = DynamicReplanFlow.MAX_BYTES;
    private static final ObjectMapper JSON = new ObjectMapper();
    private final SolverAdapter adapter;

    public record Versions(String baselineRunId, String baselineRevision, String candidateRunId,
                           String candidateRevision, String snapshotHash) {}
    public record Stop(String visitId, String taskId, String examDefId, int occurrenceNo, String offeringId,
                       String checkpointId, String locationId, int startSec, int endSec, int orderNo, String lockKind) {}
    public record Group(String id, String label, List<Stop> assignments) {
        public Group { assignments = List.copyOf(assignments); }
    }
    public record Issue(String code, String taskId, String relatedTaskId, String checkpointId,
                        Integer startSec, Integer endSec) {}
    public record Next(String source, String planKind, String status, String visitId, Stop stop, Integer earliestDepartureSec,
                       Integer plannedDepartureSec, String reason, Versions versions, String publicationStatus) {}
    public record Metrics(int visitCount, long totalWaitingSec, String averageWaitingSec, long maxWaitingSec,
                          int completionAtSec, int makespanSec, Long totalTardinessSec, Integer tardyVisits,
                          long objectiveScore) {}
    public record Plan(String runId, String revision, String kind, boolean feasible, List<Issue> issues,
                       List<Group> byVisit, List<Group> byStation, Metrics metrics) {
        public Plan { issues = List.copyOf(issues); byVisit = List.copyOf(byVisit); byStation = List.copyOf(byStation); }
    }
    public record Change(String visitId, String taskId, String examDefId, int occurrenceNo, String status, Stop before,
                         Stop after, List<String> fields, String reason) {
        public Change { fields = List.copyOf(fields); }
    }
    public record Comparison(Versions versions, int replanAtSec, String epochAt, String strategy, Plan baseline,
                             Plan candidate, List<Change> changes, long changedCount, boolean metricsComparable) {
        public Comparison { changes = List.copyOf(changes); }
    }
    public record Report(String outcome, Next baselineNext, Next candidateNext, Comparison comparison,
                         String publicationStatus) {}
    public record T11Report(String outcome, Versions versions, List<SyntheticT11Assessment.Finding> findings,
                            String publicationStatus) {
        public T11Report { findings = List.copyOf(findings); }
    }

    /** Created only by running the existing hard verifier and checking the metrics for the same proposal. */
    public static final class Run {
        private final String outcome;
        private final byte[] request;
        private final Result candidate;
        private final String revision;
        private final Metrics metrics;

        private Run(String outcome, byte[] request, Result candidate, String revision, Metrics metrics) {
            this.outcome = outcome;
            this.request = request;
            this.candidate = candidate;
            this.revision = revision;
            this.metrics = metrics;
        }
        public String outcome() { return outcome; }
        public String solverStatus() { return candidate == null ? null : candidate.solverStatus(); }
        public String javaValidation() {
            return candidate == null ? ("CHECK_FAILED".equals(outcome) ? "FAILED" : "NOT_RUN")
                    : candidate.javaValidation();
        }
        public String terminationReason() { return candidate == null ? null : candidate.terminationReason(); }
        public CapacityConflict capacityConflict() { return candidate == null ? null : candidate.capacityConflict(); }
    }

    public DynamicRouteAnalysis(SolverAdapter adapter) {
        this.adapter = Objects.requireNonNull(adapter);
    }

    public Run solve(byte[] raw, Supplier<SnapshotEvidence> source, Duration budget) {
        if (raw == null || raw.length > MAX_REPLY_BYTES) return rejectedRun("INPUT_INVALID");
        byte[] request = raw.clone();
        var projection = new AtomicReference<JsonNode>();
        try {
            var flow = new DynamicReplanFlow((bytes, time) -> {
                byte[] reply = adapter.solve(bytes, time);
                require(reply != null && reply.length <= MAX_REPLY_BYTES, "CHECK_FAILED");
                var envelope = StrictSchedulerJsonReader.parse(reply);
                exact(envelope, "contractVersion proposal metrics");
                require(VERSION.equals(text(envelope, "contractVersion")) && envelope.path("proposal").isObject(),
                        "CHECK_FAILED");
                projection.set(envelope);
                return SchedulerContractHashes.canonical(envelope.path("proposal"));
            });
            Result result = flow.solve(request, source, budget);
            JsonNode wire = projection.get();
            if (!"CANDIDATE_READY".equals(result.outcome())) {
                if (wire != null && !"STALE_SNAPSHOT".equals(result.outcome())
                        && !"ACCESS_DENIED".equals(result.outcome()) && !"CANDIDATE_READY".equals(
                                wire.at("/proposal/outcome").asText())) {
                    require(wire.path("metrics").isNull(), "CHECK_FAILED");
                }
                return new Run(result.outcome(), null, result, null, null);
            }
            var payload = StrictSchedulerJsonReader.parse(request).path("payload");
            var routes = new DynamicRouteProjection(payload);
            Metrics actual = routes.metrics(routes.candidate(result.assignments()));
            require(actual != null && matchesMetrics(actual, wire.path("metrics")), "CHECK_FAILED");
            return new Run(result.outcome(), request, result, SchedulerContractHashes.hash(wire.path("proposal")), actual);
        } catch (Refusal | SchedulerContractException failure) {
            return rejectedRun("CHECK_FAILED");
        }
    }

    private static boolean matchesMetrics(Metrics actual, JsonNode claim) {
        var expected = JSON.<JsonNode>valueToTree(actual);
        // Strict JSON parses field widths independently of the Java record's primitive widths.
        return SchedulerContractHashes.hash(expected).equals(SchedulerContractHashes.hash(claim));
    }

    public Next baseline(byte[] raw, Supplier<SnapshotEvidence> source, String visitId) {
        if (raw == null || raw.length > MAX_REPLY_BYTES) {
            return unavailable("BASELINE_PLAN", "INPUT_INVALID", visitId, null);
        }
        byte[] frozen = raw.clone();
        try {
            SnapshotEvidence live = source.get();
            var request = readVerifiedSnapshot(frozen, live);
            var routes = new DynamicRouteProjection(request.path("payload"));
            var issues = routes.baselineIssues();
            live = recheck(frozen, source, live);
            return routes.baselineNext(visitId, live.currentSec(), versions(request, null), issues);
        } catch (Refusal failure) {
            return unavailable("BASELINE_PLAN", failure.code(), visitId, null);
        }
    }

    public Report read(Run run, Supplier<SnapshotEvidence> source, String visitId) {
        if (!"CANDIDATE_READY".equals(run.outcome)) return empty(run.outcome);
        try {
            SnapshotEvidence live = source.get();
            var request = readVerifiedSnapshot(run.request, live);
            var routes = new DynamicRouteProjection(request.path("payload"));
            Versions versions = versions(request, run);
            var candidate = routes.candidate(run.candidate.assignments());
            var comparison = routes.compare(candidate, run.metrics, versions);
            live = recheck(run.request, source, live);
            return new Report("CANDIDATE_READY", routes.baselineNext(visitId, live.currentSec(), versions,
                    comparison.baseline().issues()),
                    routes.candidateNext(candidate, visitId, live.currentSec(), versions, comparison.changes()),
                    comparison, PUBLICATION);
        } catch (Refusal failure) {
            return empty(failure.code());
        }
    }

    /** Verify externally presented display data by recomputing every field under the same live evidence. */
    public Report verifyPresentation(Run run, Supplier<SnapshotEvidence> source, String visitId, Report claim) {
        Report expected = read(run, source, visitId);
        if (!"CANDIDATE_READY".equals(expected.outcome())) return expected;
        return expected.equals(claim) ? expected : empty("CHECK_FAILED");
    }

    public T11Report assessT11(Run run, Supplier<SnapshotEvidence> source, SyntheticT11Assessment.Evidence evidence) {
        if (!"CANDIDATE_READY".equals(run.outcome)) {
            return new T11Report(run.outcome, null, List.of(), PUBLICATION);
        }
        try {
            var live = source.get();
            var request = readVerifiedSnapshot(run.request, live);
            var facts = request.at("/payload/facts");
            require(evidence != null, "DATA_INCOMPLETE");
            require(Objects.equals(evidence.snapshotHash(), text(request, "snapshotHash"))
                    && Objects.equals(evidence.rulesetRevision(), text(facts, "rulesetRevision"))
                    && Objects.equals(evidence.observationRevision(), text(facts.path("revisionVector"), "observations")),
                    "STALE_SNAPSHOT");
            var sources = index(facts, "sources", "kind");
            require(SyntheticT11Assessment.rulesetDigest(evidence.examCodes())
                    .equals(text(sources.get("ruleset"), "contentHash"))
                    && SyntheticT11Assessment.observationDigest(facts.path("observations"), evidence.events())
                    .equals(text(sources.get("observations"), "contentHash")), "CHECK_FAILED");
            var tasks = index(facts, "tasks", "taskId");
            var visits = index(facts, "visits", "visitId");
            var events = new java.util.HashMap<String, List<SyntheticT11Assessment.Event>>();
            for (var event : evidence.events()) {
                require(visits.containsKey(event.visitId()) && event.atSec() <= number(facts, "replanAtSec"),
                        "DATA_INCOMPLETE");
                events.computeIfAbsent(event.visitId(), key -> new java.util.ArrayList<>()).add(event);
            }
            var routes = new DynamicRouteProjection(request.path("payload"));
            var findings = routes.candidate(run.candidate.assignments()).stream().map(stop -> {
                String code = evidence.examCodes().get(stop.examDefId());
                require(code != null && !code.isBlank(), "DATA_INCOMPLETE");
                return SyntheticT11Assessment.evaluate(stop, code,
                        text(tasks.get(stop.taskId()), "variantCode"), events.getOrDefault(stop.visitId(), List.of()));
            }).toList();
            recheck(run.request, source, live);
            return new T11Report("ASSESSED", versions(request, run), findings, PUBLICATION);
        } catch (Refusal failure) {
            return new T11Report(failure.code(), null, List.of(), PUBLICATION);
        }
    }

    private static Versions versions(JsonNode request, Run run) {
        var baseline = request.at("/payload/baseline");
        return new Versions(text(baseline, "baselineRunId"), text(baseline, "baselineRevision"),
                run == null ? null : run.candidate.candidateRunId(), run == null ? null : run.revision,
                text(request, "snapshotHash"));
    }

    private static SnapshotEvidence recheck(byte[] raw, Supplier<SnapshotEvidence> source, SnapshotEvidence previous) {
        SnapshotEvidence current = source.get();
        if (!Objects.equals(current, previous)) readVerifiedSnapshot(raw, current);
        return current;
    }

    static Next unavailable(String source, String code, String visitId, Versions versions) {
        return unavailable(source, code, visitId, versions, code);
    }

    static Next unavailable(String source, String code, String visitId, Versions versions, String reason) {
        return new Next(source, versions == null ? null : planKind(source), code, visitId, null, null, null,
                reason, versions, PUBLICATION);
    }

    static String planKind(String source) {
        return "BASELINE_PLAN".equals(source) ? "SYNTHETIC_REFERENCE" : "SYNTHETIC_CANDIDATE";
    }

    private static Run rejectedRun(String outcome) { return new Run(outcome, null, null, null, null); }

    private static Report empty(String outcome) { return new Report(outcome, null, null, null, PUBLICATION); }
}
