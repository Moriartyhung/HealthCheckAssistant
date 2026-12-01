package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.healthcheckassistant.v2.scheduling.oracle.Synthetic501World.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 06D-2 (second round): 904400501 with patients P01 and P02 under the synthetic policies approved 2026-12-01 15:14 —
 * OBS-SYN-501-R2 (1800 s), completed-task history range, TERM-SYN-501-R1 for SKIPPED task 704 and the re-plan
 * precondition of POLICY-SYN-501-R2. Offline: the Oracle side is the in-memory copy in {@link Synthetic501World}.
 *
 * <p>The Oracle rows have no same-location travel row (L1-L1, L2-L2), which the Stage 05 route model needs for P02.
 * TRAVEL-SYN-501-R2-PROPOSED (0 s) is <b>not approved</b>: it is refused by default and used only where a test opts in
 * and says so.</p>
 */
class SyntheticSnapshot501FullScopeTest {

    @Test void fullScopeDraftKeepsHistoryActualTerminationAndOnlyReplansTask703() throws Exception {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, false);
        var snapshot = w.assembler().assemble(w.principal, Mode.SYNTHETIC);
        var request = JSON.readTree(snapshot.prepared());
        var facts = request.at("/payload/facts");

        assertEquals(4, facts.path("tasks").size());
        assertWindow(facts, BASE_TASK, "COMPLETED", "SELECTED", 660, 960);
        assertWindow(facts, FOLLOW_TASK, "IN_PROGRESS", "SELECTED", 1020, 6300);
        assertWindow(facts, P02_BASE, "PENDING", "SELECTED", 1020, 6300);
        assertWindow(facts, P02_AUX, "SKIPPED", "NOT_SELECTED", 480, 480);
        assertEquals(Map.of(BASE_TASK, "VERIFIED_EXECUTION_HISTORY", P02_AUX, "VERIFIED_TERMINATION_POINT"),
                snapshot.derivedWindows(), "derived ranges are labelled, never presented as allowed exam windows");

        // 701 completed history, 702 ACTUAL [1200,1800), 704 termination evidence kept as SKIPPED.
        var done = observation(facts, BASE_TASK);
        assertEquals(List.of(660, 960), List.of(done.path("actualStartSec").intValue(), done.path("actualEndSec").intValue()));
        var fixed = facts.path("fixedOccupancies");
        assertEquals(1, fixed.size());
        assertEquals(List.of(FOLLOW_TASK, "904400313", "ACTUAL", "1200", "1800"), List.of(fixed.get(0).path("taskId").textValue(),
                fixed.get(0).path("offeringId").textValue(), fixed.get(0).path("lockKind").textValue(),
                fixed.get(0).path("startSec").asText(), fixed.get(0).path("endSec").asText()));
        var skipped = observation(facts, P02_AUX);
        assertEquals("SYN-AUX-NOT-SELECTED", skipped.path("reason").textValue());
        assertEquals(480, skipped.path("observedAtSec").intValue());
        assertTrue(skipped.path("attemptId").isNull() && skipped.path("actualStartSec").isNull()
                && skipped.path("actualEndSec").isNull());

        // Only 703 is a candidate: completed, running and skipped tasks never re-enter the solve.
        var candidateTasks = new TreeSet<String>();
        for (var row : request.at("/payload/candidates")) candidateTasks.add(row.path("taskId").textValue());
        assertEquals(Set.of(P02_BASE), candidateTasks);
        assertEquals(2, facts.at("/observations/visits").size());
        assertEquals(1, facts.path("constraints").size(), "P02 has no FOLLOW task, so no edge");
        assertEquals(2, facts.path("travelEdges").size(), "no same-location edge without the proposed policy");

