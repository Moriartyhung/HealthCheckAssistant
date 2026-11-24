package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.oracle.OracleStage05DraftProjection.Supplement;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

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
        var base = OracleDynamicProjectionFixture.supplement();
        var template = base.template();
        source(template, "executions").put("sourceRef", "SYN-executions").put("contentHash", f.executionDigest)
                .put("revocationRef", f.executionRevisionLabel);
        source(template, "demands").put("contentHash", f.demandDigest);
        change.accept(template);
        return new Supplement(template, base.rules(), base.availability(), base.baselineAssignments(), base.visitDueSec());
    }

    private static ObjectNode source(JsonNode template, String kind) {
        for (var row : template.at("/payload/facts/sources")) {
            if (kind.equals(row.path("kind").textValue())) return (ObjectNode) row;
        }
        return fail("template has no " + kind + " source row");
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
