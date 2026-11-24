package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Clock;

/** Produces a validated v0.2 snapshot from explicitly prepared synthetic rows. */
public final class OfflineSnapshotExporter {
    private final SnapshotProjectionValidator validator;

    public OfflineSnapshotExporter(Clock clock, SyntheticSnapshotSource source,
                                   SyntheticSelectionEvidence selectionEvidence) {
        validator = new SnapshotProjectionValidator(clock, source, selectionEvidence);
    }

    /** baseRevisionHash is carried out of band. The input envelope retains its seven wire keys. */
    public record Export(byte[] inputJson, String snapshotHash, String inputHash, String baseRevisionHash) {
        public Export {
            inputJson = inputJson.clone();
        }

        @Override public byte[] inputJson() {
            return inputJson.clone();
        }
    }

    /** Returns canonical bytes or throws a SchedulerContractException carrying status, code and path. */
    public Export export(SyntheticSnapshotProjection projection) {
        var payload = projection.payload();
        var envelope = JsonNodeFactory.instance.objectNode();
        envelope.put("contractVersion", "hc-scheduler/0.2-proposal");
        envelope.put("hashProfile", "JCS-SHA256-V1");
        envelope.put("correlationId", projection.correlationId());
        envelope.put("snapshotId", projection.snapshotId());
        envelope.set("payload", payload);

        for (String key : SchedulerContractHashes.FACT_KEYS) {
            if (!payload.has(key)) {
                throw new SchedulerContractException("DATA_INCOMPLETE", "MISSING_FACT", "$/payload/" + key);
            }
        }
        envelope.put("snapshotHash", SchedulerContractHashes.snapshotHash(payload));
        envelope.put("inputHash", SchedulerContractHashes.inputHash(envelope));

        byte[] inputJson = SchedulerContractHashes.canonical(envelope);
        var validated = validator.validate(inputJson);
        return new Export(inputJson, validated.snapshotHash(), validated.inputHash(),
                SchedulerContractHashes.baseRevisionHash(validated.payload()));
    }
}
