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

    static void requireValid(UnifiedSchedulingInput input, SyntheticSnapshotEvidence evidence, Instant now) {
        if (evidence == null) {
            throw new SchedulerContractException("DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING", "$/payload");
        }
        if (!input.snapshotId().equals(evidence.snapshotId())
                || !input.snapshotHash().equals(evidence.snapshotHash())
                || !input.inputHash().equals(evidence.inputHash())
                || !SchedulerContractHashes.baseRevisionHash(input.payload()).equals(evidence.baseRevisionHash())) {
            throw new SchedulerContractException("INPUT_INVALID", "SNAPSHOT_EVIDENCE_MISMATCH", "$/payload");
        }

        if (now.isBefore(evidence.validFrom()) || !now.isBefore(evidence.expiresAt())) {
            throw new SchedulerContractException("STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY", "$/payload");
        }
    }
}
