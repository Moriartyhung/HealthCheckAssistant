package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Manifest;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.visit.VisitScopeResolver;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Evidence-gated execution projection for a synthetic Oracle test scope. No default authority is installed. */
public final class OracleExecutionSnapshotService {
    public static final String PURPOSE = "SCHEDULING_EXECUTION_READ";

    /** Trusted port naming each authorized patient's approved catalog entry. No default is installed. */
    @FunctionalInterface
    public interface DemandEntrySource {
        Optional<Map<String, OracleDemandSelectionReconciler.EntryRef>> entries(Principal principal, String purpose,
                                                                              String sessionId);
    }

    /**
     * Opt-in 06D-6B gate: the existing reconciler checks the Task rows of the same read-only transaction against
     * the approved checklist and per-occurrence decisions before any execution projection is returned.
     */
    public record DemandVerification(OracleDemandSelectionReconciler reconciler, DemandEntrySource entries) {
        public DemandVerification {
            Objects.requireNonNull(reconciler);
            Objects.requireNonNull(entries);
        }
    }

    @FunctionalInterface
    public interface TrustedSource {
        Optional<ReadEvidence> current(Principal principal, String purpose, String sessionId);
    }

    public record Estimate(String attemptId, String offeringId, String observedAt, String expectedEndAt,
                           Instant validUntil, String sourceRef, String methodRef) {}

    public record Termination(String state, String occurredAt, String reason, String sourceRef) {}

    public record ReadEvidence(Manifest manifest, OracleSchedulingReadRepository.Version oracleVersion,
                               Map<String, String> aliases, Map<String, Estimate> estimates,
                               Map<String, Termination> terminations) {
        public ReadEvidence {
            aliases = Map.copyOf(aliases);
            estimates = Map.copyOf(estimates);
            terminations = Map.copyOf(terminations);
        }

        @Override public String toString() { return "ExecutionReadEvidence[redacted]"; }
    }

    private final OracleSchedulingReadRepository repository;
    private final VisitScopeResolver resolver;
    private final TrustedSource source;
    private final Clock clock;
    private final Map<String, Authority> authorities;
    private final DemandVerification demands;

    /** Pre-06D-6B behaviour: no demand/selection reconciliation. Kept for compatibility. */
    public OracleExecutionSnapshotService(OracleSchedulingReadRepository repository, VisitScopeResolver resolver,
                                          TrustedSource source, Clock clock, Map<String, Authority> authorities) {
        this(repository, resolver, source, clock, authorities, null, false);
    }

    /** Requires demand/selection reconciliation on every read. */
    public OracleExecutionSnapshotService(OracleSchedulingReadRepository repository, VisitScopeResolver resolver,
                                          TrustedSource source, Clock clock, Map<String, Authority> authorities,
                                          DemandVerification demands) {
        this(repository, resolver, source, clock, authorities, Objects.requireNonNull(demands), true);
    }

    private OracleExecutionSnapshotService(OracleSchedulingReadRepository repository, VisitScopeResolver resolver,
                                           TrustedSource source, Clock clock, Map<String, Authority> authorities,
                                           DemandVerification demands, boolean demandGateRequested) {
        if (demandGateRequested && demands == null) throw new IllegalArgumentException("demand verification required");
        this.demands = demands;
        this.repository = Objects.requireNonNull(repository);
        this.resolver = Objects.requireNonNull(resolver);
        this.source = Objects.requireNonNull(source);
        this.clock = Objects.requireNonNull(clock);
        this.authorities = Map.copyOf(authorities);
    }

