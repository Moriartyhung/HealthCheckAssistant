package com.healthcheckassistant.v2.session.dto;
import java.time.OffsetDateTime;
import java.util.List;
public record ReadinessResponse(String sessionId, String rulesetStatus, String stateRev, String rowVersion,
        String activeCalRev, OffsetDateTime evaluatedAt, boolean canSaveDraft, boolean canRegisterVisit,
        boolean canOpen, boolean canExecute, boolean schedulingReady, List<ReadinessBlocker> blockers,
        String assessmentStatus) {}
