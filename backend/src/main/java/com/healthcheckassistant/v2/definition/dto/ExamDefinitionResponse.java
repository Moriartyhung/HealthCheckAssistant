package com.healthcheckassistant.v2.definition.dto;


public record ExamDefinitionResponse(String rulesetId, String examDefId, String examCode, String examName, String kind, String flowRole, String fastingMode, Long minFastSec) {}
