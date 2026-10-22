package com.healthcheckassistant.v2.session;
import java.time.OffsetDateTime;

final class SessionFixtures {
    static final String ID = "9999999999999999999";
    static final String RS = "9999999999999999998";
    static SessionSnapshot draft() { return row("DRAFT","DRAFT",null,null,false); }
    static SessionSnapshot row(String rulesetStatus,String sessionStatus,String active,String calendar,boolean complete) {
        return new SessionSnapshot(ID,"fixture-session",RS,"TCHR2026_608BA873D2379FB0B04A","LIVE",sessionStatus,
                OffsetDateTime.parse("2026-10-19T08:00:00+08:00"),
                complete ? OffsetDateTime.parse("2026-10-19T10:00:00.123456+08:00") : null,"Asia/Taipei",
                active,"9999999999999999997","9999999999999999996",rulesetStatus,"08:00",
                complete ? 600L : null,calendar,calendar == null ? null : OffsetDateTime.parse("2026-10-18T18:00:00+08:00"),
                complete ? 2 : 0,43,complete ? 0 : 43);
    }
    static SessionSnapshot times(SessionSnapshot row,OffsetDateTime start,OffsetDateTime end,String zone) {
        return new SessionSnapshot(row.sessionId(),row.sessionCode(),row.rulesetId(),row.versionCode(),row.mode(),row.status(),
                start,end,zone,row.activeCalRev(),row.stateRev(),row.rowVersion(),row.rulesetStatus(),row.defaultStartLocal(),
                row.tokenTtlSec(),row.calendarStatus(),row.calendarPublishedAt(),row.capacityWindowCount(),row.offeringCount(),row.incompleteOfferingCount());
    }
}
