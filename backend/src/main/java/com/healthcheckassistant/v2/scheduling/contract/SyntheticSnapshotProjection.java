package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Objects;

/** Explicit offline facts and derived rows in the existing v0.2 payload shape. */
public record SyntheticSnapshotProjection(String correlationId, String snapshotId, ObjectNode payload) {
    public SyntheticSnapshotProjection {
        payload = Objects.requireNonNull(payload).deepCopy();
    }

    @Override public ObjectNode payload() {
        return payload.deepCopy();
    }

    @Override public String toString() {
        return "SyntheticSnapshotProjection[redacted]";
    }
}
