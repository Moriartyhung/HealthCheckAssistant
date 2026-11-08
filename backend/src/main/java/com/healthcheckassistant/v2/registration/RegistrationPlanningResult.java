package com.healthcheckassistant.v2.registration;

import java.util.*;

public record RegistrationPlanningResult(Optional<RegistrationPlan> plan,List<RegistrationIssue> blockers,List<RegistrationIssue> warnings) {
    public RegistrationPlanningResult {
        Objects.requireNonNull(plan);blockers=List.copyOf(blockers);warnings=List.copyOf(warnings);
        if(plan.isPresent()!=blockers.isEmpty()) throw new IllegalArgumentException("A plan exists exactly when validation has no blockers");
    }
    public static RegistrationPlanningResult blocked(List<RegistrationIssue> blockers,List<RegistrationIssue> warnings) {
        return new RegistrationPlanningResult(Optional.empty(),blockers,warnings);
    }
    public static RegistrationPlanningResult success(RegistrationPlan plan) {
        return new RegistrationPlanningResult(Optional.of(plan),List.of(),plan.warnings());
    }
}
