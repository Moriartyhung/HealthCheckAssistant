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
 * <p>The Oracle rows have no same-location travel row (L1-L1, L2-L2), which the Stage 05 route model needs for P02;
 * TRAVEL-SYN-501-R2 (0 s, approved 2026-12-01 15:40, SYNTHETIC_TEST_ONLY) supplies it. TRAVEL-SYN-501-R1 alone is kept
 * as a regression case that cannot be solved.</p>
 */
class SyntheticSnapshot501FullScopeTest {

    @Test void fullScopeDraftKeepsHistoryActualTerminationAndOnlyReplansTask703() throws Exception {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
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
        assertEquals(4, facts.path("travelEdges").size(), "2 Oracle edges + 2 approved same-location edges");
        assertEquals("2", facts.at("/revisionVector/travel").textValue());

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

    @Test void sameLocationTravelIsAddedOnlyByTheApprovedVersionAndNeverOverOracleRows() throws Exception {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var snapshot = w.assembler().assemble(w.principal, Mode.SYNTHETIC);
        assertTrue(snapshot.proposedKinds().isEmpty());
        int self = 0;
        for (var edge : JSON.readTree(snapshot.prepared()).at("/payload/facts/travelEdges")) {
            if (edge.path("fromLocationId").equals(edge.path("toLocationId"))) {
                self++;
                assertEquals(0, edge.path("selectedSec").intValue());
            } else {
                int expected = "904400201".equals(edge.path("fromLocationId").textValue()) ? 60 : 70;
                assertEquals(expected, edge.path("selectedSec").intValue(), "Oracle edges keep the C2 maximum");
            }
        }
        assertEquals(2, self);

        var r1 = Synthetic501World.offline(Profile.FULL_R2, true, false);
        var only = r1.assembler().assemble(r1.principal, Mode.SYNTHETIC);
        assertEquals(2, JSON.readTree(only.prepared()).at("/payload/facts/travelEdges").size());
    }

    @Test void aProposedContentIsStillRefusedUnlessExplicitlyAllowed() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        w.publish("policy", "3", w.policy().put("specRef", "POLICY-SYN-501-R3-PROPOSED")
                .put("status", SyntheticSnapshotAssembler.PROPOSED));
        assertRefused("POLICY_UNRESOLVED", "SOURCE_UNAPPROVED", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
        assertEquals(List.of("policy"), w.assembler(true).assemble(w.principal, Mode.SYNTHETIC).proposedKinds());
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void approvedSourcesOnlySolveP01AndP02WithJavaVerification() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var a = w.assembler();
        var snapshot = a.assemble(w.principal, Mode.SYNTHETIC);
        assertTrue(snapshot.proposedKinds().isEmpty());
        var result = new DynamicReplanFlow(python()).solve(snapshot.prepared(), a.live(snapshot), Duration.ofSeconds(12));
        System.out.println("SYN501_FULL_SOLVE_APPROVED|" + result.outcome() + "|" + result.solverStatus() + "|"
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

        // Regression: TRAVEL-SYN-501-R1 alone has no same-location edge and is still refused by the solver contract.
        var r1 = Synthetic501World.offline(Profile.FULL_R2, true, false);
        var b = r1.assembler();
        var only = b.assemble(r1.principal, Mode.SYNTHETIC);
        var refused = new DynamicReplanFlow(python()).solve(only.prepared(), b.live(only), Duration.ofSeconds(12));
        assertEquals("DATA_INCOMPLETE", refused.outcome());
        assertEquals("NOT_PUBLISHED", refused.publicationStatus());
    }

    /** Refusal-test fixtures: a lock that is not the baseline slot, and a lock that over-fills checkpoint CP2. */
    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void lockAndCapacityConflictsAreRefusedByTheContract() {
        var lock = Synthetic501World.offline(Profile.FULL_R2, true, true);
        lock.publish("locks", "9", lock.manualLock("LOCK-SYN-501-TEST-BASELINE-MISMATCH", P02_BASE, "904400311", 1320, 1620));
        var la = lock.assembler();
        var locked = la.assemble(lock.principal, Mode.SYNTHETIC);
        var lockResult = new DynamicReplanFlow(python()).solve(locked.prepared(), la.live(locked), Duration.ofSeconds(12));
        System.out.println("SYN501_LOCK_CONFLICT|" + lockResult.outcome() + "|" + lockResult.capacityConflict());
        assertEquals("FIXED_ASSIGNMENT_CONFLICT", lockResult.outcome());
        assertNull(lockResult.capacityConflict(), "CP1 has room; the conflict is the lock against the baseline slot");
        assertEquals("NOT_PUBLISHED", lockResult.publicationStatus());

        var capacity = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var baseline = capacity.baseline().put("specRef", "BASELINE-SYN-501-TEST-CAPACITY");
        ((ObjectNode) baseline.path("assignments").get(2)).put("offeringId", "904400312").put("startSec", 1320).put("endSec", 1740);
        capacity.publish("baseline", "9", baseline);
        capacity.publish("locks", "9", capacity.manualLock("LOCK-SYN-501-TEST-CAPACITY", P02_BASE, "904400312", 1320, 1740));
        var ca = capacity.assembler();
        var full = ca.assemble(capacity.principal, Mode.SYNTHETIC);
        var capResult = new DynamicReplanFlow(python()).solve(full.prepared(), ca.live(full), Duration.ofSeconds(12));
        System.out.println("SYN501_CAPACITY_CONFLICT|" + capResult.outcome() + "|" + capResult.capacityConflict());
        assertEquals("FIXED_ASSIGNMENT_CONFLICT", capResult.outcome());
        assertNotNull(capResult.capacityConflict());
        assertEquals("904400212", capResult.capacityConflict().checkpointId());
        assertEquals("NOT_PUBLISHED", capResult.publicationStatus());
    }

    @Test void crossScopeAccessIsRefusedBeforeAnyOracleRead() {
        // The registry scope names P01 and P02; the server-side boundary allows P01 only.
        var narrow = Synthetic501World.offline(Profile.FULL_R2, true, true);
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE",
                () -> narrow.assembler(narrow.resolver(Set.of(P01)), SESSION, false).assemble(narrow.principal, Mode.SYNTHETIC));
        assertEquals(0, narrow.transactions);
        // A scope token issued for another scopeRef.
        var other = Synthetic501World.offline(Profile.FULL_R2, true, true);
        other.registry.publish("scope", "SYN-SCOPE-AUTHORITY", "SYN-scope-502", "SYN-SCOPE-502", "3", other.scope(),
                at("08:00:00"), at("10:00:00"));
        assertRefused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", () -> other.assembler().assemble(other.principal, Mode.SYNTHETIC));
        assertEquals(0, other.transactions);
        // Another session with 904400501 evidence.
        var session = Synthetic501World.offline(Profile.FULL_R2, true, true);
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE",
                () -> session.assembler(session.resolver(Set.of(P01, P02)), "904400502", false).assemble(session.principal, Mode.SYNTHETIC));
        assertEquals(0, session.transactions);
    }

