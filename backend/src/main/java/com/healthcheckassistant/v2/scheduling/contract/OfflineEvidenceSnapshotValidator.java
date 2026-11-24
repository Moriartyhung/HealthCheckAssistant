package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.NOT_PUBLISHED;
import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.REVISIONS;
import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.array;
import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.index;
import static com.healthcheckassistant.v2.scheduling.contract.DynamicReplanVerifier.text;

/** Validates an offline copy of existing Stage 05 facts. It exposes hash bindings only. */
public final class OfflineEvidenceSnapshotValidator {
    private static final Map<String, String> REQUIRED_DEPENDENCY = Map.of(
            "baseline", "session", "session", "scope", "ruleset", "session",
            "calendar", "session", "demands", "ruleset", "executions", "demands",
            "observations", "scope", "locks", "baseline", "travel", "ruleset", "policy", "ruleset");

    public enum Mode { SYNTHETIC, FORMAL }

    public record Scope(String sessionId, String rulesetId, String scopeRef) {}
    public record Authority(String id, String approverRole) {}
    public record Grant(Scope scope, String principalRef, String revision, boolean authorized,
                        Instant validFrom, Instant validUntil) {}
    public record Coverage(String evidenceRef, String watermark, boolean complete, int memberCount) {}
    public record Lifecycle(String ref, String generation, String replacementRef) {}
    public record SourceEvidence(FormalSchedulingSource.Evidence proof, Authority authority, boolean synthetic,
                                 Scope scope, String digest, Map<String, String> dependencies, Coverage coverage,
                                 Lifecycle lifecycle, String sourceRef, String approvalRef) {
        public SourceEvidence {
            dependencies = dependencies == null ? null : Map.copyOf(dependencies);
        }
    }

    public record Manifest(Grant grant, String snapshotHash, String inputHash, Map<String, SourceEvidence> sources) {
        public Manifest {
            sources = sources == null ? Map.of() : Map.copyOf(sources);
        }
    }

    public interface Source {
        /** The injected offline authority reads one manifest including the current grant and revocation generations. */
        Manifest current(String sessionId);
        /** Read the pinned Stage 05 request for that manifest. A null result means no snapshot was available. */
        byte[] read(String sessionId, Manifest expected);
    }

    public record Receipt(String snapshotHash, String inputHash, String baseRevisionHash) {}

    public record IntegrationResult(String outcome, String diagnostic, String javaValidation,
                                    String dataClass, String publicationStatus, Receipt receipt) {}

    private record ValidatedSnapshot(byte[] input, Manifest manifest, Instant epoch, Receipt receipt,
                                     int earliestEstimateEndSec) {}

    /** Preserves evidence diagnostics through the existing Stage 05 transport callback. */
    private static final class IntegrationRefusal extends RuntimeException {
        private final SchedulerContractException diagnostic;

        IntegrationRefusal(SchedulerContractException diagnostic) {
            super(diagnostic);
            this.diagnostic = diagnostic;
        }
    }

    private final Clock clock;
    private final Source source;
    private final Map<String, Authority> authorities;

    public OfflineEvidenceSnapshotValidator(Clock clock, Source source, Map<String, Authority> authorities) {
        this.clock = Objects.requireNonNull(clock);
        this.source = Objects.requireNonNull(source);
        this.authorities = Map.copyOf(authorities);
    }

    public Receipt validate(String sessionId, Mode mode) {
        return validateSnapshot(sessionId, mode).receipt();
    }

