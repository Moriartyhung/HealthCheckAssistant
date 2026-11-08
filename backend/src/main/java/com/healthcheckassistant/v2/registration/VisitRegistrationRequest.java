package com.healthcheckassistant.v2.registration;

import java.util.*;

/** Draft in-process input only: no HTTP binding, authorization, transaction or ID allocation. */
public record VisitRegistrationRequest(
        String requestKey,String patientId,String occurrenceNo,
        String expectedRulesetRowVersion,String expectedSessionRowVersion,String expectedStateRev,String expectedScopeGeneration,
        String releaseAt,String dueAt,String mobilityProfile,String demandSourceRef,List<ExamRequirement> examRequirements) {
    public VisitRegistrationRequest {
        if(examRequirements!=null) examRequirements=Collections.unmodifiableList(new ArrayList<>(examRequirements));
    }
    public record ExamRequirement(String examCode,String occurrenceNo,String variantCode,Boolean required,
            String earliestStartAt,String latestEndAt) {}
    @Override public String toString() { return "VisitRegistrationRequest[redacted]"; }
}
