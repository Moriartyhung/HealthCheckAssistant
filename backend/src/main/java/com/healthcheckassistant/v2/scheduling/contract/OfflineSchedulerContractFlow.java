package com.healthcheckassistant.v2.scheduling.contract;

import java.time.Clock;
import java.util.Objects;

/** In-process entry point for a synthetic input/result pair and an out-of-band harness attestation. */
public final class OfflineSchedulerContractFlow {
    public enum Decision { ACCEPTED, REJECTED }
    public enum Stage { INPUT, SNAPSHOT_EVIDENCE, CANDIDATES, RESULT, JAVA_VERIFICATION }

    public record Verdict(Decision decision, Stage stage, String code, String status, String path) {}

    private final Clock clock;
    private final StrictSchedulerJsonReader reader;

    public OfflineSchedulerContractFlow(Clock clock, SyntheticSelectionEvidence selectionEvidence) {
        this.clock = Objects.requireNonNull(clock);
        reader = new StrictSchedulerJsonReader(selectionEvidence);
    }

    public Verdict evaluate(byte[] inputJson, byte[] resultJson, SyntheticSnapshotEvidence evidence) {
        Stage stage = Stage.INPUT;
        try {
            var input = reader.readInputEnvelope(inputJson);
            stage = Stage.SNAPSHOT_EVIDENCE;
            verifyEvidence(input, evidence);
            stage = Stage.CANDIDATES;
            reader.validateCandidates(input);
            stage = Stage.RESULT;
            var result = reader.readResult(resultJson, input);
            stage = Stage.JAVA_VERIFICATION;
            SchedulerIndependentResultValidator.verifyBoundResult(input, result);
            stage = Stage.SNAPSHOT_EVIDENCE;
            verifyEvidence(input, evidence);
            return new Verdict(Decision.ACCEPTED, Stage.JAVA_VERIFICATION, null, null, null);
        } catch (SchedulerContractException rejection) {

            return new Verdict(Decision.REJECTED, stage, rejection.code(), rejection.status(), rejection.path());
        }
    }

    private void verifyEvidence(UnifiedSchedulingInput input, SyntheticSnapshotEvidence evidence) {
        if (evidence == null) {
            throw new SchedulerContractException("DATA_INCOMPLETE", "SNAPSHOT_EVIDENCE_MISSING", "$/payload");
        }
        if (!input.snapshotId().equals(evidence.snapshotId())
                || !input.snapshotHash().equals(evidence.snapshotHash())
                || !input.inputHash().equals(evidence.inputHash())
                || !SchedulerContractHashes.baseRevisionHash(input.payload()).equals(evidence.baseRevisionHash())) {
            throw new SchedulerContractException("INPUT_INVALID", "SNAPSHOT_EVIDENCE_MISMATCH", "$/payload");
        }
        var now = clock.instant();
        if (now.isBefore(evidence.validFrom()) || !now.isBefore(evidence.expiresAt())) {
            throw new SchedulerContractException("STALE_SNAPSHOT", "SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY", "$/payload");
        }
    }
}
