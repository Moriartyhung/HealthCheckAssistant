package com.healthcheckassistant.v2.session;
import java.time.OffsetDateTime;
/** Internal, single-statement snapshot; never serialized directly. */
public record SessionSnapshot(String sessionId, String sessionCode, String rulesetId, String versionCode,
        String mode, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String timezoneRegion,
        String activeCalRev, String stateRev, String rowVersion, String rulesetStatus, String defaultStartLocal,
        Long tokenTtlSec, String calendarStatus, OffsetDateTime calendarPublishedAt,
        long capacityWindowCount, long offeringCount, long incompleteOfferingCount) {}