    public OracleExecutionProjection read(Principal principal, String sessionId, Mode mode) {
        if (mode != Mode.SYNTHETIC || !repository.executionReadEnabled() || sessionId == null
                || !sessionId.matches("[1-9][0-9]{0,18}")) {
            throw refused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        }
        var before = resolve(principal, sessionId, null);
        Instant capturedAt = clock.instant();
        OfflineEvidenceSnapshotValidator.verifyExecutionReadEvidence(before.manifest(), capturedAt);

        var read = repository.readExecution(sessionId, before.oracleVersion(), before.aliases());
        // Reconcile with the Facts of the same read-only transaction, before the post-read evidence recheck,
        // so a change to any pinned source during reconciliation is still caught below.
        OracleDemandSelectionReconciler.Result demand = null;
        SchedulerContractException demandFailure = null;
        if (demands != null && read.base().facts().isPresent()) {
            try {
                demand = verifyDemands(principal, sessionId, read.base().facts().get(), before);
            } catch (SchedulerContractException failure) {
                demandFailure = failure;
            }
        }

        var after = resolve(principal, sessionId, before);
        Instant checkedAt = clock.instant();
        if (read.base().facts().isEmpty() && "ACCESS_DENIED".equals(read.base().status())) {
            throw refused(read.base().status(), read.base().issues().get(0));
        }
        if (demandFailure != null && "ACCESS_DENIED".equals(demandFailure.status())) throw demandFailure;
        OfflineEvidenceSnapshotValidator.verifyExecutionReadEvidence(after.manifest(), checkedAt);
        if (!before.equals(after) || checkedAt.isBefore(capturedAt)) {
            throw refused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        }
        if (read.base().facts().isEmpty()) {
            throw refused(read.base().status(), read.base().issues().get(0));
        }
        if (demandFailure != null) throw demandFailure;
        return OracleExecutionProjection.project(read, before, capturedAt, checkedAt, demand);
    }

    /** Uses the existing reconciler; binds the execution proof's demand dependency to the reconciled revision. */
    private OracleDemandSelectionReconciler.Result verifyDemands(Principal principal, String sessionId,
                                                                 OracleSchedulingReadRepository.Facts facts,
                                                                 ReadEvidence evidence) {
        var entries = demands.entries().entries(principal, PURPOSE, sessionId).orElse(null);
        if (entries == null || entries.isEmpty()) {
            throw OracleDemandSelectionReconciler.refused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        }
        var pinned = evidence.manifest().sources().get(OracleDemandSelectionReconciler.KIND);
        var result = demands.reconciler().reconcile(facts,
                new OracleDemandSelectionReconciler.Request(evidence.aliases(), entries, pinned));
        var execution = evidence.manifest().sources().get("executions");
        String declared = execution.dependencies() == null ? null : execution.dependencies().get("demands");
        if (!result.demandRevision().equals(declared)) {
            throw refused("STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED");
        }
        return result;
    }

    private ReadEvidence resolve(Principal principal, String sessionId, ReadEvidence before) {
        String code = before == null ? "FORMAL_SCOPE_UNAVAILABLE" : "FORMAL_SCOPE_CHANGED";
        if (!(principal instanceof Authentication authentication) || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw refused("ACCESS_DENIED", code);
        }
        var scope = resolver.resolve(principal).orElseThrow(() -> refused("ACCESS_DENIED", code));
        if (!scope.subject().equals(principal.getName()) || scope.patients(sessionId).isEmpty()) {
            throw refused("ACCESS_DENIED", code);
        }
        var current = source.current(principal, PURPOSE, sessionId).orElseThrow(() -> refused("ACCESS_DENIED", code));
        var manifest = current.manifest();
        OfflineEvidenceSnapshotValidator.verifyExecutionReadGrant(sessionId, before == null ? null : before.manifest(),
                manifest, clock.instant(), authorities);
        var grant = manifest.grant();
        if (!scope.subject().equals(grant.principalRef()) || current.aliases().isEmpty()
                || !scope.patients(sessionId).containsAll(current.aliases().keySet())
                || (before != null && !before.aliases().equals(current.aliases()))) {
            throw refused("ACCESS_DENIED", code);
        }
        if (current.oracleVersion() == null || !current.oracleVersion().valid()) {
            throw refused("DATA_INCOMPLETE", "SOURCE_VERSION_MISSING");
        }
        if (!grant.scope().rulesetId().equals(current.oracleVersion().rulesetId())) {
            throw refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        }
        var scopeProof = manifest.sources().get("scope");
        if (scopeProof != null && scopeProof.coverage() != null
                && scopeProof.coverage().memberCount() != current.aliases().size()) {
            throw refused("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        }
        return current;
    }

    static SchedulerContractException refused(String status, String code) {
        return new SchedulerContractException(status, code, "executions");
    }
}
