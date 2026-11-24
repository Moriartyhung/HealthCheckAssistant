package com.healthcheckassistant.v2.registration;

import java.util.*;

/** Trusted personal-demand port. Implementations must verify immutable source content and provenance, not fetch arbitrary request URLs. */
@FunctionalInterface
public interface DemandSource {
    Optional<Snapshot> resolve(Query query);

    /**
     * Same lookup as {@link #resolve(Query)}, but keeps the source's own denial code and the registry-approved
     * catalog hash so callers can bind a commitment. A source that cannot supply them stays fail-closed:
     * no code beyond unavailability and no approved hash, which downstream callers treat as missing evidence.
     */
    default Resolution check(Query query) {
        var snapshot = resolve(query);
        return new Resolution(snapshot.orElse(null), snapshot.isPresent() ? null : "DEMAND_SOURCE_UNAVAILABLE", null);
    }

    /** Either a confirmed snapshot (code null) or a denial code (snapshot null). Never an approval token. */
    record Resolution(Snapshot snapshot, String code, String approvedCatalogHash) {
        public Resolution {
            if ((snapshot == null) == (code == null)) throw new IllegalArgumentException("snapshot xor code");
        }
        public boolean valid() { return snapshot != null; }
        @Override public String toString() { return "DemandResolution[" + (code == null ? "OK" : code) + "]"; }
    }

    record Query(String reference,String sessionId,String rulesetId,String versionCode,String patientId) {
        @Override public String toString() { return "DemandQuery[redacted]"; }
    }
    record Snapshot(String reference,String revision,String contentHash,String sessionId,String rulesetId,String versionCode,
            String rulesetRowVersion,String patientId,boolean confirmed,List<VisitRegistrationRequest.ExamRequirement> requirements) {
        public Snapshot {
            if(requirements!=null) requirements=Collections.unmodifiableList(new ArrayList<>(requirements));
        }
        @Override public String toString() { return "DemandSnapshot[redacted]"; }
    }
}
