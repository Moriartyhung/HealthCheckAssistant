package com.healthcheckassistant.v2.visit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

@Schema(requiredProperties={"taskId","visitId","sessionId","rulesetId","examDefId","examCode","examName","occurrenceNo","variantCode","required","status","earliestStartAt","latestEndAt","completedAt","sourceKind","rowVersion"})
public record TaskResponse(
        String taskId,
        String visitId,
        String sessionId,
        String rulesetId,
        String examDefId,
        String examCode,
        String examName,
        String occurrenceNo,
        String variantCode,
        boolean required,
        String status,
        @Schema(types={"string","null"},format="date-time") OffsetDateTime earliestStartAt,
        @Schema(types={"string","null"},format="date-time") OffsetDateTime latestEndAt,
        @Schema(types={"string","null"},format="date-time") OffsetDateTime completedAt,
        String sourceKind,
        String rowVersion) {}
