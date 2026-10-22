package com.healthcheckassistant.v2.definition.dto;

import java.time.OffsetDateTime;

public record RulesetDetailResponse(String rulesetId, String versionCode, String status, String defaultStartLocal, OffsetDateTime approvedAt, String approvedBy, boolean previewOnly, boolean operationallyUsable, boolean schedulingReady, String sourceRef, String sourceHash, String rulesText, String arrivalOrderScope, String arrivalOrderStrength, Long arrivalOrderPenalty, Long tokenTtlSec, String rowVersion) {}
