package com.healthcheckassistant.v2.scheduling.contract;

import java.time.Clock;
import java.util.Objects;

/** Validates one projection against the current, independently pinned harness evidence. */
final class SnapshotProjectionValidator {
    record CheckedSnapshot(UnifiedSchedulingInput input, SyntheticSnapshotSource.Attestation attestation) {}

    private final Clock clock;
    private final SyntheticSnapshotSource source;
    private final StrictSchedulerJsonReader reader;

    SnapshotProjectionValidator(Clock clock, SyntheticSnapshotSource source,
                                SyntheticSelectionEvidence selectionEvidence) {
        this(new StrictSchedulerJsonReader(selectionEvidence), clock, source);
    }

    SnapshotProjectionValidator(StrictSchedulerJsonReader reader, Clock clock, SyntheticSnapshotSource source) {
        this.clock = Objects.requireNonNull(clock);
        this.source = Objects.requireNonNull(source);
        this.reader = Objects.requireNonNull(reader);
    }

    UnifiedSchedulingInput validate(byte[] inputJson) {
        return validateAndPin(inputJson).input();
    }

    CheckedSnapshot validateAndPin(byte[] inputJson) {
        var input = reader.readInputEnvelope(inputJson);
        var before = current(input);
        reader.validateCandidates(input);
        var checked = new CheckedSnapshot(input, before);
        requireUnchanged(checked);
        return checked;
    }

    void requireUnchanged(CheckedSnapshot checked) {
        if (!checked.attestation().equals(current(checked.input()))) {
            throw new SchedulerContractException("STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_CHANGED", "$/payload");
        }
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
