package com.healthcheckassistant.v2.registration;

import java.util.Optional;

/** Default has no production demand data, database or network dependency. */
public final class UnavailableDemandSource implements DemandSource {
    @Override public Optional<Snapshot> resolve(Query query) { return Optional.empty(); }
}
