package com.healthcheckassistant.v2.registration;

import java.util.Optional;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;

/** External trusted registry port. Input files cannot confer approval. No publisher is provided. */
@FunctionalInterface
public interface DemandCatalogAccess {
    Optional<View> current(String manifestId,String revision);
    enum Status { VALIDATED, APPROVED, REVOKED, SUPERSEDED }
    record View(Catalog catalog,Status status,String generation,String approvedCatalogHash) {
        @Override public String toString() { return "DemandCatalogView[redacted]"; }
    }
    static DemandCatalogAccess unavailable() { return (manifestId,revision)->Optional.empty(); }
}