    @Test void scopeWithdrawnDuringTheReadIsRefused() {
        var revoked = Synthetic501World.offline(Profile.FULL_R2, true, true);
        revoked.onExecutionRead = () -> revoked.registry.revoke("scope", "SYN-SCOPE-WITHDRAWN");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> revoked.assembler().assemble(revoked.principal, Mode.SYNTHETIC));

        var narrowed = Synthetic501World.offline(Profile.FULL_R2, true, true);
        narrowed.onExecutionRead = () -> {
            var p01 = narrowed.content("SCOPE-SYN-501-R3").put("principal", PRINCIPAL);
            p01.putObject("subjects").put(P01, ALIAS1);
            narrowed.publish("scope", "3", p01);
        };
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", () -> narrowed.assembler().assemble(narrowed.principal, Mode.SYNTHETIC));

        var server = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var allowed = new boolean[]{true};
        com.healthcheckassistant.v2.visit.VisitScopeResolver withdrawable = caller -> allowed[0]
                ? server.resolver(Set.of(P01, P02)).resolve(caller) : java.util.Optional.empty();
        server.onExecutionRead = () -> allowed[0] = false;
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED",
                () -> server.assembler(withdrawable, SESSION, false).assemble(server.principal, Mode.SYNTHETIC));
    }

    // ------------------------------------------------------------------ full 11-kind proof, existing validator

    /** The contract's required dependency edges (OfflineEvidenceSnapshotValidator.REQUIRED_DEPENDENCY). */
    static final Map<String, String> REQUIRED_EDGES = Map.of("baseline", "session", "session", "scope",
            "ruleset", "session", "calendar", "session", "demands", "ruleset", "executions", "demands",
            "observations", "scope", "locks", "baseline", "travel", "ruleset", "policy", "ruleset");

    @Test void theFullElevenKindProofPassesTheExistingValidator() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var assembler = w.assembler();
        var pinned = assembler.assemble(w.principal, Mode.SYNTHETIC);
        var manifest = assembler.manifest(pinned);
        assertEquals(Set.copyOf(SyntheticSourceRegistry.KINDS), manifest.sources().keySet());
        var expectedMembers = Map.ofEntries(Map.entry("baseline", 3), Map.entry("session", 2), Map.entry("ruleset", 4),
                Map.entry("calendar", 7), Map.entry("demands", 4), Map.entry("executions", 4), Map.entry("observations", 2),
                Map.entry("locks", 0), Map.entry("travel", 4), Map.entry("policy", 2), Map.entry("scope", 2));
        for (var entry : manifest.sources().entrySet()) {
            String kind = entry.getKey();
            var evidence = entry.getValue();
            String edge = REQUIRED_EDGES.get(kind);
            assertEquals(edge == null ? Set.of() : Set.of(edge), evidence.dependencies().keySet(), kind);
            if (edge != null) {
                assertEquals(manifest.sources().get(edge).proof().revision(), evidence.dependencies().get(edge), kind);
            }
            assertTrue(evidence.coverage().complete(), kind);
            assertEquals(expectedMembers.get(kind).intValue(), evidence.coverage().memberCount(), kind);
            assertEquals(pinned.tokens().get(kind).revision(), evidence.proof().revision(), kind);
        }
        var receipt = assembler.validate(w.principal, pinned);
        assertEquals(pinned.snapshotHash(), receipt.snapshotHash());
        assertEquals(pinned.inputHash(), receipt.inputHash());
        assertEquals(pinned.revisionHash(), receipt.baseRevisionHash());
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void theExistingValidatorIntegratesWithStage05AndJavaVerification() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var assembler = w.assembler();
        var pinned = assembler.assemble(w.principal, Mode.SYNTHETIC);
        var result = assembler.integrate(w.principal, pinned, new DynamicReplanFlow(python()), Duration.ofSeconds(12));
        System.out.println("SYN501_FULL_PROOF_INTEGRATE|" + result.outcome() + "|" + result.javaValidation() + "|"
                + result.dataClass() + "|" + result.publicationStatus());
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("SYNTHETIC", result.dataClass());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(pinned.snapshotHash(), result.receipt().snapshotHash());
        assertEquals(pinned.inputHash(), result.receipt().inputHash());
    }

    @Test void aDependencyThatDoesNotMatchItsTargetRevisionIsRefused() {
        // SCOPE-SYN-501-R3 is issued; session and observations still declare their dependency on scope revision 2.
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        w.publish("scope", "3", w.scope().put("specRef", "SCOPE-SYN-501-R3"));
        var assembler = w.assembler();
        var pinned = assembler.assemble(w.principal, Mode.SYNTHETIC);
        assertRefused("STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED", () -> assembler.validate(w.principal, pinned));
    }

    @Test void aCoverageThatIsNotConfirmedIsRefused() {
        // The travel authority declares 3 edges; the snapshot holds 4 (2 Oracle + 2 same-location).
        var count = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var travel = count.sameLocationTravel().put("specRef", "TRAVEL-SYN-501-TEST-COVERAGE");
        travel.putObject("coverage").put("complete", true).put("members", 3);
        count.publish("travel", "3", travel);
        var a = count.assembler();
        var pinned = a.assemble(count.principal, Mode.SYNTHETIC);
        assertRefused("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED", () -> a.validate(count.principal, pinned));

        // The observation authority does not confirm its coverage as complete.
        var open = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var observations = open.content("OBS-SYN-501-TEST-COVERAGE").put("validitySec", 1800);
        observations.putObject("coverage").put("complete", false).put("members", 2);
        open.publish("observations", "3", observations);
        var b = open.assembler();
        var pinnedOpen = b.assemble(open.principal, Mode.SYNTHETIC);
        assertRefused("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED", () -> b.validate(open.principal, pinnedOpen));
    }

    // ------------------------------------------------------------------ refusals for the approved policies

    @Test void a704WithoutTerminationEvidenceIsRefused() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        w.publish("executions", "3", w.executions(JSON.createObjectNode()), at("08:00:00"), ESTIMATE_END);
        assertRefused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
    }

    @Test void skippedIsNeverTreatedAsCompleted() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var completed = w.terminations();
        ((ObjectNode) completed.path(P02_AUX)).put("state", "COMPLETED");
        w.publish("executions", "3", w.executions(completed), at("08:00:00"), ESTIMATE_END);
        assertRefused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
    }

    @Test void withoutTheTerminationWindowPolicy704StaysRefused() {
        var w = Synthetic501World.offline(Profile.FULL_R2, true, true);
        w.publish("policy", "3", w.policy().put("terminatedTaskWindow", "REQUIRED"));
        assertRefused("DATA_INCOMPLETE", "TASK_EVIDENCE_MISSING", () -> w.assembler().assemble(w.principal, Mode.SYNTHETIC));
    }

    @Test void task703ReplansOnlyWhenThePreconditionPolicyAllowsAndHolds() {
        var noPolicy = Synthetic501World.offline(Profile.FULL_R2, true, true);
        var policy = noPolicy.policy();
        policy.remove("replanPrecondition");
        noPolicy.publish("policy", "3", policy);
        assertRefused("POLICY_UNRESOLVED", "REPLAN_PRECONDITION_UNRESOLVED",
                () -> noPolicy.assembler().assemble(noPolicy.principal, Mode.SYNTHETIC));

        var notArrived = Synthetic501World.offline(Profile.FULL_R2, true, true);
        notArrived.p02Arrived = false;
        assertRefused("DATA_INCOMPLETE", "REPLAN_PRECONDITION_UNMET",
                () -> notArrived.assembler().assemble(notArrived.principal, Mode.SYNTHETIC));
    }

    @Test void observationVersionsAreSeparateAndTheEstimateValidityIsUnchanged() {
        // OBS-SYN-501-R1 (900 s) is not overwritten: still refuses the 08:22 capture.
        var first = Synthetic501World.offline(Profile.FULL_R2, false, true);
        assertRefused("DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_EXPIRED",
                () -> first.assembler().assemble(first.principal, Mode.SYNTHETIC));
        // OBS-SYN-501-R2 (1800 s) at the last second the EST-SYN-501-R1 estimate (08:24, unchanged) still allows.
        var last = Synthetic501World.offline(Profile.FULL_R2, true, true);
        last.clock.set(ESTIMATE_END.minusSeconds(1));
        assertNotNull(last.assembler().assemble(last.principal, Mode.SYNTHETIC));
        var after = Synthetic501World.offline(Profile.FULL_R2, true, true);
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
        var changed = Synthetic501World.offline(Profile.FULL_R2, true, true);
        changed.onExecutionRead = () -> changed.publish("observations", "3", changed.content("OBS-SYN-501-R3").put("validitySec", 1800));
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> changed.assembler().assemble(changed.principal, Mode.SYNTHETIC));

        var revoked = Synthetic501World.offline(Profile.FULL_R2, true, true);
        revoked.onExecutionRead = () -> revoked.registry.revoke("scope", "SYN-REVOKED-FOR-TEST");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> revoked.assembler().assemble(revoked.principal, Mode.SYNTHETIC));

        var aba = Synthetic501World.offline(Profile.FULL_R2, true, true);
        aba.onExecutionRead = () -> {
            var original = (ObjectNode) aba.registry.content(aba.registry.current("policy"));
            aba.publish("policy", "3", aba.policy().put("specRef", "POLICY-SYN-501-R3"));
            aba.publish("policy", "2", original);
        };
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> aba.assembler().assemble(aba.principal, Mode.SYNTHETIC));

        var missing = Synthetic501World.offline(Profile.FULL_R2, true, true, "demands");
        assertRefused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", () -> missing.assembler().assemble(missing.principal, Mode.SYNTHETIC));

        var formal = Synthetic501World.offline(Profile.FULL_R2, true, true);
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
