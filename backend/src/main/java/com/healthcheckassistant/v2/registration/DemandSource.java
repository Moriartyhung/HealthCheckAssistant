package com.healthcheckassistant.v2.registration;

import java.util.*;

/** Trusted personal-demand port. Implementations must verify immutable source content and provenance, not fetch arbitrary request URLs. */
@FunctionalInterface
public interface DemandSource {
    Optional<Snapshot> resolve(Query query);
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
