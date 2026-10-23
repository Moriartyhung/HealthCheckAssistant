package com.healthcheckassistant.v2.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description="One diagnostic observation; PASS applies only to this named condition, never operational authorization.",
        requiredProperties={"code","feature","field","status","reasonCode","sourceRef"})
public record PreparationCheckResponse(String code, String feature, String field, Status status,
        String reasonCode, @Schema(types={"string","null"}) String sourceRef) {
    public enum Status { PASS, BLOCKED, UNKNOWN, NOT_EVALUATED }
}
