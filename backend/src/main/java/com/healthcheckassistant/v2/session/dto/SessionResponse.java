package com.healthcheckassistant.v2.session.dto;
import java.time.LocalDate;
import java.time.OffsetDateTime;
public record SessionResponse(String sessionId, String sessionCode, String rulesetId, String versionCode,
        String mode, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String timezoneRegion,
        String activeCalRev, String stateRev, String rowVersion, LocalDate localDate, ReadinessResponse readiness) {}
