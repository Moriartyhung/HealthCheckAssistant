package com.healthcheckassistant.v2.definition.dto;

import java.util.List;

public record RulesetListResponse(List<RulesetSummary> items, int total) {}
