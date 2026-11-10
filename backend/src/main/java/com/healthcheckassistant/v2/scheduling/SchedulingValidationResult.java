package com.healthcheckassistant.v2.scheduling;

import java.util.List;

/** Structural DRAFT validation only. A successful result does not authorize solve/publication. */
public record SchedulingValidationResult(Status status,List<Issue> issues) {
    public SchedulingValidationResult { issues=List.copyOf(issues); }
    public enum Status { STRUCTURALLY_VALID_DRAFT, DATA_INCOMPLETE, INVALID_INPUT }
    /** Bounded code/path-only diagnostics never echo input values or subject information. */
    public record Issue(String code,String field) {}
}
