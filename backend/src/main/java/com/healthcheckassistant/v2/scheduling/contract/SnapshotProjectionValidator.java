package com.healthcheckassistant.v2.scheduling.contract;

import java.time.Clock;
import java.util.Objects;

/** Validates one projection against the current, independently pinned harness evidence. */
final class SnapshotProjectionValidator {
    private final Clock clock;
    private final SyntheticSnapshotSource source;
    private final StrictSchedulerJsonReader reader;

    SnapshotProjectionValidator(Clock clock, SyntheticSnapshotSource source,
                                SyntheticSelectionEvidence selectionEvidence) {
        this.clock = Objects.requireNonNull(clock);
        this.source = Objects.requireNonNull(source);
        reader = new StrictSchedulerJsonReader(selectionEvidence);
    }

    UnifiedSchedulingInput validate(byte[] inputJson) {
        var input = reader.readInputEnvelope(inputJson);
        var before = current(input);
        reader.validateCandidates(input);
        var after = current(input);
        if (!before.equals(after)) {
            throw new SchedulerContractException("STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_CHANGED", "$/payload");
        }
        return input;
    }

    private SyntheticSnapshotSource.Attestation current(UnifiedSchedulingInput input) {
        var found = source.current(input.snapshotId());
        if (found == null || found.isEmpty()) {
            throw new SchedulerContractException("DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING", "$/payload");
        }
        var attestation = found.get();
        if (attestation.revoked()) {
            throw new SchedulerContractException("STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_REVOKED", "$/payload");
        }
        SyntheticSnapshotEvidence.requireValid(input, attestation.evidence(), clock.instant());
        return attestation;
    }
}
