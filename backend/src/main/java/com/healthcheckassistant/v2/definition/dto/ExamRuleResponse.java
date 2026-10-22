package com.healthcheckassistant.v2.definition.dto;


public record ExamRuleResponse(String rulesetId, String ruleId, String ruleCode, String ruleType, String fromExamId, String toExamId, String appliesVariant, String fromAnchor, String toAnchor, Long minLagSec, Long maxLagSec, String localTime, String strength, Long penalty, String sourceRef) {}