    /** Rehearses the existing Stage 05 contract with exactly the bytes validated by the offline authority. */
    public IntegrationResult integrate(String sessionId, Mode mode, DynamicReplanFlow stage05, Duration budget) {
        Objects.requireNonNull(stage05);
        Objects.requireNonNull(budget);
        try {
            var snapshot = validateSnapshot(sessionId, mode);
            var result = stage05.solve(snapshot.input(), () -> liveEvidence(sessionId, snapshot), budget);
            // Stage 05 has no post-transport callback when the adapter itself throws.
            if (result.solverStatus() == null && Set.of("SOLVER_TIMEOUT", "SOLVER_ERROR").contains(result.outcome())) {
                liveEvidence(sessionId, snapshot);
            }
            var receipt = switch (result.outcome()) {
                case "CANDIDATE_READY", "NO_REMAINING_TASKS" -> snapshot.receipt();
                default -> null;
            };
            return new IntegrationResult(result.outcome(), receipt == null ? result.outcome() : null,
                    result.javaValidation(), "SYNTHETIC", result.publicationStatus(), receipt);
        } catch (IntegrationRefusal refused) {
            return integrationFailure(refused.diagnostic);
        } catch (SchedulerContractException refused) {
            return integrationFailure(refused);
        }
    }

    private static IntegrationResult integrationFailure(SchedulerContractException failure) {
        return new IntegrationResult(failure.status(), failure.code(), "NOT_RUN", null, NOT_PUBLISHED, null);
    }

    private DynamicReplanFlow.SnapshotEvidence liveEvidence(String sessionId, ValidatedSnapshot snapshot) {
        try {
            var current = source.current(sessionId);
            Instant checkedAt = clock.instant();
            verifyCurrentGrant(sessionId, snapshot.manifest(), current, checkedAt);
            verifyUnchangedManifest(snapshot.manifest(), current, checkedAt);
            var evidence = snapshotEvidence(snapshot.receipt(), snapshot.epoch(), checkedAt);
            check(evidence.currentSec() < snapshot.earliestEstimateEndSec(),
                    "STALE_SNAPSHOT", "EXECUTION_ESTIMATE_INACTIVE", "executions");
            return evidence;
        } catch (SchedulerContractException refused) {
            throw new IntegrationRefusal(refused);
        } catch (ArithmeticException invalid) {
            throw new IntegrationRefusal(reject("INPUT_INVALID", "SNAPSHOT_TIME_INVALID", "snapshot"));
        }
    }

    private ValidatedSnapshot validateSnapshot(String sessionId, Mode mode) {
        check(mode == Mode.SYNTHETIC && present(sessionId), "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE", "scope");
        var before = source.current(sessionId);
        Instant readFrom = clock.instant();
        requireGrant(before, sessionId, readFrom, "FORMAL_SCOPE_UNAVAILABLE");
        verifySourceScopes(before, readFrom);
        verifyManifest(before, readFrom);

        byte[] raw = null;
        SchedulerContractException projectionFailure = null;
        try {
            raw = source.read(sessionId, before);
        } catch (SchedulerContractException failure) {
            projectionFailure = failure;
        } catch (DynamicReplanVerifier.Refusal failure) {
            projectionFailure = reject(failure.code(), failure.code(), "snapshot");
        }
        byte[] frozen = raw == null || raw.length > DynamicReplanFlow.MAX_BYTES ? null : raw.clone();
        Instant readUntil = clock.instant();
        var after = source.current(sessionId);
        Instant checkedAt = clock.instant();
        verifyCurrentGrant(sessionId, before, after, checkedAt);

        try {
            JsonNode request = frozen == null ? null : StrictSchedulerJsonReader.parse(frozen);
            if (request != null) verifyRequestScope(request, sessionId);
            if (projectionFailure != null && "ACCESS_DENIED".equals(projectionFailure.status())) {
                throw projectionFailure;
            }
            verifyUnchangedManifest(before, after, checkedAt);
            if (projectionFailure != null) throw projectionFailure;
            check(raw == null || frozen != null, "INPUT_INVALID", "SNAPSHOT_TOO_LARGE", "snapshot");
            check(request != null, "DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING", "snapshot");
            return validateFrozen(frozen, request, before, readFrom, readUntil, checkedAt);
        } catch (DynamicReplanVerifier.Refusal e) {
            throw reject(e.code(), e.code(), "snapshot");
        } catch (DateTimeException | ArithmeticException e) {
            throw reject("INPUT_INVALID", "SNAPSHOT_TIME_INVALID", "snapshot");
        }
    }

