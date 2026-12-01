package com.healthcheckassistant.v2.scheduling.oracle;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * 06D-2 Option 1: the controllable clock of the SYNTHETIC_TEST_ONLY source provider. Time moves only when a test
 * calls {@link #set} or {@link #advance}; the system clock is never consulted.
 */
public final class SyntheticClock extends Clock {
    private final Object lock;
    private final Instant[] now;
    private final ZoneId zone;

    public SyntheticClock(Instant start) {
        this(new Object(), new Instant[]{Objects.requireNonNull(start)}, ZoneOffset.UTC);
    }

    private SyntheticClock(Object lock, Instant[] now, ZoneId zone) {
        this.lock = lock;
        this.now = now;
        this.zone = zone;
    }

    public void set(Instant instant) {
        Objects.requireNonNull(instant);
        synchronized (lock) { now[0] = instant; }
    }

    public void advance(Duration step) {
        if (step == null || step.isNegative()) throw new IllegalArgumentException("synthetic time only moves forward");
        synchronized (lock) { now[0] = now[0].plus(step); }
    }

    @Override public Instant instant() {
        synchronized (lock) { return now[0]; }
    }

    @Override public ZoneId getZone() { return zone; }

    /** Same controllable time, another zone; both views move together. */
    @Override public Clock withZone(ZoneId other) { return new SyntheticClock(lock, now, Objects.requireNonNull(other)); }

    @Override public String toString() { return "SyntheticClock[" + instant() + "]"; }
}