        // Three hashes; eleven bound sources; nothing out of scope; no proposed source used.
        assertEquals(SchedulerContractHashes.hash(request.at("/payload/baseline/assignments")), snapshot.baselineResultHash());
        assertEquals(SchedulerContractHashes.inputHash(request), snapshot.inputHash());
        assertEquals(request.path("snapshotHash").textValue(), snapshot.snapshotHash());
        assertEquals(SchedulerContractHashes.hash(facts.path("revisionVector")), snapshot.revisionHash());
        assertEquals(11, facts.path("sources").size());
        assertEquals(List.of("2", "2", "2", "2"), List.of(facts.at("/revisionVector/scope").textValue(),
                facts.at("/revisionVector/demands").textValue(), facts.at("/revisionVector/executions").textValue(),
                facts.at("/revisionVector/observations").textValue()));
        assertEquals(0, snapshot.baselineOutOfScope());
        assertTrue(snapshot.proposedKinds().isEmpty());
        System.out.println("SYN501_FULL_SCOPE_DRAFT|PASS|snapshotHash=" + snapshot.snapshotHash() + "|inputHash="
                + snapshot.inputHash() + "|baselineResultHash=" + snapshot.baselineResultHash());
    }

    @Test void theProposedSameLocationTravelIsRefusedUnlessExplicitlyAllowed() throws Exception {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        assertRefused("POLICY_UNRESOLVED", "SOURCE_UNAPPROVED", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
        var snapshot = w.assembler(true).assemble(w.principal, Mode.SYNTHETIC);
        assertEquals(List.of("travel"), snapshot.proposedKinds());
        var edges = JSON.readTree(snapshot.prepared()).at("/payload/facts/travelEdges");
        assertEquals(4, edges.size());
        int self = 0;
        for (var edge : edges) {
            if (edge.path("fromLocationId").equals(edge.path("toLocationId"))) {
                self++;
                assertEquals(0, edge.path("selectedSec").intValue());
            }
        }
        assertEquals(2, self);
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void solveWithApprovedSourcesOnlyAndWithTheProposedSameLocationTravel() {
        var approved = Synthetic501World.offline(Profile.FULL_R2, true, false);
        var a = approved.assembler();
        var only = a.assemble(approved.principal, Mode.SYNTHETIC);
        var refused = new DynamicReplanFlow(python()).solve(only.prepared(), a.live(only), Duration.ofSeconds(12));
        System.out.println("SYN501_FULL_SOLVE_APPROVED_ONLY|" + refused.outcome() + "|" + refused.solverStatus() + "|"
                + refused.javaValidation() + "|" + refused.publicationStatus() + "|" + refused.terminationReason());
        // Without a same-location edge the route model has no L2->L2 travel for P02: no candidate plan is produced.
        assertNotEquals("CANDIDATE_READY", refused.outcome());
        assertEquals("NOT_PUBLISHED", refused.publicationStatus());

        var proposed = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var p = proposed.assembler(true);
        var snapshot = p.assemble(proposed.principal, Mode.SYNTHETIC);
        var result = new DynamicReplanFlow(python()).solve(snapshot.prepared(), p.live(snapshot), Duration.ofSeconds(12));
        System.out.println("SYN501_FULL_SOLVE_WITH_PROPOSED_TRAVEL|" + result.outcome() + "|" + result.solverStatus() + "|"
                + result.javaValidation() + "|" + result.publicationStatus() + "|" + result.terminationReason());
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(2, result.assignments().size());
        for (var row : result.assignments()) {
            System.out.println("SYN501_FULL_ASSIGNMENT|" + row.taskId() + "|" + row.offeringId() + "|" + row.startSec()
                    + "|" + row.endSec() + "|" + row.lockKind());
            if (FOLLOW_TASK.equals(row.taskId())) {
                assertEquals(List.of("904400313", "ACTUAL", "1200", "1800"), List.of(row.offeringId(), row.lockKind(),
                        String.valueOf(row.startSec()), String.valueOf(row.endSec())));
            } else {
                assertEquals(P02_BASE, row.taskId());
                assertTrue(row.startSec() >= 1320, "nothing is planned before the 08:22 capture");
            }
        }
    }

    // ------------------------------------------------------------------ refusals for the approved policies

    @Test void a704WithoutTerminationEvidenceIsRefused() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, false);
        w.publish("executions", "3", w.executions(JSON.createObjectNode()), at("08:00:00"), ESTIMATE_END);
        assertRefused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
    }

    @Test void skippedIsNeverTreatedAsCompleted() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, false);
        var completed = w.terminations();
        ((ObjectNode) completed.path(P02_AUX)).put("state", "COMPLETED");
        w.publish("executions", "3", w.executions(completed), at("08:00:00"), ESTIMATE_END);
        assertRefused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
    }

    @Test void withoutTheTerminationWindowPolicy704StaysRefused() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, false);
        w.publish("policy", "3", w.policy().put("terminatedTaskWindow", "REQUIRED"));
        assertRefused("DATA_INCOMPLETE", "TASK_EVIDENCE_MISSING", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
    }

    @Test void task703ReplansOnlyWhenThePreconditionPolicyAllowsAndHolds() {
        var noPolicy = Synthetic501World.offline(Profile.FULL_R2, true, false);
        var policy = noPolicy.policy();
        policy.remove("replanPrecondition");
        noPolicy.publish("policy", "3", policy);
        assertRefused("POLICY_UNRESOLVED", "REPLAN_PRECONDITION_UNRESOLVED",
                () -> noPolicy.assembler().assemble(noPolicy.principal, Mode.SYNTHETIC));

        var notArrived = Synthetic501World.offline(Profile.FULL_R2, true, false);
        notArrived.p02Arrived = false;
        assertRefused("DATA_INCOMPLETE", "REPLAN_PRECONDITION_UNMET",
                () -> notArrived.assembler().assemble(notArrived.principal, Mode.SYNTHETIC));
    }

    @Test void observationVersionsAreSeparateAndTheEstimateValidityIsUnchanged() {
        // OBS-SYN-501-R1 (900 s) is not overwritten: still refuses the 08:22 capture.
        var first = Synthetic501World.offline(Profile.FULL_R2, false, false);
        assertRefused("DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_EXPIRED",
                () -> first.assembler().assemble(first.principal, Mode.SYNTHETIC));
        // OBS-SYN-501-R2 (1800 s) at the last second the EST-SYN-501-R1 estimate (08:24, unchanged) still allows.
        var last = Synthetic501World.offline(Profile.FULL_R2, true, false);
        last.clock.set(ESTIMATE_END.minusSeconds(1));
        assertNotNull(last.assembler().assemble(last.principal, Mode.SYNTHETIC));
        var after = Synthetic501World.offline(Profile.FULL_R2, true, false);
        after.clock.set(ESTIMATE_END);
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE", () -> after.assembler().assemble(after.principal, Mode.SYNTHETIC));
    }

    @Test void observationValidityBoundaryIsHalfOpen() {
        var draft = JSON.createObjectNode();
        draft.putObject("payload").putObject("facts").putObject("observations").putArray("visits")
                .addObject().put("visitId", VISIT1).put("observedAtSec", 360);
        // 1800 s (R2): 08:06 + 30 min -> usable through 08:35:59, refused from 08:36.
        SyntheticSnapshotAssembler.requireObservationsActive(draft, 1800, 2159);
        assertRefused("DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_EXPIRED",
                () -> SyntheticSnapshotAssembler.requireObservationsActive(draft, 1800, 2160));
        // 900 s (R1): usable through 08:20:59, refused from 08:21.
        SyntheticSnapshotAssembler.requireObservationsActive(draft, 900, 1259);
        assertRefused("DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_EXPIRED",
                () -> SyntheticSnapshotAssembler.requireObservationsActive(draft, 900, 1260));
        assertRefused("POLICY_UNRESOLVED", "OBSERVATION_POLICY_UNRESOLVED",
                () -> SyntheticSnapshotAssembler.requireObservationsActive(draft, 0, 0));
    }

    @Test void versionChangeRevocationAbaMissingAndFormalAreRefusedInTheFullScope() {
        var changed = Synthetic501World.offline(Profile.FULL_R2, true, false);
        changed.onExecutionRead = () -> changed.publish("observations", "3", changed.content("OBS-SYN-501-R3").put("validitySec", 1800));
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> changed.assembler().assemble(changed.principal, Mode.SYNTHETIC));

        var revoked = Synthetic501World.offline(Profile.FULL_R2, true, false);
        revoked.onExecutionRead = () -> revoked.registry.revoke("scope", "SYN-REVOKED-FOR-TEST");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> revoked.assembler().assemble(revoked.principal, Mode.SYNTHETIC));

        var aba = Synthetic501World.offline(Profile.FULL_R2, true, false);
        aba.onExecutionRead = () -> {
            var original = (ObjectNode) aba.registry.content(aba.registry.current("policy"));
            aba.publish("policy", "3", aba.policy().put("specRef", "POLICY-SYN-501-R3"));
            aba.publish("policy", "2", original);
        };
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> aba.assembler().assemble(aba.principal, Mode.SYNTHETIC));

        var missing = Synthetic501World.offline(Profile.FULL_R2, true, false, "demands");
        assertRefused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", () -> missing.assembler().assemble(missing.principal, Mode.SYNTHETIC));

        var formal = Synthetic501World.offline(Profile.FULL_R2, true, false);
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE", () -> formal.assembler(true).assemble(formal.principal, Mode.FORMAL));
        assertEquals(0, formal.transactions);
    }

    // ------------------------------------------------------------------ helpers

    static PythonSubprocessSolverAdapter python() {
        return PythonSubprocessSolverAdapter.isolatedScript(Path.of(System.getProperty("scheduler.dynamic.python")),
                Path.of("../scheduler-offline"), Path.of("dynamic_replan.py"), null,
                new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
    }

    static void assertWindow(JsonNode facts, String id, String status, String decision, int earliest, int latest) {
        var task = task(facts, id);
        assertEquals(List.of(status, decision, String.valueOf(earliest), String.valueOf(latest)),
                List.of(task.path("status").textValue(), task.path("selectionDecision").textValue(),
                        task.path("earliestSec").asText(), task.path("latestEndSec").asText()), id);
    }

    static JsonNode task(JsonNode facts, String id) {
        for (var row : facts.path("tasks")) if (id.equals(row.path("taskId").textValue())) return row;
        return fail("no task " + id);
    }

    static JsonNode observation(JsonNode facts, String id) {
        for (var row : facts.at("/observations/tasks")) if (id.equals(row.path("taskId").textValue())) return row;
        return fail("no observation " + id);
    }

    static void assertRefused(String status, String code, org.junit.jupiter.api.function.Executable call) {
        var failure = assertThrows(SchedulerContractException.class, call);
        assertEquals(status, failure.status(), () -> "code=" + failure.code() + " path=" + failure.path());
        assertEquals(code, failure.code(), () -> "status=" + failure.status() + " path=" + failure.path());
    }
}
