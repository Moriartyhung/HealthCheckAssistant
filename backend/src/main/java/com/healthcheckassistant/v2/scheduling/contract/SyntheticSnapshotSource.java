package com.healthcheckassistant.v2.scheduling.contract;

import java.util.Objects;
import java.util.Optional;

/** In-process harness port for the current attestation of an explicitly supplied synthetic projection. */
@FunctionalInterface
public interface SyntheticSnapshotSource {
    Optional<Attestation> current(String snapshotId);

    record Attestation(SyntheticSnapshotEvidence evidence, boolean revoked) {
        public Attestation {
            Objects.requireNonNull(evidence);
        }
    }
}
