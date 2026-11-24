package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

import static com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.*;
import static org.junit.jupiter.api.Assertions.*;

class OfflineEvidenceSnapshotValidatorTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION = "SYN-SESSION";
    private static final Scope SCOPE = new Scope(SESSION, "SYN-RULESET", "SYN-GRANT");
    private static final Map<String, String> REFERENCES = Map.of(
            "baseline", "session", "calendar", "session", "demands", "ruleset",
            "executions", "demands", "observations", "scope", "locks", "baseline",
            "travel", "ruleset", "policy", "ruleset", "ruleset", "session", "session", "scope");

    @ParameterizedTest
    @ValueSource(strings = {"after-first", "in-progress", "manual-lock"})
    void acceptsCompleteEvidenceAndReturnsOnlyExistingHashBindings(String example) throws Exception {
        var sample = new Sample(example);
        var receipt = sample.validate();
        assertEquals(sample.request.path("snapshotHash").textValue(), receipt.snapshotHash());
        assertEquals(sample.request.path("inputHash").textValue(), receipt.inputHash());
        assertEquals(SchedulerContractHashes.hash(sample.request.at("/payload/facts/revisionVector")),
                receipt.baseRevisionHash());
        assertEquals(2, sample.manifestReads.get());
    }

    @Test void deniesFormalBeforeReadingAnything() throws Exception {
        var sample = new Sample("after-first");
        var exception = assertThrows(SchedulerContractException.class,
                () -> sample.validator().validate(SESSION, Mode.FORMAL));
        assertEquals("ACCESS_DENIED", exception.status());
        assertEquals(0, sample.manifestReads.get());
        assertEquals(0, sample.factReads);
    }

    @Test void refusesAFormalClaimEvenInTheOfflineMode() throws Exception {
        var sample = new Sample("after-first");
        sample.change("policy", e -> new SourceEvidence(e.proof(), e.authority(), false, e.scope(),
                e.digest(), e.dependencies(), e.coverage(), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        sample.reject("ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH");
        assertEquals(0, sample.factReads);
    }

    @ParameterizedTest
    @ValueSource(strings = {"baseline", "session", "ruleset", "calendar", "demands", "executions",
            "observations", "locks", "travel", "policy", "scope"})
    void requiresEveryVersionComponent(String kind) throws Exception {
        var sample = new Sample("after-first");
        sample.proofs.remove(kind);
        sample.reject("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
    }

    @Test void requiresSourceIdentityAndExpectedApprovalRole() throws Exception {
        var sample = new Sample("after-first");
        sample.change("demands", e -> new SourceEvidence(e.proof(), new Authority("SYN-DEMANDS", "VIEWER"),
                e.synthetic(), e.scope(), e.digest(), e.dependencies(), e.coverage(), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        sample.reject("ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH");
        var noIdentity = new Sample("after-first");
        noIdentity.change("demands", e -> new SourceEvidence(e.proof(), new Authority(null, "APPROVER"),
                e.synthetic(), e.scope(), e.digest(), e.dependencies(), e.coverage(), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        noIdentity.reject("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
    }

    @Test void needsCompletenessEvenWhenActiveLockCollectionIsEmpty() throws Exception {
        var sample = new Sample("after-first");
        assertTrue(sample.request.at("/payload/facts/locks").isEmpty());
        sample.change("locks", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(), e.scope(),
                e.digest(), e.dependencies(), new Coverage("SYN-COVER", "1", false, 0), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        sample.reject("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
    }

    @Test void checksLockCoverageCountAgainstTheFrozenFacts() throws Exception {
        var sample = new Sample("manual-lock");
        sample.change("locks", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(), e.scope(),
                e.digest(), e.dependencies(), new Coverage("SYN-COVER", "1", true, 0), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        sample.reject("DATA_INCOMPLETE", "LOCK_COVERAGE_MISMATCH");
    }

    @Test void rejectsExpiredObservationAndExpiryDuringRead() throws Exception {
        var sample = new Sample("after-first");
        sample.change("observations", e -> proof(e, e.proof().revision(), e.proof().approval(), sample.clock.instant()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        var duringRead = new Sample("after-first");
        var end = duringRead.clock.instant().plusSeconds(1);
        duringRead.change("observations", e -> proof(e, e.proof().revision(), e.proof().approval(), end));
        duringRead.afterRead = () -> duringRead.clock.now = end;
        duringRead.reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
    }

    @Test void rejectsRevocationAndSupersededEvidence() throws Exception {
        var sample = new Sample("after-first");
        sample.change("observations", e -> proof(e, e.proof().revision(), FormalSchedulingSource.Approval.REVOKED,
                e.proof().expiresAt()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        var corrected = new Sample("after-first");
        corrected.change("observations", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(), e.scope(),
                e.digest(), e.dependencies(), e.coverage(), new Lifecycle(e.lifecycle().ref(), "2", "SYN-CORRECTION"), e.sourceRef(), e.approvalRef()));
        corrected.reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
    }

    @Test void givesScopeFailurePriorityOverMissingOrStaleEvidence() throws Exception {
        var sample = new Sample("after-first");
        sample.proofs.remove("calendar");
        sample.change("locks", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(),
                new Scope("SYN-OTHER", SCOPE.rulesetId(), SCOPE.scopeRef()), e.digest(),
                e.dependencies(), e.coverage(), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        sample.reject("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");

        var duringRead = new Sample("after-first");
        duringRead.afterRead = () -> {
            duringRead.grant = null;
            duringRead.change("policy", e -> proof(e, "2", e.proof().approval(), e.proof().expiresAt()));
        };
        duringRead.reject("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
    }

    @Test void rejectsCrossSessionBaselineEvenWhenTheFactsHaveAnotherFailure() throws Exception {
        var sample = new Sample("after-first");
        ((ObjectNode) sample.request.at("/payload/baseline")).put("sessionId", "SYN-OTHER");
        ((ObjectNode) sample.request.at("/payload/facts/revisionVector")).remove("policy");
        sample.reject("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
    }

    @Test void checksDependencyVersionsWithTheSameClock() throws Exception {
        var sample = new Sample("after-first");
        sample.change("locks", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(), e.scope(),
                e.digest(), Map.of("baseline", "SYN-OLD"), e.coverage(), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED");
        var missing = new Sample("after-first");
        missing.change("locks", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(), e.scope(),
                e.digest(), Map.of(), e.coverage(), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        missing.reject("DATA_INCOMPLETE", "SOURCE_DEPENDENCY_MISSING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ruleset", "calendar", "demands", "observations", "baseline", "locks", "policy"})
    void discardsSnapshotWhenAComponentChangesDuringRead(String kind) throws Exception {
        var sample = new Sample("after-first");
        sample.afterRead = () -> sample.change(kind, e -> proof(e, "SYN-NEXT", e.proof().approval(), e.proof().expiresAt()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        assertEquals(2, sample.manifestReads.get());
    }

    @Test void revocationGenerationChangeWithIdenticalFactsInvalidatesOldSnapshot() throws Exception {
        var sample = new Sample("manual-lock");
        sample.afterRead = () -> sample.change("locks", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(),
                e.scope(), e.digest(), e.dependencies(), e.coverage(), new Lifecycle(e.lifecycle().ref(), "6", null), e.sourceRef(), e.approvalRef()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
    }

    @Test void grantEpochChangeDeniesEvenWithSameScopeAndContent() throws Exception {
        var sample = new Sample("after-first");
        sample.afterRead = () -> sample.grant = new Grant(SCOPE, "SYN-PRINCIPAL", "2", true,
                sample.grant.validFrom(), sample.grant.validUntil());
        sample.reject("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
    }

    @Test void rejectsTamperingRehashedWithoutTheSourceCommitment() throws Exception {
        var sample = new Sample("after-first");
        String original = sample.snapshotHash;
        ((ObjectNode) sample.request.at("/payload/facts/observations/visits/0")).put("availableAtSec", 41);
        sample.rebind();
        sample.snapshotHash = original;
        sample.reject("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
    }

    @Test void rejectsFrozenViewOutsideTheReadBoundary() throws Exception {
        var sample = new Sample("after-first");
        sample.clock.now = sample.clock.now.plusSeconds(1);
        sample.reject("STALE_SNAPSHOT", "SNAPSHOT_READ_WINDOW_MISMATCH");
    }

    @Test void requiresActualStartWhenACompletedTaskIsAStartAnchor() throws Exception {
        var sample = new Sample("after-first");
        ((ObjectNode) sample.request.at("/payload/facts/observations/tasks/0")).putNull("actualStartSec");
        ((ObjectNode) sample.request.at("/payload/facts/constraints/0")).put("fromAnchor", "START");
        sample.rebind();
        sample.reject("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
    }

    @Test void rejectsMissingEstimateAndProvenFixedConflicts() throws Exception {
        var missing = new Sample("in-progress");
        ((ObjectNode) missing.request.at("/payload/facts/observations/tasks/0")).putNull("expectedEndSec");
        missing.rebind();
        missing.reject("DATA_INCOMPLETE", "EXECUTION_ESTIMATE_MISSING");
        var mismatch = new Sample("in-progress");
        var slot = (ObjectNode) mismatch.request.at("/payload/facts/fixedOccupancies/0");
        slot.put("endSec", slot.path("endSec").intValue() - 1);
        mismatch.rebind();
        mismatch.reject("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
        new Sample("occupancy-conflict").reject("FIXED_ASSIGNMENT_CONFLICT", "FIXED_CAPACITY_CONFLICT");
    }

    @Test void preservesQueuePolicyRefusal() throws Exception {
        new Sample("queue-policy").reject("POLICY_UNRESOLVED", "QUEUED_POLICY_UNRESOLVED");
    }

    @Test void detectsRevocationDuringReadAsInactiveEvidence() throws Exception {
        var sample = new Sample("after-first");
        sample.afterRead = () -> sample.change("observations", e -> proof(e, e.proof().revision(),
                FormalSchedulingSource.Approval.REVOKED, e.proof().expiresAt()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
    }

    @Test void treatsMissingStationCapacityAsIncomplete() throws Exception {
        var sample = new Sample("in-progress");
        ((ObjectNode) sample.request.at("/payload/facts")).putArray("capacityWindows");
        sample.rebind();
        sample.reject("DATA_INCOMPLETE", "CAPACITY_WINDOWS_MISSING");
    }

    @Test void verifiesScopeComponentAgainstTheLiveGrant() throws Exception {
        var sample = new Sample("after-first");
        sample.change("scope", e -> proof(e, "SYN-OLD", e.proof().approval(), e.proof().expiresAt()));
        sample.reject("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
    }

    @Test void treatsDeniedScopeAsMoreImportantThanExpiredEvidence() throws Exception {
        var sample = new Sample("after-first");
        sample.change("observations", e -> proof(e, e.proof().revision(), e.proof().approval(), sample.clock.instant()));
        sample.grant = null;
        sample.reject("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"after-first", "manual-lock"})
    void invalidatesAfterLockAdditionOrRelease(String step) throws Exception {
        var sample = new Sample(step);
        int newCount = sample.request.at("/payload/facts/locks").isEmpty() ? 1 : 0;
        sample.afterRead = () -> sample.change("locks", e -> new SourceEvidence(
                new FormalSchedulingSource.Evidence("SYN-LOCK-2", e.proof().approval(),
                        e.proof().validFrom(), e.proof().expiresAt()),
                e.authority(), e.synthetic(), e.scope(), e.digest(), e.dependencies(),
                new Coverage(e.coverage().evidenceRef(), "2", true, newCount),
                new Lifecycle(e.lifecycle().ref(), "2", null), e.sourceRef(), e.approvalRef()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
    }

    @Test void rejectsBaselineAssignmentsOutsideTheSelectedTaskSet() throws Exception {
        var sample = new Sample("after-first");
        var assignments = (com.fasterxml.jackson.databind.node.ArrayNode) sample.request.at("/payload/baseline/assignments");
        assignments.add(assignments.get(0).<ObjectNode>deepCopy().put("taskId", "SYN-UNKNOWN-TASK"));
        sample.rebind();
        sample.reject("DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING");
    }

    @Test void rejectsAnInvalidUnlockedBaselineSlot() throws Exception {
        var sample = new Sample("after-first");
        var slot = (ObjectNode) sample.request.at("/payload/baseline/assignments/1");
        slot.put("endSec", slot.path("endSec").intValue() + 1);
        sample.rebind();
        sample.reject("INPUT_INVALID", "BASELINE_ASSIGNMENT_INVALID");
    }

    @Test void rejectsAnInvalidHistoricalEventWithoutClaimingAFixedConflict() throws Exception {
        var sample = new Sample("after-first");
        ((ObjectNode) sample.request.at("/payload/facts/observations/tasks/0")).put("observedAtSec", 41);
        sample.rebind();
        sample.reject("DATA_INCOMPLETE", "EXECUTION_HISTORY_INVALID");
    }

    @Test void detectsKnownVersionMismatchBeforeCompletenessGaps() throws Exception {
        var sample = new Sample("after-first");
        sample.proofs.remove("travel");
        sample.change("locks", e -> new SourceEvidence(e.proof(), e.authority(), e.synthetic(), e.scope(),
                e.digest(), Map.of("baseline", "SYN-OLD"), e.coverage(), e.lifecycle(), e.sourceRef(), e.approvalRef()));
        sample.reject("STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED");
    }

    private static SourceEvidence proof(SourceEvidence original, String revision,
                                         FormalSchedulingSource.Approval approval, Instant expiresAt) {
        return new SourceEvidence(new FormalSchedulingSource.Evidence(revision, approval,
                original.proof().validFrom(), expiresAt), original.authority(), original.synthetic(), original.scope(),
                original.digest(), original.dependencies(), original.coverage(), original.lifecycle(), original.sourceRef(), original.approvalRef());
    }

    private static final class Sample implements Source {
        final ObjectNode request;
        final MutableClock clock;
        final Map<String, SourceEvidence> proofs = new HashMap<>();
        final Map<String, Authority> authorities = new HashMap<>();
        final AtomicInteger manifestReads = new AtomicInteger();
        String snapshotHash;
        Grant grant;
        Runnable afterRead = () -> {};
        int factReads;

        Sample(String step) throws IOException {
            try (var input = getClass().getResourceAsStream("/scheduler-demo-dynamic.json")) {
                request = (ObjectNode) JSON.readTree(input).findValues("steps").stream()
                        .flatMap(group -> java.util.stream.StreamSupport.stream(group.spliterator(), false))
                        .filter(row -> step.equals(row.path("id").textValue())).findFirst().orElseThrow()
                        .path("input").deepCopy();
            }
            snapshotHash = request.path("snapshotHash").textValue();
            clock = new MutableClock(OffsetDateTime.parse(request.at("/payload/facts/capturedAt").textValue()).toInstant());
            grant = new Grant(SCOPE, "SYN-PRINCIPAL", "1", true,
                    clock.instant().minusSeconds(10), clock.instant().plusSeconds(10));
            var revisions = request.at("/payload/facts/revisionVector");
            for (var row : request.at("/payload/facts/sources")) {
                String kind = row.path("kind").textValue();
                String dependency = REFERENCES.get(kind);
                Map<String, String> versions = dependency == null ? Map.of()
                        : Map.of(dependency, revisions.path(dependency).textValue());
                var authority = new Authority("SYN-" + kind.toUpperCase(java.util.Locale.ROOT), "APPROVER");
                authorities.put(kind, authority);
                proofs.put(kind, new SourceEvidence(new FormalSchedulingSource.Evidence(
                        row.path("revision").textValue(), FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY,
                        clock.instant().minusSeconds(1), clock.instant().plusSeconds(10)), authority,
                        true, SCOPE, row.path("contentHash").textValue(), versions,
                        new Coverage("SYN-COVER", "1", true, request.at("/payload/facts/locks").size()),
                        new Lifecycle(row.path("revocationRef").textValue(), "1", null),
                        row.path("sourceRef").textValue(), "SYN-APPROVAL"));
            }
        }

        void change(String key, UnaryOperator<SourceEvidence> mutation) {
            proofs.computeIfPresent(key, (kind, evidence) -> mutation.apply(evidence));
        }

        void rebind() {
            var projection = JSON.createObjectNode().put("snapshotProfile", "hc-scheduler-dynamic-facts/0.1");
            var baseline = (ObjectNode) request.at("/payload/baseline");
            baseline.put("baselineResultHash", SchedulerContractHashes.hash(baseline.path("assignments")));
            projection.set("baseline", baseline);
            projection.set("facts", request.at("/payload/facts"));
            snapshotHash = SchedulerContractHashes.hash(projection);
            request.put("snapshotHash", snapshotHash);
            request.put("inputHash", SchedulerContractHashes.inputHash(request));
        }

        @Override public Manifest current(String sessionId) {
            manifestReads.incrementAndGet();
            return new Manifest(grant, snapshotHash, request.path("inputHash").textValue(), proofs);
        }

        @Override public byte[] read(String sessionId, Manifest version) {
            factReads++;
            byte[] bytes = SchedulerContractHashes.canonical(request);
            afterRead.run();
            return bytes;
        }

        OfflineEvidenceSnapshotValidator validator() {
            return new OfflineEvidenceSnapshotValidator(clock, this, authorities);
        }

        Receipt validate() { return validator().validate(SESSION, Mode.SYNTHETIC); }

        void reject(String status, String code) {
            var exception = assertThrows(SchedulerContractException.class, this::validate);
            assertEquals(status, exception.status());
            assertEquals(code, exception.code());
        }
    }

    private static final class MutableClock extends Clock {
        Instant now;
        MutableClock(Instant now) { this.now = now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }
}
