package com.healthcheckassistant.v2.definition.dto;

import java.time.OffsetDateTime;

public record RulesetSummary(String rulesetId, String versionCode, String status, String defaultStartLocal, OffsetDateTime approvedAt, String approvedBy, boolean previewOnly, boolean operationallyUsable, boolean schedulingReady) {}
