package com.healthcheckassistant.v2.registration;

import java.time.OffsetDateTime;
import java.util.*;

/** Immutable validated-input plan only. It grants no permission to register, write, open a session or execute an exam. */
public record RegistrationPlan(String sessionId,String rulesetId,String versionCode,String patientId,String occurrenceNo,
        String requestKey,Versions versions,SourceEvidence source,List<PlannedExam> requirements,
        List<HardConstraint> constraints,List<RegistrationIssue> warnings,OffsetDateTime releaseAt,OffsetDateTime dueAt,
        String mobilityProfile) {
    public RegistrationPlan {
        Objects.requireNonNull(versions);Objects.requireNonNull(source);
        requirements=List.copyOf(requirements);constraints=List.copyOf(constraints);warnings=List.copyOf(warnings);
    }
    public record Versions(String rulesetRowVersion,String sessionRowVersion,String stateRev,String scopeGeneration) {}
    public record SourceEvidence(String reference,String revision,String contentHash,String policyReference) {}
    public record PlannedExam(String rulesetId,String examDefId,String examCode,String flowRole,String occurrenceNo,String variantCode,
            boolean required,OffsetDateTime earliestStartAt,OffsetDateTime latestEndAt) {}
    public record HardConstraint(String ruleCode,String fromExamId,String toExamId,String fromAnchor,String toAnchor,
            Long minLagSec,Long maxLagSec) {}
    @Override public String toString() { return "RegistrationPlan[planning-only, redacted]"; }
}
