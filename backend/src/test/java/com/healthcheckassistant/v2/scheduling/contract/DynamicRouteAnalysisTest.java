package com.healthcheckassistant.v2.scheduling.contract;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
class DynamicRouteAnalysisTest {
    private static final Duration BUDGET = Duration.ofSeconds(12);
    private static final Path PYTHON = Path.of(System.getProperty("scheduler.dynamic.python", "."));
    private static final Path DIR = Path.of("../scheduler-offline").toAbsolutePath().normalize();
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path scratch;

    @Test
    void baselineDoesNotInvokeSolverAndCandidateUsesCurrentOccurrence() throws Exception {
        byte[] raw = fixture("S11");
        var evidence = evidence(raw);
        var baseline = new DynamicRouteAnalysis((bytes, budget) -> fail("baseline started solver"))
                .baseline(raw, () -> evidence, "V1");
        assertEquals("GO_NOW", baseline.status());
        assertEquals("S2", baseline.stop().checkpointId());
        assertEquals("SYNTHETIC_REFERENCE", baseline.planKind());
        assertEquals("NOT_PUBLISHED", baseline.publicationStatus());
        assertEquals(2, baseline.stop().occurrenceNo());

        var analysis = new DynamicRouteAnalysis(adapter());
        var run = analysis.solve(raw, () -> evidence, BUDGET);
        var report = analysis.read(run, () -> evidence, "V1");
        assertEquals("CANDIDATE_READY", report.outcome());
        assertEquals("S1", report.candidateNext().stop().checkpointId());
        assertEquals(2, report.candidateNext().stop().occurrenceNo());
        assertEquals("WAIT_TO_DEPART", report.candidateNext().status());
        assertEquals(40, report.candidateNext().earliestDepartureSec());
        assertEquals(50, report.candidateNext().plannedDepartureSec());
        assertEquals(10, report.comparison().candidate().metrics().maxWaitingSec());
        assertEquals("COMPLETED_SINCE_BASELINE", change(report, "A").status());
        assertEquals(1, change(report, "A").occurrenceNo());
        assertEquals(2, change(report, "B").occurrenceNo());
        assertTrue(change(report, "B").fields().contains("STATION"));
        assertFalse(change(report, "B").fields().contains("ORDER"));
        assertTrue(report.comparison().metricsComparable());
        assertEquals("NOT_PUBLISHED", report.publicationStatus());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"totalWaitingSec", "objectiveScore"})
    void rejectsTamperedPythonMetrics(String field) throws Exception {
        byte[] raw = fixture("S01");
        var evidence = evidence(raw);
        var analysis = new DynamicRouteAnalysis((bytes, budget) -> {
            var reply = (ObjectNode) StrictSchedulerJsonReader.parse(adapter().solve(bytes, budget));
            ((ObjectNode) reply.path("metrics")).put(field, 999);
            return JSON.writeValueAsBytes(reply);
        });
        var report = analysis.read(analysis.solve(raw, () -> evidence, BUDGET), () -> evidence, "V1");
        assertEquals("CHECK_FAILED", report.outcome());
        assertNull(report.comparison());
        assertNull(report.candidateNext());
    }

    @Test
    void waitsForActualHardPredecessorAndKeepsExecutionFixed() throws Exception {
        byte[] raw = draft("S02", payload -> {
            ((ArrayNode) payload.at("/facts/constraints")).addObject()
                    .put("fromTaskId", "A").put("toTaskId", "B").put("fromAnchor", "END").put("toAnchor", "START")
                    .put("minLagSec", 0).putNull("maxLagSec");
            ((ObjectNode) payload.at("/facts/offerings/0")).put("durationSec", 50);
            ((ObjectNode) payload.at("/baseline/assignments/0")).put("endSec", 70);
            ((ObjectNode) payload.at("/baseline/assignments/1")).put("startSec", 85).put("endSec", 105);
            ((ObjectNode) payload.at("/baseline/assignments/2")).put("startSec", 70).put("endSec", 120);
        });
        var report = read(raw, "V1");
        assertEquals("PRECEDENCE_BLOCKED", report.baselineNext().status());
        assertEquals("PRECEDENCE_BLOCKED", report.candidateNext().status());
        assertEquals("HARD_ANCHOR_UNOBSERVED", report.candidateNext().reason());
        assertNull(report.candidateNext().plannedDepartureSec());
        var actual = change(report, "A");
        assertEquals("ACTUAL", actual.after().lockKind());
        assertEquals(20, actual.after().startSec());
        assertEquals(70, actual.after().endSec());
        assertEquals("FIXED_EXECUTION_OBSERVATION", actual.reason());
    }

    @Test
    void canWaitBeforeTrustedDepartureBecomesPossible() throws Exception {
        byte[] raw = draft("S05", payload ->
                ((ObjectNode) payload.at("/facts/observations/visits/0")).put("availableAtSec", 70));
        var next = read(raw, "V1").candidateNext();
        assertEquals("WAIT_TO_DEPART", next.status());
        assertEquals(70, next.earliestDepartureSec());
        assertEquals(70, next.plannedDepartureSec());
        assertEquals(95, next.stop().startSec());
    }

    @Test
    void completedAndMissingObservationNeverSuggestAStop() throws Exception {
        byte[] complete = draft("S01", payload -> {
            ((ArrayNode) payload.at("/facts/tasks")).remove(1);
            ((ArrayNode) payload.at("/baseline/assignments")).remove(1);
            ((ArrayNode) payload.at("/facts/constraints")).removeAll();
        });
        var analysis = new DynamicRouteAnalysis(adapter());
        var next = analysis.baseline(complete, () -> evidence(complete), "V1");
        assertEquals("ALL_COMPLETED", next.status());
        assertNull(next.stop());
        assertEquals("NO_REMAINING_TASKS", analysis.solve(complete, () -> evidence(complete), BUDGET).outcome());

        byte[] missing = fixture("S05_MISSING_LOCATION");
        var blocked = analysis.baseline(missing, () -> evidence(missing), "V1");
        assertEquals("DATA_INCOMPLETE", blocked.status());
        assertEquals("MISSING_DEPARTURE_OBSERVATION", blocked.reason());
        assertNull(blocked.stop());
    }

    @Test
    void invalidBaselineKeepsOriginalSlotsAndCapacityEvidenceButNoComparableMetric() throws Exception {
        var report = read(fixture("S04"), "V2");
        assertEquals("BASELINE_INVALID", report.baselineNext().status());
        assertNull(report.baselineNext().stop());
        var comparison = report.comparison();
        assertFalse(comparison.baseline().feasible());
        assertFalse(comparison.metricsComparable());
        assertNull(comparison.baseline().metrics());
        assertNotNull(comparison.candidate().metrics());
        assertTrue(comparison.baseline().issues().contains(
                new DynamicRouteAnalysis.Issue("CAPACITY_EXCEEDED", null, null, "S1", 60, 70)));
        assertEquals(50, change(report, "B").before().startSec());
        var moved = change(report, "B").after();
        assertTrue(!"S1".equals(moved.checkpointId()) || moved.endSec() <= 60 || moved.startSec() >= 80);
        assertEquals(1, comparison.changedCount());
        var byVisit = comparison.candidate().byVisit().stream().flatMap(group -> group.assignments().stream()).toList();
        var byStation = comparison.candidate().byStation().stream().flatMap(group -> group.assignments().stream()).toList();
        assertEquals(Set.copyOf(byVisit), Set.copyOf(byStation));
    }

    @Test
    void manualLockRetainsPlaceAndTimeAndRelativeOrderCanStillChange() throws Exception {
        var original = read(fixture("S03"), "V1");
        var lock = change(original, "B");
        assertEquals("UNCHANGED", lock.status());
        assertEquals("MANUAL_LOCK", lock.reason());
        assertEquals("MANUAL", lock.after().lockKind());
        byte[] reordered = draft("S03", payload ->
                ((ObjectNode) payload.at("/baseline/assignments/0")).put("startSec", 120).put("endSec", 140));
        var report = read(reordered, "V1");
        assertEquals(List.of("ORDER"), change(report, "B").fields());
        assertEquals(80, change(report, "B").after().startSec());
        assertEquals(100, change(report, "B").after().endSec());
        assertTrue(change(report, "A").fields().contains("ORDER"));
    }

    @Test
    void exclusionReasonAndUnavailableTardinessRemainExplicit() throws Exception {
        var removed = read(fixture("S07_NO_DEPENDENCY"), "V1");
        assertEquals("CANCELLED_SINCE_BASELINE", change(removed, "A").status());
        assertEquals("SYN-DECISION", change(removed, "A").reason());
        assertNull(change(removed, "A").after());
        byte[] skipped = draft("S07_NO_DEPENDENCY", payload ->
                ((ObjectNode) payload.at("/facts/tasks/0")).put("status", "SKIPPED"));
        var skippedReport = read(skipped, "V1");
        assertEquals("SKIPPED_SINCE_BASELINE", change(skippedReport, "A").status());
        assertEquals("SYN-DECISION", change(skippedReport, "A").reason());
        assertNull(change(skippedReport, "A").after());
        assertNotNull(change(skippedReport, "B").after());
        byte[] withoutDue = draft("S11", payload -> ((ObjectNode) payload.at("/objectivePolicy/visitDueSec")).removeAll());
        var metrics = read(withoutDue, "V1").comparison().candidate().metrics();
        assertNull(metrics.totalTardinessSec());
        assertNull(metrics.tardyVisits());
        assertEquals(70, metrics.objectiveScore());
    }

    @Test
    void rejectsForgedRecommendationDiffAndPublication() throws Exception {
        byte[] raw = fixture("S11");
        var analysis = new DynamicRouteAnalysis(adapter());
        var run = analysis.solve(raw, () -> evidence(raw), BUDGET);
        var report = analysis.read(run, () -> evidence(raw), "V1");
        assertEquals(report, analysis.verifyPresentation(run, () -> evidence(raw), "V1", report));
        var comparison = report.comparison();
        var forgedDiff = new DynamicRouteAnalysis.Comparison(comparison.versions(), comparison.replanAtSec(),
                comparison.epochAt(), comparison.strategy(), comparison.baseline(), comparison.candidate(),
                List.of(), 0, true);
        var wrongSource = new DynamicRouteAnalysis.Report(report.outcome(), report.baselineNext(),
                report.baselineNext(), comparison, report.publicationStatus());
        var wrongDiff = new DynamicRouteAnalysis.Report(report.outcome(), report.baselineNext(),
                report.candidateNext(), forgedDiff, report.publicationStatus());
        var published = new DynamicRouteAnalysis.Report(report.outcome(), report.baselineNext(),
                report.candidateNext(), comparison, "PUBLISHED");
        for (var claim : List.of(wrongSource, wrongDiff, published)) {
            var rejected = analysis.verifyPresentation(run, () -> evidence(raw), "V1", claim);
            assertEquals("CHECK_FAILED", rejected.outcome());
            assertNull(rejected.candidateNext());
            assertNull(rejected.comparison());
        }
    }

    @ParameterizedTest
    @CsvSource({"MIN_TOTAL_WAITING_TIME,120", "MIN_MAKESPAN,165", "MIN_MAX_WAITING_TIME,90",
            "MIN_TOTAL_TARDINESS,15"})
    void agreesWithPythonOnEveryStrategy(String strategy, long expected) throws Exception {
        var report = read(fixture("OBJECTIVES", "--strategy", strategy), "A");
        var metrics = report.comparison().candidate().metrics();
        assertEquals(expected, metrics.objectiveScore());
        assertEquals(3, metrics.visitCount());
        assertEquals(metrics.makespanSec(), metrics.completionAtSec());
        assertNotNull(metrics.totalTardinessSec());
        assertNotNull(metrics.tardyVisits());
    }

    @Test
    void rejectsExpiredCandidateAndMissedDeparture() throws Exception {
        byte[] raw = fixture("S01");
        var analysis = new DynamicRouteAnalysis(adapter());
        var current = evidence(raw);
        var run = analysis.solve(raw, () -> current, BUDGET);
        var stale = new DynamicReplanFlow.SnapshotEvidence(current.inputHash(), "0".repeat(64), 40, true);
        assertEquals("STALE_SNAPSHOT", analysis.baseline(raw, () -> stale, "V1").status());
        var expired = analysis.read(run, () -> stale, "V1");
        assertEquals("STALE_SNAPSHOT", expired.outcome());
        assertNull(expired.candidateNext());
        var late = new DynamicReplanFlow.SnapshotEvidence(current.inputHash(), current.revisionHash(), 41, true);
        var missed = analysis.read(run, () -> late, "V1").candidateNext();
        assertEquals("CANDIDATE_INVALID", missed.status());
        assertNull(missed.stop());
    }

    @Test
    void predictedEndCannotAuthorizeDepartureWithoutActualCompletion() throws Exception {
        byte[] raw = fixture("S02", "--strategy", "MIN_TOTAL_WAITING_TIME");
        var analysis = new DynamicRouteAnalysis(adapter());
        var evidence = evidence(raw);
        var run = analysis.solve(raw, () -> evidence, BUDGET);
        var atPredictedEnd = new DynamicReplanFlow.SnapshotEvidence(evidence.inputHash(), evidence.revisionHash(),
                70, true);
        var next = analysis.read(run, () -> atPredictedEnd, "V1").candidateNext();
        assertEquals("AWAITING_EXECUTION_COMPLETION", next.status());
        assertNull(next.stop());
        var sharedStation = analysis.read(run, () -> atPredictedEnd, "V2").candidateNext();
        assertEquals("AWAITING_EXECUTION_COMPLETION", sharedStation.status());
        assertNull(sharedStation.stop());
    }

    @Test
    void baselineCannotUseInventedFixedDepartureEvidence() throws Exception {
        byte[] raw = draft("S11", payload -> ((ArrayNode) payload.at("/facts/fixedOccupancies")).addObject()
                .put("taskId", "B").put("offeringId", "O2").put("startSec", 55).put("endSec", 75)
                .put("lockKind", "ACTUAL"));
        var analysis = new DynamicRouteAnalysis((bytes, budget) -> fail("baseline started solver"));
        var next = analysis.baseline(raw, () -> evidence(raw), "V1");
        assertEquals("BASELINE_INVALID", next.status());
        assertEquals("FIXED_ASSIGNMENT_CONFLICT", next.reason());
        assertNull(next.stop());
    }

    @Test
    void baselineRejectsContradictoryCompletionTimestamps() throws Exception {
        byte[] raw = draft("S11", payload -> ((ObjectNode) payload.at("/facts/observations/tasks/0"))
                .put("actualStartSec", 40));
        var analysis = new DynamicRouteAnalysis((bytes, budget) -> fail("baseline started solver"));
        var next = analysis.baseline(raw, () -> evidence(raw), "V1");
        assertEquals("BASELINE_INVALID", next.status());
        assertEquals("INVALID_EXECUTION_OR_LOCK_EVIDENCE", next.reason());
        assertNull(next.stop());
    }

    @Test
    void aVersionChangeBeforeDisplayRevokesBothRecommendations() throws Exception {
        byte[] raw = fixture("S11");
        var current = evidence(raw);
        var changed = new DynamicReplanFlow.SnapshotEvidence(current.inputHash(), "0".repeat(64), 40, true);
        var analysis = new DynamicRouteAnalysis(adapter());
        var run = analysis.solve(raw, () -> current, BUDGET);
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var report = analysis.read(run, () -> reads.getAndIncrement() == 0 ? current : changed, "V1");
        assertEquals("STALE_SNAPSHOT", report.outcome());
        assertNull(report.baselineNext());
        assertNull(report.candidateNext());
        reads.set(0);
        var baseline = analysis.baseline(raw, () -> reads.getAndIncrement() == 0 ? current : changed, "V1");
        assertEquals("STALE_SNAPSHOT", baseline.status());
        assertNull(baseline.stop());
    }

    @ParameterizedTest
    @CsvSource({"BLOOD_DRAW,GENERAL,true", "ABDOMINAL_US,GENERAL,true", "PET,GENERAL,true",
            "CORONARY_CT,GENERAL,true", "MRI,ABDOMEN,true", "MRI,GENERAL,false", "MRI,UNKNOWN,false",
            "ECG,GENERAL,false"})
    void appliesOnlyApprovedT11Categories(String exam, String variant, boolean eligible) {
        var stop = new DynamicRouteAnalysis.Stop("V1", "1", "E1", 2, "O1", "S1", "L1",
                50, 70, 1, "NONE");
        var finding = SyntheticT11Assessment.evaluate(stop, exam, variant, List.of());
        assertEquals(eligible ? "APPLICABLE" : "NOT_APPLICABLE", finding.applicability());
        assertEquals(eligible ? "POLICY_UNRESOLVED" : "NOT_APPLICABLE", finding.dynamicScoring());
        assertEquals("SOFT", finding.strength());
    }

    @Test
    void t11DistinguishesFoodIntakeFromPickupAndChecksSnapshotBoundary() throws Exception {
        var meal = event(SyntheticT11Assessment.EventType.MEAL_PICKUP, 35);
        var food = event(SyntheticT11Assessment.EventType.FOOD_INTAKE, 40);
        var pickup = t11(List.of(meal)).findings().get(0);
        assertEquals("PICKUP_WITHOUT_INTAKE", pickup.evidence());
        assertNull(pickup.foodIntakeAtSec());
        var intake = t11(List.of(meal, food)).findings().get(0);
        assertEquals("FOOD_INTAKE_OBSERVED", intake.evidence());
        assertEquals(40, intake.foodIntakeAtSec());
        assertEquals("POLICY_UNRESOLVED", intake.dynamicScoring());
        assertEquals("DATA_INCOMPLETE", t11(List.of(event(SyntheticT11Assessment.EventType.FOOD_INTAKE, 41))).outcome());
    }

    @Test
    void rejectsNonMatchingT11ContentEvenWithCurrentRevisionLabels() throws Exception {
        var events = List.of(event(SyntheticT11Assessment.EventType.MEAL_PICKUP, 35));
        byte[] raw = t11Draft(events);
        var analysis = new DynamicRouteAnalysis(adapter());
        var live = evidence(raw);
        var run = analysis.solve(raw, () -> live, BUDGET);
        var hash = StrictSchedulerJsonReader.parse(raw).path("snapshotHash").textValue();
        var injected = new SyntheticT11Assessment.Evidence(hash, "1", "1", Map.of("E1", "MRI"),
                List.of(event(SyntheticT11Assessment.EventType.FOOD_INTAKE, 36)));
        assertEquals("CHECK_FAILED", analysis.assessT11(run, () -> live, injected).outcome());
        var alteredCatalog = new SyntheticT11Assessment.Evidence(hash, "1", "1", Map.of("E1", "PET"), events);
        assertEquals("CHECK_FAILED", analysis.assessT11(run, () -> live, alteredCatalog).outcome());
        var stale = new SyntheticT11Assessment.Evidence(hash, "1", "2", Map.of("E1", "MRI"), events);
        assertEquals("STALE_SNAPSHOT", analysis.assessT11(run, () -> live, stale).outcome());
    }

    private DynamicRouteAnalysis.T11Report t11(List<SyntheticT11Assessment.Event> events) throws Exception {
        byte[] raw = t11Draft(events);
        var analysis = new DynamicRouteAnalysis(adapter());
        var live = evidence(raw);
        var run = analysis.solve(raw, () -> live, BUDGET);
        var hash = StrictSchedulerJsonReader.parse(raw).path("snapshotHash").textValue();
        return analysis.assessT11(run, () -> live, new SyntheticT11Assessment.Evidence(hash, "1", "1",
                Map.of("E1", "MRI"), events));
    }

    private byte[] t11Draft(List<SyntheticT11Assessment.Event> events) throws Exception {
        return draft("S11", payload -> {
            ((ObjectNode) payload.at("/facts/tasks/1")).put("variantCode", "ABDOMEN");
            var facts = payload.path("facts");
            for (var source : facts.path("sources")) {
                if ("ruleset".equals(source.path("kind").asText())) {
                    ((ObjectNode) source).put("contentHash", SyntheticT11Assessment.rulesetDigest(Map.of("E1", "MRI")));
                } else if ("observations".equals(source.path("kind").asText())) {
                    ((ObjectNode) source).put("contentHash", SyntheticT11Assessment.observationDigest(
                            facts.path("observations"), events));
                }
            }
        });
    }

    private static SyntheticT11Assessment.Event event(SyntheticT11Assessment.EventType kind, int at) {
        return new SyntheticT11Assessment.Event("V1", kind, at, "SYN-EVENT");
    }

    private DynamicRouteAnalysis.Report read(byte[] raw, String visit) {
        var analysis = new DynamicRouteAnalysis(adapter());
        var evidence = evidence(raw);
        var run = analysis.solve(raw, () -> evidence, BUDGET);
        assertEquals("CANDIDATE_READY", run.outcome());
        return analysis.read(run, () -> evidence, visit);
    }

    private static DynamicRouteAnalysis.Change change(DynamicRouteAnalysis.Report report, String taskId) {
        return report.comparison().changes().stream().filter(change -> taskId.equals(change.taskId())).findFirst()
                .orElseThrow();
    }

    private byte[] draft(String scenario, java.util.function.Consumer<ObjectNode> change) throws Exception {
        var request = StrictSchedulerJsonReader.parse(fixture(scenario));
        change.accept((ObjectNode) request.path("payload"));
        return DynamicReplanFlow.prepare(JSON.writeValueAsBytes(request));
    }

    private static SolverAdapter adapter() {
        return PythonSubprocessSolverAdapter.isolatedScript(PYTHON, DIR, Path.of(SchedulerTestEngine.dynamicAnalysis()), null,
                new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
    }

    private static DynamicReplanFlow.SnapshotEvidence evidence(byte[] raw) {
        JsonNode node = StrictSchedulerJsonReader.parse(raw);
        return new DynamicReplanFlow.SnapshotEvidence(node.path("inputHash").textValue(),
                SchedulerContractHashes.hash(node.at("/payload/facts/revisionVector")),
                node.at("/payload/facts/replanAtSec").intValue(), true);
    }

    private byte[] fixture(String scenario, String... extra) throws Exception {
        var args = new java.util.ArrayList<>(java.util.List.of(PYTHON.toString(), "-B",
                DIR.resolve("test_dynamic_replan.py").toString(), "--emit", scenario));
        args.addAll(java.util.List.of(extra));
        Path output = scratch.resolve("request.json");
        Path error = scratch.resolve("fixture-error.txt");
        var builder = new ProcessBuilder(args).directory(DIR.toFile())
                .redirectOutput(output.toFile()).redirectError(error.toFile());
        builder.environment().keySet().retainAll(Set.of("SystemRoot", "WINDIR", "TEMP", "TMP", "TMPDIR"));
        var process = builder.start();
        try {
            assertTrue(process.waitFor(BUDGET.toMillis(), TimeUnit.MILLISECONDS), "Fixture timeout");
            assertEquals(0, process.exitValue(), Files.readString(error));
            return Files.readAllBytes(output);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
