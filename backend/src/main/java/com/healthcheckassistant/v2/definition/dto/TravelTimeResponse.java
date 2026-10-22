package com.healthcheckassistant.v2.definition.dto;


public record TravelTimeResponse(String rulesetId, String travelId, String travelCode, String recordKind, String fromLocationId, String toLocationId, String mobilityProfile, Long minSec, Long maxSec, String sourceRef) {}
