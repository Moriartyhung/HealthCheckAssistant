package com.healthcheckassistant.v2.definition.dto;


public record LocationResponse(String rulesetId, String locationId, String locationCode, String locationName, String buildingName, String floorLabel) {}
