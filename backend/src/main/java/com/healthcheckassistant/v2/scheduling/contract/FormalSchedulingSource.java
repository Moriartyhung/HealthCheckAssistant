package com.healthcheckassistant.v2.scheduling.contract;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Trusted, read-only boundary. A future adapter must read these facts as one consistent view. */
@FunctionalInterface
public interface FormalSchedulingSource {
    Optional<View> current(String sessionId);

    enum Approval { APPROVED, SYNTHETIC_TEST_ONLY, UNAPPROVED, REVOKED }

    record Evidence(String revision, Approval approval, Instant validFrom, Instant expiresAt) {}

    record SubjectBinding(String patientId, String subjectRef, String occurrenceNo) {
        @Override public String toString() { return "SubjectBinding[redacted]"; }
    }

    /**
     * Projection uses the existing v0.2 payload, including operational windows, travel and rules.
     * Bindings are keyed by Visit ID and observation evidence by Visit ID. Neither goes on the wire.
     * rulesExpanded attests that the source checked applicability, including FIRST and LAST.
     */
    record View(SyntheticSnapshotProjection projection, Evidence evidence, boolean rulesExpanded,
                Map<String, SubjectBinding> subjects, Map<String, Evidence> observations) {
        public View {
            subjects = Map.copyOf(subjects);
            observations = Map.copyOf(observations);
        }

        @Override public String toString() { return "SchedulingSourceView[redacted]"; }
    }
}
