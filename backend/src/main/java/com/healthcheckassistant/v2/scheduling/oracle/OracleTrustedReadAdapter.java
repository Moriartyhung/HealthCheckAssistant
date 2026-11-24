package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.registration.CatalogDemandSource;
import com.healthcheckassistant.v2.registration.DemandCatalogAccess;
import com.healthcheckassistant.v2.registration.DemandImportModel.Evidence;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.Decision;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.EntryRef;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.DemandVerification;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.ReadEvidence;
import com.healthcheckassistant.v2.visit.VisitScopeResolver;

import java.security.Principal;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Adapts one scoped authority read to the existing execution and demand ports. The caller supplies the
 * authority, expected issuers and authenticated scope resolver. This class registers no authority or entry point.
 * The existing execution service still limits reads to its synthetic test mode.
 */
public final class OracleTrustedReadAdapter {
    @FunctionalInterface
    public interface AuthoritySource {
        /**
         * Read current evidence for the exact principal, purpose and session. The provider must supply a coherent
         * read and non-reused revisions or generations for changes and revocations, including same-content regrants.
         * Return empty if authorization or its provenance cannot be established.
         */
        Optional<AuthorityRead> current(Principal principal, String purpose, String sessionId);
    }

    /** A single authority observation. Missing demand data is represented by a null demand read. */
    public record AuthorityRead(ReadEvidence execution, DemandRead demands) {
        @Override public String toString() { return "SchedulingAuthorityRead[redacted]"; }
    }

    /**
     * The authority supplies a complete approved catalog within the grant and the per-occurrence decisions.
     * The adapter cannot trim or reapprove a broader catalog.
     */
    public record DemandRead(DemandCatalogAccess.View catalog, Evidence approval, Map<String, EntryRef> entries,
                             Map<String, List<Decision>> decisionsBySubject) {
        public DemandRead {
            entries = Map.copyOf(entries);
            var frozen = new HashMap<String, List<Decision>>();
            // Reconciliation indexes by occurrence; source row order is not a version change.
            var byTask = Comparator.comparing(Decision::taskId, Comparator.nullsFirst(Comparator.naturalOrder()));
            decisionsBySubject.forEach((subject, decisions) -> frozen.put(subject,
                    decisions.stream().sorted(byTask).toList()));
            decisionsBySubject = Map.copyOf(frozen);
        }

        @Override public String toString() { return "SchedulingDemandRead[redacted]"; }
    }

    private final OracleSchedulingReadRepository repository;
    private final VisitScopeResolver resolver;
    private final AuthoritySource source;
    private final Clock clock;
    private final Map<String, Authority> authorities;

    public OracleTrustedReadAdapter(OracleSchedulingReadRepository repository, VisitScopeResolver resolver,
                                   AuthoritySource source, Clock clock, Map<String, Authority> authorities) {
        this.repository = Objects.requireNonNull(repository);
        this.resolver = Objects.requireNonNull(resolver);
        this.source = Objects.requireNonNull(source);
        this.clock = Objects.requireNonNull(clock);
        this.authorities = Map.copyOf(authorities);
    }

    public OracleExecutionProjection read(Principal principal, String sessionId, Mode mode) {
        var window = new ReadWindow();
        var catalog = new CatalogDemandSource((manifest, revision) -> Optional.ofNullable(window.before.demands().catalog()),
                () -> window.before.demands().approval());
        var reconciler = new OracleDemandSelectionReconciler(catalog,
                (session, subject, revision) -> Optional.ofNullable(window.before.demands().decisionsBySubject().get(subject)));
        var gate = new DemandVerification(reconciler,
                (caller, purpose, session) -> Optional.of(scopedDemands(window.before).entries()));
        var service = new OracleExecutionSnapshotService(repository, resolver, window::current, clock, authorities, gate);
        var projection = service.read(principal, sessionId, mode);

        // The service rechecks the grant and manifest first. Also reject drift in the scoped payload, even
        // when an upstream source failed to update its manifest to reflect a changed entry, catalog or decision.
        var current = scopedDemands(window.after);
        if (current.catalog() != null && current.catalog().status() == DemandCatalogAccess.Status.REVOKED) {
            throw OracleDemandSelectionReconciler.refused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        }
        if (!window.before.demands().equals(current)) {
            throw OracleDemandSelectionReconciler.refused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        }
        return projection;
    }

    private static DemandRead scopedDemands(AuthorityRead read) {
        var demands = read.demands();
        if (demands == null) {
            throw OracleDemandSelectionReconciler.refused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        }
        var aliases = read.execution().aliases();
        var patients = aliases.keySet();
        if (!patients.containsAll(demands.entries().keySet())
                || !aliases.values().containsAll(demands.decisionsBySubject().keySet())
                || hasOutOfScopeCatalogPatient(demands, patients)) {
            throw OracleDemandSelectionReconciler.refused("ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
        }
        if (!demands.entries().keySet().equals(patients)) {
            throw OracleDemandSelectionReconciler.refused("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        }
        return demands;
    }

    private static boolean hasOutOfScopeCatalogPatient(DemandRead demands, Set<String> patients) {
        var approval = demands.approval();
        var view = demands.catalog();
        return (approval != null && !patients.containsAll(approval.patientIds()))
                || (view != null && view.catalog() != null && view.catalog().entries().values().stream()
                        .anyMatch(entry -> entry != null && entry.patientId() != null
                                && !patients.contains(entry.patientId())));
    }

    /** Per-call state; the adapter can be shared by overlapping reads. */
    private final class ReadWindow {
        private AuthorityRead before;
        private AuthorityRead after;

        private Optional<ReadEvidence> current(Principal principal, String purpose, String sessionId) {
            Optional<AuthorityRead> read;
            try {
                read = source.current(principal, purpose, sessionId);
            } catch (RuntimeException unavailable) {
                return Optional.empty();
            }
            if (read == null || read.isEmpty()) {
                return Optional.empty();
            }
            if (before == null) {
                before = read.get();
            } else {
                after = read.get();
            }
            return read.map(AuthorityRead::execution);
        }
    }
}
