package com.healthcheckassistant.v2.scheduling.contract;

import java.time.Duration;

/** SYNTHETIC fixture replay. This stub performs no optimization and receives no attestation. */
final class SyntheticHandAuthoredSolverStub implements SolverAdapter {
    private final byte[] response;

    SyntheticHandAuthoredSolverStub(byte[] handAuthoredResult) {
        response = handAuthoredResult.clone();
    }

    @Override public byte[] solve(byte[] inputJson, Duration budget) {
        return response.clone();
    }
}