    private void verifyCurrentGrant(String sessionId, Manifest before, Manifest current, Instant now) {
        requireGrant(current, sessionId, now, "FORMAL_SCOPE_CHANGED");
        check(before.grant().equals(current.grant()), "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", "scope");
        verifySourceScopes(current, now);
    }

    private static void verifyUnchangedManifest(Manifest before, Manifest current, Instant now) {
        verifyActiveProofs(current, now);
        check(before.equals(current), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", "snapshot");
    }

    private static void requireGrant(Manifest manifest, String sessionId, Instant now, String code) {
        var grant = manifest == null ? null : manifest.grant();
        check(grant != null && grant.authorized() && grant.scope() != null
                        && sessionId.equals(grant.scope().sessionId()) && present(grant.scope().rulesetId())
                        && present(grant.scope().scopeRef()) && present(grant.principalRef()) && present(grant.revision())
                        && active(grant.validFrom(), grant.validUntil(), now),
                "ACCESS_DENIED", code, "scope");
    }

    private void verifySourceScopes(Manifest manifest, Instant now) {
        verifySourceScopes(manifest, now, authorities);
    }

    /** Preflight for a partial execution read. This does not issue a complete snapshot receipt. */
    public static void verifyExecutionReadGrant(String sessionId, Manifest before, Manifest current, Instant now,
                                                Map<String, Authority> authorities) {
        String code = before == null ? "FORMAL_SCOPE_UNAVAILABLE" : "FORMAL_SCOPE_CHANGED";
        requireGrant(current, sessionId, now, code);
        if (before != null) {
            check(before.grant().equals(current.grant())
                            && Objects.equals(before.sources().get("scope"), current.sources().get("scope")),
                    "ACCESS_DENIED", code, "scope");
        }
        verifySourceScopes(current, now, authorities);
    }

    /** Verify just the source proofs and dependency needed for execution projection. */
    public static void verifyExecutionReadEvidence(Manifest manifest, Instant now) {
        verifyActiveProofs(manifest, now);
        verifyKnownDependencyVersions(manifest.sources());
        for (String kind : List.of("scope", "demands", "executions")) {
            verifyProof(kind, manifest.sources().get(kind));
            verifyCoverage(kind, manifest.sources().get(kind));
        }
        var execution = manifest.sources().get("executions");
        check(execution.dependencies() != null && present(execution.dependencies().get("demands")),
                "DATA_INCOMPLETE", "SOURCE_DEPENDENCY_MISSING", "executions");
    }

    private static void verifySourceScopes(Manifest manifest, Instant now, Map<String, Authority> authorities) {
        for (String kind : REVISIONS.stream().sorted().toList()) {
            var evidence = manifest.sources().get(kind);
            if (evidence == null) continue;
            check(evidence.scope() == null || evidence.scope().equals(manifest.grant().scope()),
                    "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", kind);
            var authority = evidence.authority();
            var expected = authorities.get(kind);
            boolean hasIdentity = authority != null && present(authority.id()) && present(authority.approverRole());
            check(evidence.synthetic() && (!hasIdentity || authority.equals(expected)),
                    "ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH", kind);
            var proof = evidence.proof();
            check(proof == null || proof.approval() != FormalSchedulingSource.Approval.APPROVED,
                    "ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH", kind);
        }
        var scope = manifest.sources().get("scope");
        if (scope != null && scope.proof() != null && scope.proof().approval() != null) {
            check(scope.proof().approval() == FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY
                            && scope.lifecycle() != null && scope.lifecycle().replacementRef() == null
                            && manifest.grant().revision().equals(scope.proof().revision())
                            && active(scope.proof().validFrom(), scope.proof().expiresAt(), now),
                    "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", "scope");
        }
    }

    private static void verifyActiveProofs(Manifest manifest, Instant now) {
        for (String kind : REVISIONS.stream().sorted().toList()) {
            var evidence = manifest.sources().get(kind);
            if (evidence == null || evidence.proof() == null) continue;
            var proof = evidence.proof();
            check(proof.approval() != FormalSchedulingSource.Approval.REVOKED
                            && (evidence.lifecycle() == null || evidence.lifecycle().replacementRef() == null)
                            && (proof.validFrom() == null || proof.expiresAt() == null
                                || active(proof.validFrom(), proof.expiresAt(), now)),
                    "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE", kind);
        }
    }

    private static void verifyManifest(Manifest manifest, Instant now) {
        verifyActiveProofs(manifest, now);
        verifyKnownDependencyVersions(manifest.sources());
        check(REVISIONS.containsAll(manifest.sources().keySet()), "INPUT_INVALID", "SOURCE_KIND_UNSUPPORTED", "snapshot");
        var kinds = REVISIONS.stream().sorted().toList();
        for (String kind : kinds) verifyProof(kind, manifest.sources().get(kind));
        verifyDependencies(manifest.sources());
        for (String kind : kinds) verifyCoverage(kind, manifest.sources().get(kind));
        check(digest(manifest.snapshotHash()) && digest(manifest.inputHash()), "DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING", "snapshot");
    }

    private static void verifyProof(String kind, SourceEvidence evidence) {
        check(evidence != null && evidence.proof() != null && evidence.authority() != null
                        && evidence.scope() != null && present(evidence.authority().id())
                        && present(evidence.authority().approverRole()) && present(evidence.proof().revision())
                        && present(evidence.sourceRef()) && present(evidence.approvalRef())
                        && evidence.proof().validFrom() != null && evidence.proof().expiresAt() != null
                        && evidence.lifecycle() != null && present(evidence.lifecycle().ref())
                        && present(evidence.lifecycle().generation()) && digest(evidence.digest()),
                "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", kind);
        check(evidence.proof().approval() == FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY,
                "DATA_INCOMPLETE", "SOURCE_UNAPPROVED", kind);
    }

    private static void verifyCoverage(String kind, SourceEvidence evidence) {
        var coverage = evidence.coverage();
        check(coverage != null && coverage.complete() && coverage.memberCount() >= 0
                        && present(coverage.evidenceRef()) && present(coverage.watermark()),
                "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED", kind);
    }

    private static void verifyKnownDependencyVersions(Map<String, SourceEvidence> sources) {
        for (String kind : REVISIONS.stream().sorted().toList()) {
            var evidence = sources.get(kind);
            if (evidence == null || evidence.dependencies() == null) continue;
            for (var dependency : evidence.dependencies().entrySet()) {
                var target = sources.get(dependency.getKey());
                if (target == null || target.proof() == null || !present(target.proof().revision())
                        || !present(dependency.getValue())) continue;
                check(target.proof().revision().equals(dependency.getValue()),
                        "STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED", kind);
            }
        }
    }

    private static void verifyDependencies(Map<String, SourceEvidence> sources) {
        for (String kind : REVISIONS.stream().sorted().toList()) {
            var dependencies = sources.get(kind).dependencies();
            String required = REQUIRED_DEPENDENCY.get(kind);
            check(dependencies != null && (required == null || present(dependencies.get(required))),
                    "DATA_INCOMPLETE", "SOURCE_DEPENDENCY_MISSING", kind);
            for (var dependency : dependencies.entrySet()) {
                var target = sources.get(dependency.getKey());
                check(target != null && !dependency.getKey().equals(kind),
                        "INPUT_INVALID", "SOURCE_DEPENDENCY_INVALID", kind);
                check(present(dependency.getValue()), "DATA_INCOMPLETE", "SOURCE_DEPENDENCY_MISSING", kind);
            }
        }
    }

    private static void verifyRequestScope(JsonNode request, String sessionId) {
        var facts = request.at("/payload/facts");
        var baseline = request.at("/payload/baseline");
        check(sessionId.equals(facts.path("sessionId").textValue())
                        && sessionId.equals(baseline.path("sessionId").textValue())
                        && "SYNTHETIC".equals(facts.path("dataClass").textValue())
                        && "SYNTHETIC_REFERENCE".equals(baseline.path("baselineKind").textValue()),
                "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", "snapshot");
        for (var row : array(facts, "sources")) {
            check(sessionId.equals(row.path("sessionId").textValue()),
                    "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", "snapshot");
        }
    }

    private static ValidatedSnapshot validateFrozen(byte[] frozen, JsonNode request, Manifest manifest,
                                                    Instant readFrom, Instant readUntil, Instant checkedAt) {
        int capturedSec = DynamicReplanFlow.validateEnvelope(request);
        var payload = request.path("payload");
        var facts = payload.path("facts");
        var capturedAt = OffsetDateTime.parse(text(facts, "capturedAt")).toInstant();
        check(!capturedAt.isBefore(readFrom) && !capturedAt.isAfter(readUntil) && !checkedAt.isBefore(readUntil),
                "STALE_SNAPSHOT", "SNAPSHOT_READ_WINDOW_MISMATCH", "snapshot");
        check(manifest.snapshotHash().equals(text(request, "snapshotHash"))
                        && manifest.inputHash().equals(text(request, "inputHash")),
                "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED", "snapshot");

        var revisions = facts.path("revisionVector");
        var rows = index(facts, "sources", "kind");
        verifyBindings(manifest, revisions, rows);
        check(manifest.grant().revision().equals(text(revisions, "scope")),
                "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", "scope");
        check(manifest.sources().get("locks").coverage().memberCount() == array(facts, "locks").size(),
                "DATA_INCOMPLETE", "LOCK_COVERAGE_MISMATCH", "locks");

        String revisionHash = SchedulerContractHashes.baseRevisionHash(facts);
        var epoch = OffsetDateTime.parse(text(facts.path("time"), "epochAt")).toInstant();
        var receipt = new Receipt(text(request, "snapshotHash"), text(request, "inputHash"), revisionHash);
        var evidence = snapshotEvidence(receipt, epoch, checkedAt);
        DynamicReplanFlow.verifyCurrent(request, capturedSec, evidence);
        int earliestEstimateEndSec = OfflineExecutionEvidenceValidator.verify(payload, evidence.currentSec());
        return new ValidatedSnapshot(frozen, manifest, epoch, receipt, earliestEstimateEndSec);
    }

    private static DynamicReplanFlow.SnapshotEvidence snapshotEvidence(Receipt receipt, Instant epoch, Instant checkedAt) {
        int currentSec = Math.toIntExact(Duration.between(epoch, checkedAt).getSeconds());
        return new DynamicReplanFlow.SnapshotEvidence(receipt.inputHash(), receipt.baseRevisionHash(), currentSec, true);
    }

    private static void verifyBindings(Manifest manifest, JsonNode revisions, Map<String, JsonNode> rows) {
        check(revisions.isObject() && revisions.size() == REVISIONS.size()
                        && REVISIONS.stream().allMatch(revisions::has),
                "INPUT_INVALID", "REVISION_VECTOR_INVALID", "snapshot");
        check(rows.keySet().equals(REVISIONS), "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", "snapshot");
        for (String kind : REVISIONS.stream().sorted().toList()) {
            var evidence = manifest.sources().get(kind);
            var row = rows.get(kind);
            check(evidence.proof().revision().equals(revisions.path(kind).textValue())
                            && evidence.proof().revision().equals(row.path("revision").textValue()),
                    "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", kind);
            check(evidence.sourceRef().equals(row.path("sourceRef").textValue())
                            && evidence.digest().equals(row.path("contentHash").textValue())
                            && evidence.lifecycle().ref().equals(row.path("revocationRef").textValue()),
                    "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED", kind);
        }
    }

    private static boolean active(Instant from, Instant until, Instant when) {
        return from != null && until != null && !when.isBefore(from) && when.isBefore(until);
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean digest(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    static void check(boolean valid, String status, String code, String kind) {
        if (!valid) throw reject(status, code, kind);
    }

    private static SchedulerContractException reject(String status, String code, String kind) {
        return new SchedulerContractException(status, code, "$/offlineEvidence/" + kind);
    }
}
