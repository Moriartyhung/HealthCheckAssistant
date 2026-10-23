package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.V2Authorization.Access;
import com.healthcheckassistant.v2.session.dto.*;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class SessionQueryService {
    private final SessionRepository repository;
    private final Clock clock;
    public SessionQueryService(SessionRepository repository, Clock clock) { this.repository = repository; this.clock = clock; }
    public SessionListResponse list(String status, String version, String from, String to, String page, String size, Access access) {
        return list(status,version,from,to,page,size,null,access);
    }
    public SessionListResponse list(String status, String version, String from, String to, String page, String size, String code, Access access) {
        if (status != null && !Set.of("DRAFT","OPEN","CLOSED","ARCHIVED").contains(status)) throw V2ApiException.invalid();
        if (version != null && (version.isBlank() || version.codePointCount(0,version.length()) > 64
                || !version.equals(version.strip()) || version.codePoints().anyMatch(Character::isISOControl))) throw V2ApiException.invalid();
        LocalDate first = date(from), last = date(to);
        if(code!=null && (code.isBlank() || code.codePointCount(0,code.length())>64 || !code.equals(code.strip())
                || code.codePoints().anyMatch(c->Character.isISOControl(c)||Character.isWhitespace(c)))) throw V2ApiException.invalid();
        if (first != null && last != null && last.isBefore(first)) throw V2ApiException.invalid();
        int p = integer(page,0,0,Integer.MAX_VALUE), s = integer(size,20,1,100);
        if (!access.preview() && Set.of("DRAFT","ARCHIVED").contains(status == null ? "" : status)) throw forbidden();
        var result = repository.list(new SessionQuery(status,version,first,last,p,s,access.preview(),code));
        OffsetDateTime evaluatedAt = OffsetDateTime.now(clock);
        return new SessionListResponse(result.items().stream().map(row -> { authorize(row,access); return response(row,evaluatedAt,access); }).toList(),result.total(),p,s);
    }
    public SessionResponse detail(String id, Access access) { return response(find(id,access),OffsetDateTime.now(clock),access); }
    public ReadinessResponse readiness(String id, Access access) { return assess(find(id,access),OffsetDateTime.now(clock),access); }
    public PreparationReportResponse preparationReport(String id, Access access) {
        validateId(id);
        var snapshot=repository.findPreparation(id).orElseThrow(() -> new V2ApiException(404,"SESSION_NOT_FOUND","找不到健檢場次"));
        var row=snapshot.session();
        authorize(row,access);
        var at=OffsetDateTime.now(clock);
        var readiness=assess(row,at,access);
        return new PreparationReportResponse(row.sessionId(),row.versionCode(),snapshot.rulesetRowVersion(),
                row.rowVersion(),row.stateRev(),row.activeCalRev(),at,readiness.assessmentStatus(),readiness,
                PreparationReportChecks.from(snapshot,readiness));
    }
    private static void validateId(String id) {
        if (id == null || !id.matches("[1-9][0-9]{0,18}")) throw V2ApiException.invalid();
    }
    private SessionSnapshot find(String id, Access access) {
        validateId(id);
        var row = repository.find(id).orElseThrow(() -> new V2ApiException(404,"SESSION_NOT_FOUND","找不到健檢場次"));
        authorize(row,access); return row;
    }
    private static void authorize(SessionSnapshot row, Access access) {
        if (!access.preview() && (!"APPROVED".equals(row.rulesetStatus()) || !"LIVE".equals(row.mode())
                || !Set.of("OPEN","CLOSED").contains(row.status()))) throw forbidden();
    }
    private static V2ApiException forbidden() { return new V2ApiException(403,"FORBIDDEN","無權預覽未發布或歷史場次"); }
    private static LocalDate date(String value) {
        if (value == null) return null;
        try { if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw V2ApiException.invalid();
            var result = LocalDate.parse(value); if (result.getYear() < 1) throw V2ApiException.invalid(); return result;
        } catch (DateTimeException exception) { throw V2ApiException.invalid(); }
    }
    private static int integer(String value, int fallback, int min, int max) {
        if (value == null) return fallback;
        try { if (!value.matches("0|[1-9][0-9]{0,9}")) throw V2ApiException.invalid();
            int result = Integer.parseInt(value); if (result < min || result > max) throw V2ApiException.invalid(); return result;
        } catch (NumberFormatException exception) { throw V2ApiException.invalid(); }
    }
    private SessionResponse response(SessionSnapshot row, OffsetDateTime at, Access access) {
        LocalDate localDate = null;
        try { if (row.startsAt() != null) localDate = row.startsAt().atZoneSameInstant(ZoneId.of(row.timezoneRegion())).toLocalDate(); }
        catch (DateTimeException exception) { /* Report invalid stored region in readiness, never replace it with the JVM zone. */ }
        return new SessionResponse(row.sessionId(),row.sessionCode(),row.rulesetId(),row.versionCode(),row.mode(),row.status(),
                row.startsAt(),row.endsAt(),row.timezoneRegion(),row.activeCalRev(),row.stateRev(),row.rowVersion(),localDate,assess(row,at,access));
    }
    private ReadinessResponse assess(SessionSnapshot row, OffsetDateTime at, Access access) {
        List<ReadinessBlocker> blockers = new ArrayList<>();
        if (!"APPROVED".equals(row.rulesetStatus()))
            for (String feature : List.of("REGISTER_VISIT","OPEN","EXECUTE","SCHEDULE")) add(blockers,"RULESET_NOT_APPROVED",feature,"rulesetStatus");
        if (!"LIVE".equals(row.mode())) add(blockers,"SESSION_NOT_LIVE","OPEN","mode");
        if (!"DRAFT".equals(row.status())) add(blockers,"SESSION_NOT_DRAFT","OPEN","status");
        if (row.startsAt() == null) add(blockers,"SESSION_DATE_MISSING","OPEN","startsAt");
        if (row.endsAt() == null) add(blockers,"SESSION_END_MISSING","OPEN","endsAt");
        if (row.startsAt() != null && row.endsAt() != null && !row.endsAt().isAfter(row.startsAt())) add(blockers,"SESSION_TIME_RANGE_INVALID","OPEN","endsAt");
        try {
            ZoneId zone = ZoneId.of(row.timezoneRegion());
            if (row.defaultStartLocal() == null) add(blockers,"START_POLICY_UNCONFIRMED","OPEN","defaultStartLocal");
            else if (row.startsAt() != null && !row.startsAt().atZoneSameInstant(zone).toLocalTime().equals(LocalTime.parse(row.defaultStartLocal())))
                add(blockers,"SESSION_START_POLICY_MISMATCH","OPEN","startsAt");
        } catch (DateTimeException exception) { add(blockers,"TIME_POLICY_INVALID","OPEN","timezoneRegion/defaultStartLocal"); }
        if (row.activeCalRev() == null || !"PUBLISHED".equals(row.calendarStatus()) || row.calendarPublishedAt() == null)
            add(blockers,"CALENDAR_UNPUBLISHED","OPEN","activeCalRev");
        if (row.capacityWindowCount() == 0) add(blockers,"CAPACITY_UNCONFIRMED","OPEN","capacityWindows");
        else add(blockers,"CAPACITY_NOT_FULLY_EVALUATED","OPEN","capacityWindows");
        if (row.offeringCount() == 0 || row.incompleteOfferingCount() > 0) add(blockers,"DEMAND_UNCONFIRMED","OPEN","offerings");
        // Counts are evidence of presence only, not G02/G03 validation of coverage, provenance, overlap or staff authority.
        add(blockers,"NOT_EVALUATED","OPEN","operationalGuards");
        for (String feature : List.of("REGISTER_VISIT","OPEN","EXECUTE")) add(blockers,"WRITE_AUTH_UNAVAILABLE",feature,"commandAuthorization");
        if (!access.canSaveDraft()) {
            add(blockers,"WRITE_AUTH_UNAVAILABLE","SAVE_DRAFT","commandAuthorization");
            add(blockers,"CSRF_FLOW_UNAVAILABLE","SAVE_DRAFT","commandCsrf");
        }
        add(blockers,"DEMAND_SOURCE_UNRESOLVED","REGISTER_VISIT","demandSourceRef");
        add(blockers,"WRITER_ISOLATION_UNAVAILABLE","REGISTER_VISIT","writerPolicy");
        add(blockers,"STATION_AUTH_UNAVAILABLE","EXECUTE","stationAuthorization");
        if (row.tokenTtlSec() == null || row.tokenTtlSec() <= 0) add(blockers,"TOKEN_POLICY_UNAPPROVED","EXECUTE","tokenTtlSec");
        add(blockers,"SOLVER_NOT_IMPLEMENTED","SCHEDULE","solver");
        return new ReadinessResponse(row.sessionId(),row.rulesetStatus(),row.stateRev(),row.rowVersion(),row.activeCalRev(),at,
                access.canSaveDraft(),false,false,false,false,List.copyOf(blockers),"PARTIALLY_EVALUATED");
    }
    private static void add(List<ReadinessBlocker> list, String code, String feature, String field) {
        list.add(new ReadinessBlocker(code,feature,field,"BLOCKER"));
    }
}
