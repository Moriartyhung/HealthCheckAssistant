package com.healthcheckassistant.v2.visit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

@Schema(requiredProperties={"visitId","sessionId","rulesetId","patientId","occurrenceNo","flowMode","status","arrivalSeq","checkedInAt","releaseAt","dueAt","mobilityProfile","rowVersion"})
public record VisitResponse(
        String visitId,
        String sessionId,
        String rulesetId,
        String patientId,
        String occurrenceNo,
        String flowMode,
        String status,
        @Schema(types={"string","null"}) String arrivalSeq,
        @Schema(types={"string","null"},format="date-time") OffsetDateTime checkedInAt,
        @Schema(types={"string","null"},format="date-time") OffsetDateTime releaseAt,
        @Schema(types={"string","null"},format="date-time") OffsetDateTime dueAt,
        @Schema(types={"string","null"}) String mobilityProfile,
        String rowVersion) {}
