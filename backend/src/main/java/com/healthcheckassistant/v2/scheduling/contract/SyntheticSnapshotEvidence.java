package com.healthcheckassistant.v2.scheduling.contract;

import java.time.Instant;
import java.util.Objects;

/**
 * Non-wire attestation of the source, scope, policy and completeness of one synthetic input.
 * Construct only in the trusted harness using an independently pinned input.
 */
public record SyntheticSnapshotEvidence(String snapshotId, String snapshotHash, String inputHash,
                                        String baseRevisionHash, Instant validFrom, Instant expiresAt) {
    public SyntheticSnapshotEvidence {
        Objects.requireNonNull(snapshotId);
        Objects.requireNonNull(snapshotHash);
        Objects.requireNonNull(inputHash);
        Objects.requireNonNull(baseRevisionHash);
        Objects.requireNonNull(validFrom);
        Objects.requireNonNull(expiresAt);
        if (!validFrom.isBefore(expiresAt)) {
            throw new IllegalArgumentException("Evidence validity interval must be positive");
        }
    }
}
