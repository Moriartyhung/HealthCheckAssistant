package com.healthcheckassistant.v2.definition.dto;


public record OfferingResponse(String rulesetId, String offeringId, String examDefId, String checkpointId, String examCode, String checkpointCode, Long sourceMinutes, Long durationSec, Long resourceDemand, Long sourceLine, String sourceRef) {}
