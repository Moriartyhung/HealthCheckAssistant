package com.healthcheckassistant.v2.definition.dto;


public record CheckpointResponse(String rulesetId, String checkpointId, String checkpointCode, String checkpointName, String locationId, String legacyStationId, Long sourceLine, String sourceRef, LocationResponse location) {}
