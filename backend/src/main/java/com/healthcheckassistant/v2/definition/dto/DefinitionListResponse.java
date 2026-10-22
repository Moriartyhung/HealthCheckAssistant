package com.healthcheckassistant.v2.definition.dto;

import java.util.List;

public record DefinitionListResponse<T>(List<T> items, int total, String versionCode, String rulesetStatus, boolean previewOnly) {}
