package com.healthcheckassistant.v2.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;

@Schema(description="Read-only partial assessment from one SELECT snapshot. Does not approve rules or authorize commands.",
        requiredProperties={"sessionId","versionCode","rulesetRowVersion","sessionRowVersion","stateRev","activeCalRev",
                "evaluatedAt","assessmentStatus","readiness","checks"})
public record PreparationReportResponse(String sessionId, String versionCode,
        @Schema(types={"string","null"}) String rulesetRowVersion, String sessionRowVersion, String stateRev,
        @Schema(types={"string","null"}) String activeCalRev, OffsetDateTime evaluatedAt, String assessmentStatus,
        ReadinessResponse readiness, List<PreparationCheckResponse> checks) {}
