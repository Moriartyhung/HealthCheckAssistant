package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource.Approval;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Coverage;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Scope;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.healthcheckassistant.v2.scheduling.oracle.OfflineOracleSnapshotIntegrationTest.*;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionTest.FIRST;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionTest.REPEATED;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionTest.SECOND;
import static org.junit.jupiter.api.Assertions.*;

class OracleBaselineLockIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RUN = "SYN-06D4E-BASELINE-1";
    private static final String DISPATCHER = "SYN-DISPATCHER";
    private static final String VISIT = "42";
    private static final Slot COMPLETED = new Slot(FIRST, VISIT, "8", 1, "61", "71", 20, 40);
    private static final Slot REMAINING = new Slot(SECOND, VISIT, "9", 1, "62", "72", 55, 75);
    private static final SolverAdapter NO_TRANSPORT = (bytes, budget) -> fail("Rejected plan reached transport");

    @ParameterizedTest
    @ValueSource(strings = {"NONE", "MANUAL", "NOTICE_CONFIRMED"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void solvesFromTheSameApprovedBaselineAndCompleteLockView(String origin) throws IOException {
        var fixture = new Fixture("COMPLETED");
        if (!"NONE".equals(origin)) fixture.lock(REMAINING, origin);
        fixture.pin();
        var adapter = python();

        var result = fixture.sample.integrate((bytes, budget) -> {
            var request = JSON.readTree(bytes);
            var baseline = request.at("/payload/baseline");
            var facts = request.at("/payload/facts");
            assertEquals(SESSION, baseline.path("sessionId").textValue());
            assertEquals(RUN, baseline.path("baselineRunId").textValue());
            assertEquals("1", baseline.path("baselineRevision").textValue());
            assertEquals("SYNTHETIC_REFERENCE", baseline.path("baselineKind").textValue());
            assertEquals(SchedulerContractHashes.hash(baseline.path("assignments")),
                    baseline.path("baselineResultHash").textValue());
            assertEquals(RUN, request.at("/payload/run/parentRunId").textValue());
            assertEquals(2, baseline.path("assignments").size());
            assertEquals("62", baseline.at("/assignments/1/offeringId").textValue());
            assertEquals(55, baseline.at("/assignments/1/startSec").intValue());
            assertEquals(75, baseline.at("/assignments/1/endSec").intValue());
            assertEquals(1, facts.at("/tasks/1/occurrenceNo").intValue());
            assertEquals(2, facts.at("/tasks/2/occurrenceNo").intValue());
            assertEquals(fixture.lockRevision(), facts.at("/revisionVector/locks").textValue());
            var reply = adapter.solve(bytes, budget);
            var envelope = JSON.readTree(reply);
            assertEquals(RUN, envelope.path("baselineRunId").textValue());
            var assignments = envelope.path("assignments");
            assertEquals(1, assignments.size());
            var row = assignments.get(0);
            assertEquals(SECOND, row.path("taskId").textValue());
            assertEquals(1, row.path("occurrenceNo").intValue());
            assertEquals("72", row.path("checkpointId").textValue());
            if ("NONE".equals(origin)) {
                assertTrue(facts.path("locks").isEmpty());
                assertEquals("NONE", row.path("lockKind").textValue());
                assertTrue(row.path("candidateId").isTextual());
            } else {
                assertEquals("MANUAL", row.path("lockKind").textValue());
                assertTrue(row.path("candidateId").isNull());
                assertEquals(55, row.path("startSec").intValue());
                assertEquals(75, row.path("endSec").intValue());
            }
            return reply;
        });

        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("SYNTHETIC", result.dataClass());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertNotNull(result.receipt());
    }

    @ParameterizedTest
    @CsvSource({
            "missing,DATA_INCOMPLETE,SOURCE_EVIDENCE_MISSING",
            "unapproved,DATA_INCOMPLETE,SOURCE_UNAPPROVED",
            "expired,STALE_SNAPSHOT,SOURCE_EVIDENCE_INACTIVE",
            "revoked,STALE_SNAPSHOT,SOURCE_EVIDENCE_INACTIVE"
    })
    void rejectsUnavailableBaselineAuthority(String state, String status, String diagnostic) throws IOException {
        var fixture = new Fixture("COMPLETED");
        switch (state) {
            case "missing" -> fixture.sample.evidence.remove("baseline");
            case "unapproved" -> fixture.sample.replaceProof("baseline", "1", Approval.UNAPPROVED, CAPTURE.plusSeconds(20));
            case "expired" -> fixture.sample.replaceProof("baseline", "1", Approval.SYNTHETIC_TEST_ONLY, CAPTURE);
            case "revoked" -> fixture.sample.replaceProof("baseline", "1", Approval.REVOKED, CAPTURE.plusSeconds(20));
            default -> fail("Unknown authority case");
        }
        reject(fixture.sample.integrate(NO_TRANSPORT), status, diagnostic);
        assertEquals(0, fixture.sample.projections);
    }

    @Test void rejectsBaselineWhoseApprovedAssignmentsOmitASelectedTask() throws IOException {
        var fixture = new Fixture("COMPLETED");
        fixture.baseline = new Baseline(SESSION, RUN, "1", List.of(COMPLETED));
        fixture.pin();
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING");
    }

    @Test void rejectsAnEmptyLockResultWithoutCoverageAndAnUnapprovedRole() throws IOException {
        var fixture = new Fixture("COMPLETED");
        fixture.sample.evidence.put("locks", fixture.locksEvidence(null, new Authority("SYN-LOCK-AUTHORITY", DISPATCHER)));
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        fixture.lock(REMAINING, "MANUAL");
        fixture.sample.evidence.put("locks", fixture.locksEvidence(
                new Coverage("SYN-COMPLETE", "2", true, 1), new Authority("SYN-LOCK-AUTHORITY", null)));
        reject(fixture.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        fixture.sample.evidence.put("locks", fixture.locksEvidence(
                new Coverage("SYN-COMPLETE", "2", true, 1), new Authority("SYN-LOCK-AUTHORITY", "SYN-OTHER-ROLE")));
        reject(fixture.sample.integrate(NO_TRANSPORT), "ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH");
        assertEquals(0, fixture.sample.projections);
    }

    @ParameterizedTest
    @ValueSource(strings = {"baseline", "locks"})
    void deniesForeignSessionEvidence(String kind) throws IOException {
        var fixture = new Fixture("COMPLETED");
        var row = fixture.sample.evidence.get(kind);
        fixture.sample.evidence.put(kind, new SourceEvidence(row.proof(), row.authority(), true,
                new Scope("9007199254740994", SCOPE.rulesetId(), SCOPE.scopeRef()), row.digest(),
                row.dependencies(), row.coverage(), row.lifecycle(), row.sourceRef(), row.approvalRef()));
        reject(fixture.sample.integrate(NO_TRANSPORT), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        assertEquals(0, fixture.sample.projections);
    }

    @ParameterizedTest
    @CsvSource({
            "outside-baseline,DATA_INCOMPLETE,BASELINE_ASSIGNMENT_MISSING",
            "wrong-occurrence,FIXED_ASSIGNMENT_CONFLICT,FIXED_FACTS_CONFLICT",
            "wrong-time,FIXED_ASSIGNMENT_CONFLICT,FIXED_FACTS_CONFLICT",
            "capacity,FIXED_ASSIGNMENT_CONFLICT,FIXED_CAPACITY_CONFLICT",
            "version,STALE_SNAPSHOT,STALE_SNAPSHOT",
            "expired-lock,STALE_SNAPSHOT,STALE_SNAPSHOT"
    })
    void refusesUnusableLockProjection(String variant, String status, String diagnostic) throws IOException {
        var fixture = new Fixture("COMPLETED");
        switch (variant) {
            case "outside-baseline" -> fixture.lock(
                    new Slot(REPEATED, VISIT, "9", 2, "62", "72", 55, 75), "MANUAL");
            case "wrong-occurrence" -> fixture.lock(
                    new Slot(SECOND, VISIT, "9", 2, "62", "72", 55, 75), "MANUAL");
            case "wrong-time" -> fixture.lock(
                    new Slot(SECOND, VISIT, "9", 1, "62", "72", 56, 76), "MANUAL");
            default -> fixture.lock(REMAINING, "MANUAL");
        }
        fixture.overlay = switch (variant) {
            case "capacity" -> draft -> ((ObjectNode) draft.at("/payload/facts/offerings/1")).put("resourceDemand", 2);
            case "version" -> draft -> ((ObjectNode) draft.at("/payload/facts/locks/0")).put("lockRevision", "1");
            case "expired-lock" -> draft -> ((ObjectNode) draft.at("/payload/facts/locks/0")).put("validUntilSec", 40);
            default -> draft -> {};
        };
        if (List.of("outside-baseline", "wrong-occurrence", "wrong-time").contains(variant)) {
            fixture.useCurrentProjection();
        } else {
            fixture.pin();
        }
        reject(fixture.sample.integrate(NO_TRANSPORT), status, diagnostic);
    }

    @Test void invalidatesOldBaselineWhenReplacedAndRebindsBothVersions() throws IOException {
        var fixture = new Fixture("COMPLETED");
        var original = fixture.sample.validator().validate(SESSION, Mode.SYNTHETIC);
        fixture.sample.onVisitRead = fixture::replaceBaseline;
        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");

        fixture.sample.onVisitRead = () -> {};
        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        fixture.pin();
        var refreshed = fixture.sample.validator().validate(SESSION, Mode.SYNTHETIC);
        var projection = JSON.readTree(fixture.sample.project(params -> {}));
        assertEquals("SYN-06D4E-BASELINE-2", projection.at("/payload/baseline/baselineRunId").textValue());
        assertEquals("2", projection.at("/payload/facts/revisionVector/baseline").textValue());
        assertEquals("2", projection.at("/payload/facts/revisionVector/locks").textValue());
        assertNotEquals(original.baseRevisionHash(), refreshed.baseRevisionHash());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADD", "UNLOCK", "RELOCK"})
    void invalidatesAReadWhenTheAuthoritativeLockSetChanges(String mutation) throws IOException {
        var fixture = new Fixture("COMPLETED");
        if (!"ADD".equals(mutation)) fixture.lock(REMAINING, "MANUAL");
        fixture.pin();
        var previousRevision = fixture.lockRevision();

        fixture.sample.onVisitRead = () -> {
            if (!"ADD".equals(mutation)) fixture.unlock();
            if (!"UNLOCK".equals(mutation)) fixture.lock(REMAINING, "MANUAL");
        };
        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        assertNotEquals(previousRevision, fixture.lockRevision());
        fixture.sample.onVisitRead = () -> {};
        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
    }

    @Test void unlocksAndRelocksIdenticalContentAsDistinctVersionedSets() throws IOException {
        var fixture = new Fixture("COMPLETED");
        fixture.lock(REMAINING, "MANUAL");
        fixture.pin();
        var first = fixture.sample.validator().validate(SESSION, Mode.SYNTHETIC);
        var old = JSON.readTree(fixture.sample.project(params -> {})).at("/payload/facts/locks/0");

        fixture.unlock();
        fixture.pin();
        var unlocked = fixture.sample.validator().validate(SESSION, Mode.SYNTHETIC);
        assertTrue(JSON.readTree(fixture.sample.project(params -> {})).at("/payload/facts/locks").isEmpty());

        fixture.lock(REMAINING, "MANUAL");
        fixture.pin();
        var relocked = fixture.sample.validator().validate(SESSION, Mode.SYNTHETIC);
        var current = JSON.readTree(fixture.sample.project(params -> {})).at("/payload/facts/locks/0");
        for (String field : List.of("taskId", "baselineRunId", "offeringId", "startSec", "endSec", "validFromSec", "validUntilSec")) {
            assertEquals(old.path(field), current.path(field), field);
        }
        assertNotEquals(old.path("lockRevision"), current.path("lockRevision"));
        assertEquals(3, fixture.events.size());
        assertEquals(fixture.events.get(0).lockId(), fixture.events.get(1).lockId());
        assertNotEquals(fixture.events.get(0).lockId(), fixture.events.get(2).lockId());
        assertNotEquals(first.baseRevisionHash(), unlocked.baseRevisionHash());
        assertNotEquals(first.baseRevisionHash(), relocked.baseRevisionHash());
    }

    @Test void rejectsLockEvidenceDependingOnTheReplacedBaseline() throws IOException {
        var fixture = new Fixture("COMPLETED");
        var oldLocks = fixture.sample.evidence.get("locks");
        fixture.replaceBaseline();
        fixture.sample.evidence.put("locks", oldLocks);
        reject(fixture.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED");
    }

    @Test void rejectsManualBaselineThatConflictsWithExecution() throws IOException {
        var fixture = new Fixture("IN_PROGRESS");
        fixture.lock(COMPLETED, "MANUAL");
        fixture.pin();
        reject(fixture.sample.integrate(NO_TRANSPORT), "FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
    }

    @Test void historicalLockRequiresTheExactCompletedExecution() throws IOException {
        var fixture = new Fixture("COMPLETED");
        fixture.lock(COMPLETED, "MANUAL");
        fixture.pin();
        assertNotNull(fixture.sample.validator().validate(SESSION, Mode.SYNTHETIC));

        fixture.unlock();
        var conflictingHistory = new Slot(FIRST, VISIT, "8", 1, "61", "71", 19, 39);
        fixture.baseline = new Baseline(SESSION, "SYN-06D4E-HISTORY-2", "2", List.of(conflictingHistory, REMAINING));
        fixture.lock(conflictingHistory, "MANUAL");
        fixture.pin();
        reject(fixture.sample.integrate(NO_TRANSPORT), "FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void actualAndMatchingManualLockConsumeCapacityOnlyOnce() throws IOException {
        var fixture = new Fixture("IN_PROGRESS");
        var actual = new Slot(FIRST, VISIT, "8", 1, "61", "71", 20, 55);
        fixture.baseline = new Baseline(SESSION, RUN, "1", List.of(actual, REMAINING));
        fixture.lock(actual, "MANUAL");
        fixture.overlay = draft -> ((ObjectNode) draft.at("/payload/facts/offerings/0")).put("durationSec", 35);
        fixture.pin();
        var adapter = python();

        var result = fixture.sample.integrate((bytes, budget) -> {
            var request = JSON.readTree(bytes);
            var facts = request.at("/payload/facts");
            assertEquals(1, facts.path("locks").size());
            assertEquals(1, facts.path("fixedOccupancies").size());
            assertEquals(1, facts.at("/capacityWindows/0/capacity").intValue());
            var raw = adapter.solve(bytes, budget);
            var reply = JSON.readTree(raw);
            var rows = reply.path("assignments");
            assertEquals(2, rows.size());
            var occupied = rows.get(0);
            assertEquals(FIRST, occupied.path("taskId").textValue());
            assertEquals("ACTUAL", occupied.path("lockKind").textValue());
            assertEquals(55, occupied.path("endSec").intValue());
            assertTrue(rows.get(1).path("startSec").intValue() >= 65);
            return raw;
        });
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void independentVerifierRejectsMovingTheManualSlot() throws IOException {
        var fixture = new Fixture("COMPLETED");
        fixture.lock(REMAINING, "MANUAL");
        fixture.pin();
        var adapter = python();
        reject(fixture.sample.integrate((bytes, budget) -> {
            var reply = JSON.readTree(adapter.solve(bytes, budget));
            assertEquals("CANDIDATE_READY", reply.path("outcome").textValue());
            ((ObjectNode) reply.at("/assignments/0")).put("startSec", 56).put("endSec", 76);
            return JSON.writeValueAsBytes(reply);
        }), "CHECK_FAILED", "CHECK_FAILED");
    }

    @Test void syntheticReferenceCannotAuthorizeFormalMode() throws IOException {
        var fixture = new Fixture("COMPLETED");
        var result = fixture.sample.validator().integrate(SESSION, Mode.FORMAL, new DynamicReplanFlow(NO_TRANSPORT),
                Duration.ofSeconds(1));
        reject(result, "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertEquals(0, fixture.sample.projections);
    }

    private record Slot(String task, String visit, String exam, int occurrence, String offering, String station,
                        int start, int end) {
        void write(ObjectNode node) {
            node.put("taskId", task).put("offeringId", offering).put("startSec", start).put("endSec", end);
        }
    }

    private record Baseline(String session, String run, String revision, List<Slot> slots) {}
    private record LockEvent(String lockId, String kind, String origin, String role, String authorizationRef,
                             String run, String baselineRevision, Slot target, int validFrom, int validUntil) {}

    private static final class Fixture {
        final Sample sample;
        final List<LockEvent> events = new ArrayList<>();
        Baseline baseline = new Baseline(SESSION, RUN, "1", List.of(COMPLETED, REMAINING));
        Consumer<ObjectNode> overlay = draft -> {};
        int lockGeneration = 1;

        Fixture(String executionState) throws IOException {
            sample = new OracleExecutionObservationIntegrationTest.Scene(executionState).sample;
            sample.authorities.put("baseline", new Authority("SYN-BASELINE-AUTHORITY", DISPATCHER));
            sample.authorities.put("locks", new Authority("SYN-LOCK-AUTHORITY", DISPATCHER));
            pin();
        }

        void lock(Slot slot, String origin) {
            events.add(new LockEvent("SYN-LOCK-" + ++lockGeneration, "LOCK", origin, DISPATCHER, "SYN-SCOPE-APPROVED",
                    baseline.run(), baseline.revision(), slot, 0, 90));
            publishEvidence();
        }

        void unlock() {
            var old = activeLocks().values().iterator().next();
            lockGeneration++;
            events.add(new LockEvent(old.lockId(), "UNLOCK", old.origin(), DISPATCHER, old.authorizationRef(),
                    old.run(), old.baselineRevision(), old.target(), 40, 90));
            publishEvidence();
        }

        void replaceBaseline() {
            baseline = new Baseline(SESSION, "SYN-06D4E-BASELINE-2", "2", baseline.slots());
            lockGeneration++;
            publishEvidence();
        }

        String lockRevision() { return Integer.toString(lockGeneration); }

        private Map<String, LockEvent> activeLocks() {
            var active = new LinkedHashMap<String, LockEvent>();
            for (var event : events) {
                if ("LOCK".equals(event.kind())) {
                    assertNull(active.putIfAbsent(event.target().task(), event));
                } else {
                    var previous = active.remove(event.target().task());
                    assertNotNull(previous);
                    assertEquals(previous.lockId(), event.lockId());
                }
            }
            return active;
        }

        private void publishEvidence() {
            sample.evidence.put("baseline", evidence("baseline", baseline.revision(),
                    SchedulerContractHashes.hash(JSON.valueToTree(baseline)),
                    Map.of("session", sample.evidence.get("session").proof().revision()),
                    new Coverage("SYN-BASELINE-COMPLETE", baseline.revision(), true, baseline.slots().size()),
                    sample.authorities.get("baseline")));
            sample.evidence.put("locks", locksEvidence(
                    new Coverage("SYN-LOCK-COMPLETE", lockRevision(), true, activeLocks().size()),
                    sample.authorities.get("locks")));
        }

        SourceEvidence locksEvidence(Coverage coverage, Authority authority) {
            return evidence("locks", lockRevision(), SchedulerContractHashes.hash(JSON.valueToTree(events)),
                    Map.of("baseline", baseline.revision()), coverage, authority);
        }

        private SourceEvidence evidence(String kind, String revision, String digest, Map<String, String> dependencies,
                                        Coverage coverage, Authority authority) {
            var old = sample.evidence.get(kind);
            return new SourceEvidence(new FormalSchedulingSource.Evidence(revision, Approval.SYNTHETIC_TEST_ONLY,
                    CAPTURE.minusSeconds(2), CAPTURE.plusSeconds(20)), authority, true, SCOPE, digest,
                    dependencies, coverage, new Lifecycle(old.lifecycle().ref(), revision, null),
                    old.sourceRef(), "SYN-APPROVED-" + kind);
        }

        void useCurrentProjection() {
            var currentBaseline = baseline;
            var currentLocks = List.copyOf(activeLocks().values());
            var baselineProof = sample.evidence.get("baseline");
            var lockProof = sample.evidence.get("locks");
            sample.mutate = draft -> {
                project(draft, currentBaseline, currentLocks, baselineProof, lockProof);
                overlay.accept(draft);
            };
        }

        void pin() throws IOException {
            publishEvidence();
            useCurrentProjection();
            var draft = JSON.readTree(sample.project(params -> {}));
            sample.pin = new Pin(draft.path("snapshotHash").textValue(), draft.path("inputHash").textValue());
        }
    }

    private static void project(ObjectNode draft, Baseline approved, List<LockEvent> locked,
                                SourceEvidence baselineProof, SourceEvidence lockProof) {
        var facts = (ObjectNode) draft.at("/payload/facts");
        var baseline = (ObjectNode) draft.at("/payload/baseline");
        assertEquals(approved.session(), facts.path("sessionId").textValue());
        baseline.put("baselineRunId", approved.run()).put("baselineRevision", approved.revision())
                .put("sessionId", approved.session());
        ((ObjectNode) draft.at("/payload/run")).put("parentRunId", approved.run());
        bind(facts, "baseline", baselineProof);
        bind(facts, "locks", lockProof);

        var plan = new LinkedHashMap<String, Slot>();
        var assignments = baseline.putArray("assignments");
        for (var slot : approved.slots()) {
            assertNull(plan.putIfAbsent(slot.task(), slot));
            var task = task(facts, slot.task());
            assertEquals(slot.visit(), task.path("visitId").textValue());
            assertEquals(slot.exam(), task.path("examDefId").textValue());
            assertEquals(slot.occurrence(), task.path("occurrenceNo").intValue());
            var offering = rowByKey(facts.path("offerings"), "offeringId", slot.offering());
            assertEquals(slot.station(), offering.path("checkpointId").textValue());
            assertEquals(slot.exam(), offering.path("examDefId").textValue());
            slot.write(assignments.addObject());
        }

        var locks = facts.putArray("locks");
        for (var lock : locked) {
            assertEquals(DISPATCHER, lock.role());
            assertEquals("SYN-SCOPE-APPROVED", lock.authorizationRef());
            var target = lock.target();
            var slot = plan.get(target.task());
            if (slot == null) throw refusal("DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING");
            if (!approved.run().equals(lock.run()) || !approved.revision().equals(lock.baselineRevision())
                    || !slot.equals(target)) {
                throw refusal("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
            }
            var lockRow = locks.addObject().put("baselineRunId", lock.run())
                    .put("lockRevision", lockProof.proof().revision())
                    .put("validFromSec", lock.validFrom()).put("validUntilSec", lock.validUntil());
            target.write(lockRow);
            if ("PENDING".equals(task(facts, target.task()).path("status").textValue())) {
                target.write(((ArrayNode) facts.path("fixedOccupancies")).addObject().put("lockKind", "MANUAL"));
            }
        }
    }

    private static void bind(ObjectNode facts, String kind, SourceEvidence proof) {
        ((ObjectNode) facts.path("revisionVector")).put(kind, proof.proof().revision());
        for (var row : facts.path("sources")) {
            if (kind.equals(row.path("kind").textValue())) {
                ((ObjectNode) row).put("revision", proof.proof().revision()).put("contentHash", proof.digest());
            }
        }
    }

    private static JsonNode task(JsonNode facts, String key) {
        return rowByKey(facts.path("tasks"), "taskId", key);
    }

    private static JsonNode rowByKey(JsonNode rows, String field, String key) {
        for (var row : rows) {
            if (key.equals(row.path(field).textValue())) return row;
        }
        return fail("Synthetic plan references an unknown " + field);
    }

    private static SchedulerContractException refusal(String status, String diagnostic) {
        return new SchedulerContractException(status, diagnostic, "baseline/locks");
    }
}
