package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.oracle.OracleStage05DraftProjection.EndedTaskWindow;
import com.healthcheckassistant.v2.scheduling.oracle.OracleStage05DraftProjection.Supplement;
import com.healthcheckassistant.v2.scheduling.oracle.OracleStage05DraftProjection.TravelSelection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionFixture.source;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 06D-6C: the production Facts -> Stage 05 draft projection. Facts come from the 06D-6B fixture's single read-only
 * transaction and the demand result from the real 06D-6A reconciler. The template, rule expansion, departure policy,
 * baseline and due time are the 06D-1 scenario's synthetic supplement; none is a formal source.
 */
class OracleStage05DraftProjectionTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION = "9007199254740993";
    private static final String FIRST = "9007199254740995";
    private static final String SECOND = "9007199254740996";
    private static final String REPEATED = "9007199254740997";
    private static final String PATIENT = "SYN-INTERNAL-VISIT";
    private static final String ALIAS = "SYN-SUBJECT";

    @Test void projectsTheSameTransactionFactsWithTheReconciledSelectionIntoAPreparedRequest() throws IOException {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        var request = OracleStage05DraftProjection.project(facts(f), reconciled(f), supplement(f, s -> {}));
        var facts = request.at("/payload/facts");

        assertEquals(SESSION, facts.path("sessionId").textValue());
        assertEquals(SESSION, request.at("/payload/baseline/sessionId").textValue());
        assertEquals(180, facts.at("/time/horizonSec").intValue());
        assertEquals(facts.path("time"), request.at("/payload/baseline/time"));
        assertEquals(ALIAS, facts.at("/visits/0/subjectRef").textValue());
        assertEquals(2, facts.at("/visits/0/releaseSec").intValue());
        assertEquals(40, facts.at("/observations/visits/0/observedAtSec").intValue());
        assertEquals(0, facts.at("/observations/tasks").size(), "No execution history without a verified execution read");
        assertEquals(0, facts.path("fixedOccupancies").size());
        assertEquals("SELECTED", facts.at("/tasks/0/selectionDecision").textValue());
        assertEquals("NOT_SELECTED", facts.at("/tasks/2/selectionDecision").textValue());
        assertEquals(3, facts.path("offerWindows").size());
        assertEquals(80, facts.at("/offerWindows/1/endSec").intValue());
        assertEquals(100, facts.at("/offerWindows/2/startSec").intValue());
        assertEquals(13, facts.at("/travelEdges/1/selectedSec").intValue());
        assertEquals(1, facts.path("constraints").size());
        assertEquals(110, request.at("/payload/objectivePolicy/visitDueSec/42").intValue());
        assertFalse(request.toString().contains(PATIENT));

        var prepared = JSON.readTree(OracleStage05DraftProjection.prepare(request));
        assertTrue(prepared.path("snapshotHash").isTextual());
        assertTrue(prepared.path("inputHash").isTextual());
        assertEquals("SYNTHETIC", prepared.at("/payload/facts/dataClass").textValue());
    }

    @Test void revisionVectorAndSourceRowsFollowTheSameTransactionVersion() throws IOException {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        var facts = OracleStage05DraftProjection.project(facts(f), reconciled(f), supplement(f, s -> {}))
                .at("/payload/facts");
        assertEquals("3", facts.path("rulesetRevision").textValue());
        assertEquals("11", facts.path("calendarRevision").textValue());
        assertEquals("7", facts.at("/revisionVector/session").textValue());
        assertEquals("3", facts.at("/revisionVector/ruleset").textValue());
        assertEquals("11", facts.at("/revisionVector/calendar").textValue());
        for (var source : facts.path("sources")) {
            assertEquals(SESSION, source.path("sessionId").textValue());
            assertEquals(facts.at("/revisionVector/" + source.path("kind").textValue()).textValue(),
                    source.path("revision").textValue());
        }

        var missing = new OracleExecutionDemandWiringTest.Fixture();
        reject(missing, s -> ((ObjectNode) s.at("/payload/facts/revisionVector")).remove("policy"),
                "DATA_INCOMPLETE", "SOURCE_VERSION_MISSING");
    }

    @Test void leavesTheSuppliedTemplateUntouchedAndKeepsItsOtherSections() throws IOException {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        var supplement = supplement(f, s -> {});
        var before = supplement.template().deepCopy();
        var request = OracleStage05DraftProjection.project(facts(f), reconciled(f), supplement);
        assertEquals(before, supplement.template());
        assertEquals(before.at("/payload/run"), request.at("/payload/run"));
        assertEquals(before.at("/payload/strategy"), request.at("/payload/strategy"));
        assertEquals(before.at("/payload/facts/locks"), request.at("/payload/facts/locks"));
        assertEquals(before.at("/payload/facts/replanAtSec"), request.at("/payload/facts/replanAtSec"));
    }

    @Test void appliesOnlyAVerifiedGatedExecutionReadAndItsActualOccupancy() throws IOException {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        var execution = f.gated().read(f.principal, SESSION, Mode.SYNTHETIC);
        var request = OracleStage05DraftProjection.project(execution, supplement(f, s -> {}));
        var facts = request.at("/payload/facts");
        assertEquals(1, facts.path("fixedOccupancies").size());
        assertEquals(FIRST, facts.at("/fixedOccupancies/0/taskId").textValue());
        assertEquals("ACTUAL", facts.at("/fixedOccupancies/0/lockKind").textValue());
        assertEquals(FIRST, facts.at("/observations/tasks/0/taskId").textValue());
        assertEquals(20, facts.at("/observations/tasks/0/actualStartSec").intValue());
        assertNotNull(OracleStage05DraftProjection.prepare(request));

        var ungated = f.ungated().read(f.principal, SESSION, Mode.SYNTHETIC);
        var failure = assertThrows(SchedulerContractException.class,
                () -> OracleStage05DraftProjection.project(ungated, supplement(f, s -> {})));
        assertEquals("DATA_INCOMPLETE", failure.status());
        assertEquals("SELECTION_EVIDENCE_MISSING", failure.code());
    }

    @Test void templateMustCarryTheReconciledDemandCommitmentForTheExecutionPath() throws IOException {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        var execution = f.gated().read(f.principal, SESSION, Mode.SYNTHETIC);
        var altered = supplement(f, s -> source(s, "demands").put("contentHash", "e".repeat(64)));
        var failure = assertThrows(SchedulerContractException.class,
                () -> OracleStage05DraftProjection.project(execution, altered));
        assertEquals("STALE_SNAPSHOT", failure.status());
        assertEquals("SOURCE_CONTENT_CHANGED", failure.code());
    }

    @Test void neverProjectsAFixedOccupancyForANotSelectedOccurrence() throws IOException {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        Consumer<ObjectNode> manualOnDeclined = s -> ((ArrayNode) s.at("/payload/facts/fixedOccupancies")).addObject()
                .put("taskId", REPEATED).put("offeringId", "62").put("startSec", 100).put("endSec", 120)
                .put("lockKind", "MANUAL");
        reject(f, manualOnDeclined, "FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");

        var g = new OracleExecutionDemandWiringTest.Fixture();
        var execution = g.gated().read(g.principal, SESSION, Mode.SYNTHETIC);
        var failure = assertThrows(SchedulerContractException.class,
                () -> OracleStage05DraftProjection.project(execution, supplement(g, manualOnDeclined)));
        assertEquals("FIXED_ASSIGNMENT_CONFLICT", failure.status());

        var h = new OracleExecutionDemandWiringTest.Fixture();
        var supplement = supplement(h, s -> {});
        var onDeclined = new Supplement(supplement.template(), (facts, tasks) -> {
            var constraints = JSON.createArrayNode();
            constraints.addObject().put("fromTaskId", FIRST).put("toTaskId", REPEATED).put("fromAnchor", "END")
                    .put("toAnchor", "START").put("minLagSec", 10).put("maxLagSec", 120);
            return constraints;
        }, supplement.availability(), supplement.baselineAssignments(), supplement.visitDueSec());
        rejectWith(h, onDeclined, "INPUT_INVALID", "CONSTRAINT_ON_UNSELECTED_TASK");
    }

    @Test void refusesMissingSelectionOrTrustedSupplement() throws IOException {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        var facts = facts(f);
        var demand = reconciled(f);
        var supplement = supplement(f, s -> {});
        assertRefused("DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING",
                () -> OracleStage05DraftProjection.project(facts, null, supplement));
        var partial = new LinkedHashMap<>(demand.selection());
        partial.remove(REPEATED);
        assertRefused("DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING", () -> OracleStage05DraftProjection.project(facts,
                new OracleDemandSelectionReconciler.Result("1", demand.digest(), partial, 2), supplement));
        var extra = new LinkedHashMap<>(demand.selection());
        extra.put("9007199254740999", "SELECTED");
        assertRefused("INPUT_INVALID", "TASK_DEMAND_MISMATCH", () -> OracleStage05DraftProjection.project(facts,
                new OracleDemandSelectionReconciler.Result("1", demand.digest(), extra, 4), supplement));
        assertRefused("DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING",
                () -> OracleStage05DraftProjection.project(facts, demand, null));
        assertRefused("POLICY_UNRESOLVED", "RULE_EXPANSION_UNRESOLVED", () -> OracleStage05DraftProjection.project(
                facts, demand, new Supplement(supplement.template(), null, supplement.availability(),
                        supplement.baselineAssignments(), supplement.visitDueSec())));
        assertRefused("POLICY_UNRESOLVED", "DEPARTURE_POLICY_UNRESOLVED", () -> OracleStage05DraftProjection.project(
                facts, demand, new Supplement(supplement.template(), supplement.rules(), (visit, observed) -> null,
                        supplement.baselineAssignments(), supplement.visitDueSec())));
        assertRefused("DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING", () -> OracleStage05DraftProjection.project(
                facts, demand, new Supplement(supplement.template(), supplement.rules(), supplement.availability(),
                        null, supplement.visitDueSec())));
        reject(f, s -> ((ObjectNode) s.at("/payload/facts")).put("dataClass", "FORMAL"),
                "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
    }

    @Test void refusesUnapprovedPoliciesAndAmbiguousOrInvalidRows() throws IOException {
        var range = new OracleExecutionDemandWiringTest.Fixture();
        range.travel.set(0, range.edge("81", "82", 5, 9));
        reject(range, s -> {}, "POLICY_UNRESOLVED", "TRAVEL_SELECTION_UNRESOLVED");

        var twoLocations = new OracleExecutionDemandWiringTest.Fixture();
        twoLocations.visitEvents.add(new LinkedHashMap<>(Map.of("VISIT_EVENT_ID", n("54"), "RULESET_ID", n("5"),
                "VISIT_ID", n("42"), "EVENT_TYPE", "LOCATION_OBSERVED", "OCCURRED_AT", time(30), "LOCATION_ID", n("82"))));
        reject(twoLocations, s -> {}, "POLICY_UNRESOLVED", "OBSERVATION_POLICY_UNRESOLVED");

        var noLocation = new OracleExecutionDemandWiringTest.Fixture();
        noLocation.visitEvents.clear();
        reject(noLocation, s -> {}, "DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_MISSING");

        var beyondHorizon = new OracleExecutionDemandWiringTest.Fixture();
        beyondHorizon.offerWindows.set(2, beyondHorizon.window("61", "BLOCK", 170, 190));
        reject(beyondHorizon, s -> {}, "INPUT_INVALID", "TIME_WINDOW_INVALID");

        var foreignBlock = new OracleExecutionDemandWiringTest.Fixture();
        foreignBlock.offerWindows.set(1, foreignBlock.window("62", "ALLOW", 0, 70));
        reject(foreignBlock, s -> {}, "INPUT_INVALID", "OFFER_WINDOW_INVALID");

        var overlap = new OracleExecutionDemandWiringTest.Fixture();
        overlap.offerWindows.add(overlap.window("61", "ALLOW", 100, 150));
        reject(overlap, s -> {}, "INPUT_INVALID", "OFFER_WINDOW_INVALID");

        var lateTask = new OracleExecutionDemandWiringTest.Fixture();
        lateTask.visit.put("DUE_AT", time(181));
        reject(lateTask, s -> {}, "INPUT_INVALID", "TIME_WINDOW_INVALID");

        var subSecond = new OracleExecutionDemandWiringTest.Fixture();
        subSecond.visit.put("RELEASE_AT", "2026-11-21T08:00:02.500000+08:00");
        var failure = assertThrows(SchedulerContractException.class, () -> OracleStage05DraftProjection.project(
                facts(subSecond), reconciled(subSecond), supplement(subSecond, s -> {})));
        assertEquals("TIME_PRECISION_UNSUPPORTED", failure.code());

        var badRequired = new OracleExecutionDemandWiringTest.Fixture();
        var demand = reconciled(badRequired);
        badRequired.tasks.get(1).put("REQUIRED", "MAYBE");
        assertRefused("INPUT_INVALID", "TASK_REQUIRED_INVALID", () -> OracleStage05DraftProjection.project(
                facts(badRequired), demand, supplement(badRequired, s -> {})));
    }

    // --- 06D-2 B: SYNTHETIC_TEST_ONLY policies -------------------------------------------------------------------

    @Test void syntheticMaxTravelSelectsTheMaximumOfTheApprovedRangeOnlyWhenEnabled() throws IOException {
        var range = new OracleExecutionDemandWiringTest.Fixture();
        range.travel.set(0, range.edge("81", "82", 5, 9));
        // Default (formal) supplement: a range is still an unresolved policy.
        reject(range, s -> {}, "POLICY_UNRESOLVED", "TRAVEL_SELECTION_UNRESOLVED");
        rejectWith(range, with(supplement(range, s -> {}), TravelSelection.NONE, EndedTaskWindow.REQUIRED),
                "POLICY_UNRESOLVED", "TRAVEL_SELECTION_UNRESOLVED");

        var request = OracleStage05DraftProjection.project(facts(range), reconciled(range),
                with(supplement(range, s -> {}), TravelSelection.SYNTHETIC_MAX, EndedTaskWindow.REQUIRED));
        var edges = request.at("/payload/facts/travelEdges");
        assertEquals(2, edges.size());
        assertEquals(9, edges.get(0).path("selectedSec").intValue(), "C2: the maximum of the approved range");
        assertEquals(13, edges.get(1).path("selectedSec").intValue(), "an exact edge keeps its single value");
        assertNotNull(OracleStage05DraftProjection.prepare(request));

        var inverted = new OracleExecutionDemandWiringTest.Fixture();
        inverted.travel.set(0, inverted.edge("81", "82", 9, 5));
        rejectWith(inverted, with(supplement(inverted, s -> {}), TravelSelection.SYNTHETIC_MAX, EndedTaskWindow.REQUIRED),
                "INPUT_INVALID", "TRAVEL_EDGE_INVALID");
        var negative = new OracleExecutionDemandWiringTest.Fixture();
        negative.travel.set(0, negative.edge("81", "82", -1, 5));
        rejectWith(negative, with(supplement(negative, s -> {}), TravelSelection.SYNTHETIC_MAX, EndedTaskWindow.REQUIRED),
                "INPUT_INVALID", "TRAVEL_EDGE_INVALID");

        // The policy never makes a FORMAL draft acceptable.
        var formal = new OracleExecutionDemandWiringTest.Fixture();
        formal.travel.set(0, formal.edge("81", "82", 5, 9));
        var formalSupplement = with(supplement(formal, s -> ((ObjectNode) s.at("/payload/facts")).put("dataClass", "FORMAL")),
                TravelSelection.SYNTHETIC_MAX, EndedTaskWindow.REQUIRED);
        assertThrows(SchedulerContractException.class, () -> OracleStage05DraftProjection.project(
                facts(formal), reconciled(formal), formalSupplement));
    }

    @Test void aCompletedTaskWithVerifiedHistoryUsesItsActualIntervalOnlyUnderTheSyntheticPolicy() throws IOException {
        var f = completedFirst();
        var execution = f.gated().read(f.principal, SESSION, Mode.SYNTHETIC);

        // Strict default: the completed task has no Oracle window, so the draft stays incomplete.
        var strict = assertThrows(SchedulerContractException.class,
                () -> OracleStage05DraftProjection.project(execution, supplement(f, s -> {})));
        assertEquals("TASK_EVIDENCE_MISSING", strict.code());

        var request = OracleStage05DraftProjection.project(execution,
                with(supplement(f, s -> {}), TravelSelection.NONE, EndedTaskWindow.SYNTHETIC_VERIFIED_HISTORY));
        var first = task(request, FIRST);
        assertEquals("COMPLETED", first.path("status").textValue());
        assertEquals(20, first.path("earliestSec").intValue());
        assertEquals(35, first.path("latestEndSec").intValue());
        var second = task(request, SECOND);
        assertEquals(42, second.path("earliestSec").intValue(), "PENDING keeps its Oracle window");
        assertEquals(175, second.path("latestEndSec").intValue());
        assertEquals(0, request.at("/payload/facts/fixedOccupancies").size());
        assertEquals(35, observation(request, FIRST).path("actualEndSec").intValue());
        assertNotNull(OracleStage05DraftProjection.prepare(request));

        // The Facts-only path has no verified history: the flag cannot fill the window there.
        var facts = execution.facts();
        var demand = reconciled(f);
        assertRefused("DATA_INCOMPLETE", "TASK_EVIDENCE_MISSING", () -> OracleStage05DraftProjection.project(facts,
                demand, with(supplement(f, s -> {}), TravelSelection.NONE, EndedTaskWindow.SYNTHETIC_VERIFIED_HISTORY)));
    }

    @Test void theEndedTaskPolicyNeverRelaxesPendingOrInProgressTasksOrOverridesAnOracleWindow() throws IOException {
        var policy = (java.util.function.Function<OracleExecutionDemandWiringTest.Fixture, Supplement>) fx -> {
            try {
                return with(supplement(fx, s -> {}), TravelSelection.NONE, EndedTaskWindow.SYNTHETIC_VERIFIED_HISTORY);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };

        var pending = new OracleExecutionDemandWiringTest.Fixture();
        pending.window(1, null, null);
        pending.pin();
        var pendingRead = pending.gated().read(pending.principal, SESSION, Mode.SYNTHETIC);
        assertRefused("DATA_INCOMPLETE", "TASK_EVIDENCE_MISSING",
                () -> OracleStage05DraftProjection.project(pendingRead, policy.apply(pending)));

        var running = new OracleExecutionDemandWiringTest.Fixture();
        running.window(0, null, null);
        running.pin();
        var runningRead = running.gated().read(running.principal, SESSION, Mode.SYNTHETIC);
        assertRefused("DATA_INCOMPLETE", "TASK_EVIDENCE_MISSING",
                () -> OracleStage05DraftProjection.project(runningRead, policy.apply(running)));

        var windowed = completedFirst();
        windowed.window(0, time(2), time(60));
        windowed.pin();
        var windowedRead = windowed.gated().read(windowed.principal, SESSION, Mode.SYNTHETIC);
        var request = OracleStage05DraftProjection.project(windowedRead, policy.apply(windowed));
        assertEquals(2, task(request, FIRST).path("earliestSec").intValue(), "an Oracle window always wins");
        assertEquals(60, task(request, FIRST).path("latestEndSec").intValue());
    }

    @Test void aCompletedTaskWithoutCorroboratedHistoryIsRefusedBeforeAnyWindowIsDerived() throws IOException {
        var f = completedFirst();
        f.events.removeIf(row -> "TASK_COMPLETED".equals(row.get("EVENT_TYPE")));
        f.pin();
        var failure = assertThrows(SchedulerContractException.class,
                () -> f.gated().read(f.principal, SESSION, Mode.SYNTHETIC));
        assertEquals("EXECUTION_HISTORY_MISSING", failure.code());
    }

    /** The fixture with FIRST completed in [20, 35): no Oracle window, verified attempt, events and COMPLETED_AT. */
    private static OracleExecutionDemandWiringTest.Fixture completedFirst() {
        var f = new OracleExecutionDemandWiringTest.Fixture();
        var task = f.tasks.get(0);
        task.put("STATUS", "COMPLETED");
        task.put("COMPLETED_AT", time(35));
        f.window(0, null, null);
        var attempt = f.attempts.get(0);
        attempt.put("STATUS", "COMPLETED");
        attempt.put("ENDED_AT", time(35));
        String attemptId = attempt.get("EXECUTION_ID").toString();
        f.events.add(f.event("56", attemptId, FIRST, "TASK_COMPLETED", time(35), time(36)));
        f.estimates.clear();
        f.pin();
        return f;
    }

    private static Supplement with(Supplement s, TravelSelection travel, EndedTaskWindow ended) {
        return new Supplement(s.template(), s.rules(), s.availability(), s.baselineAssignments(), s.visitDueSec(),
                travel, ended);
    }

    private static com.fasterxml.jackson.databind.JsonNode task(ObjectNode request, String id) {
        for (var row : request.at("/payload/facts/tasks")) if (id.equals(row.path("taskId").textValue())) return row;
        return fail("no task " + id);
    }

    private static com.fasterxml.jackson.databind.JsonNode observation(ObjectNode request, String id) {
        for (var row : request.at("/payload/facts/observations/tasks")) {
            if (id.equals(row.path("taskId").textValue())) return row;
        }
        return fail("no observation " + id);
    }

    // --- helpers -------------------------------------------------------------------------------------------------

    private static OracleSchedulingReadRepository.Facts facts(OracleExecutionDemandWiringTest.Fixture f) {
        var read = f.repository.readExecution(SESSION, versionOf(f), Map.of(PATIENT, ALIAS));
        return read.base().facts().orElseThrow(() -> new AssertionError(read.base().issues().toString()));
    }

    private static OracleSchedulingReadRepository.Version versionOf(OracleExecutionDemandWiringTest.Fixture f) {
        return new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "13", "3");
    }

    /** The real 06D-6A reconciler over the same Facts, pinned to the fixture's synthetic demand evidence. */
    private static OracleDemandSelectionReconciler.Result reconciled(OracleExecutionDemandWiringTest.Fixture f) {
        var evidence = f.evidence(f.principal, OracleExecutionSnapshotService.PURPOSE, SESSION).orElseThrow();
        return f.reconciler().reconcile(facts(f), new OracleDemandSelectionReconciler.Request(evidence.aliases(),
                f.entries, evidence.manifest().sources().get("demands")));
    }

    /** 06D-1 synthetic supplement, with the template's source rows bound to this fixture's synthetic proofs. */
    private static Supplement supplement(OracleExecutionDemandWiringTest.Fixture f, Consumer<ObjectNode> change)
            throws IOException {
        var supplement = OracleDynamicProjectionFixture.gatedSupplement(f);
        change.accept(supplement.template());
        return supplement;
    }

    private static void reject(OracleExecutionDemandWiringTest.Fixture f, Consumer<ObjectNode> change,
                               String status, String code) throws IOException {
        rejectWith(f, supplement(f, change), status, code);
    }

    private static void rejectWith(OracleExecutionDemandWiringTest.Fixture f, Supplement supplement,
                                   String status, String code) {
        var facts = facts(f);
        var demand = reconciled(f);
        assertRefused(status, code, () -> OracleStage05DraftProjection.project(facts, demand, supplement));
    }

    private static void assertRefused(String status, String code, org.junit.jupiter.api.function.Executable call) {
        var failure = assertThrows(SchedulerContractException.class, call);
        assertEquals(status, failure.status(), () -> "code=" + failure.code() + " path=" + failure.path());
        assertEquals(code, failure.code());
    }

    private static java.math.BigDecimal n(String value) { return new java.math.BigDecimal(value); }

    private static String time(int second) {
        return java.time.OffsetDateTime.parse("2026-11-21T08:00:00+08:00").plusSeconds(second)
                .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx"));
    }
}
