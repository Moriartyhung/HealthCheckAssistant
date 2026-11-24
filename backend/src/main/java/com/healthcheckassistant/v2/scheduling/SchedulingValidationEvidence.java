package com.healthcheckassistant.v2.scheduling;

import java.util.List;

/** Trusted Java caller attestations, NEVER wire JSON approval flags. No provider is supplied.
 * Caller must independently establish approval, freshness, complete capacity timeline,
 * required directed edges under approved derivation policy, lock and observation completeness.
 * This validator cannot query Oracle/auth or verify these claims. Evidence binds the whole
 * supplied snapshot/hash; it does not compute or prescribe a canonical hashing algorithm.
 */
public interface SchedulingValidationEvidence {
    String correlationId(); String snapshotId(); String inputHash();
    /** Exact immutable snapshot verified by the trusted caller; null fails closed. */
    default SchedulingInput verifiedSnapshot(){return null;}
    boolean scopeAndSourcesApproved();
    boolean schedulingPolicyConfirmed();
    boolean objectivePolicyConfirmed();
    boolean capacityCoverageComplete();
    boolean actualAndManualLocksComplete();
    boolean initialLocationsAndObservationsComplete();
    /** null means unknown coverage; empty means a trusted policy established no edges required. */
    List<EdgeKey> requiredEdges();
    List<TravelSelection> travelSelections();
    record EdgeKey(String fromLocationId,String toLocationId,String mobilityProfile) {}
    /** Explicit approved selection, never synthesized from min/max. */
    record TravelSelection(String travelId,String policyRef,Long chosenSeconds) {}
}
