package com.healthcheckassistant.v2.scheduling.contract;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeoutException;

/** A replaceable byte boundary for one offline v0.2 run. */
@FunctionalInterface
public interface SolverAdapter {
    /** Return the original result bytes. Honor the budget and interruption where the transport permits. */
    byte[] solve(byte[] inputJson, Duration budget)
            throws Unavailable, IOException, TimeoutException, InterruptedException;

    final class Unavailable extends Exception {
        public Unavailable() {
            super("Solver unavailable");
        }
    }
}
