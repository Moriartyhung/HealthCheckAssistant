package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.session.dto.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.healthcheckassistant.v2.session.dto.PreparationCheckResponse.Status.*;

/** Pure interpretation of observed metadata and the existing readiness. Never an approval evaluator. */
final class PreparationReportChecks {
    private PreparationReportChecks() {}
    private static final String GUARDS="docs/v2/phase-02a/07-final-design-validation.md#5";
    private static final Set<String> UNEVALUATED=Set.of("NOT_EVALUATED","CAPACITY_NOT_FULLY_EVALUATED",
            "DEMAND_SOURCE_UNRESOLVED","WRITER_ISOLATION_UNAVAILABLE","STATION_AUTH_UNAVAILABLE","SOLVER_NOT_IMPLEMENTED");

    static List<PreparationCheckResponse> from(SessionRepository.PreparationSnapshot snapshot, ReadinessResponse readiness) {
        var row=snapshot.session();
        var checks=new ArrayList<PreparationCheckResponse>();
        for(var blocker:readiness.blockers()) {
            boolean notEvaluated=UNEVALUATED.contains(blocker.code())
                    || ("WRITE_AUTH_UNAVAILABLE".equals(blocker.code()) && !"SAVE_DRAFT".equals(blocker.feature()));
            checks.add(new PreparationCheckResponse(blocker.code(),blocker.feature(),blocker.field(),
                    notEvaluated ? NOT_EVALUATED : BLOCKED,blocker.code(),source(blocker.field())));
        }
        // Existence and recorded status are evidence only for the named metadata check.
        if("APPROVED".equals(row.rulesetStatus()))
            checks.add(new PreparationCheckResponse("RULESET_APPROVAL_RECORDED","PREPARATION","rulesetStatus",
                    PASS,"APPROVED_STATUS_RECORDED","HEALTH_CHECK.HC_RULESET.STATUS"));
        if(row.startsAt()!=null)
            checks.add(new PreparationCheckResponse("SESSION_START_RECORDED","PREPARATION","startsAt",
                    PASS,"RECORDED_VALUE_ONLY","HEALTH_CHECK.HC_SESSION.STARTS_AT"));
        if(row.endsAt()!=null)
            checks.add(new PreparationCheckResponse("SESSION_END_RECORDED","PREPARATION","endsAt",
                    PASS,"RECORDED_VALUE_ONLY","HEALTH_CHECK.HC_SESSION.ENDS_AT"));
        boolean sourceKnown=snapshot.sourceRef()!=null && !snapshot.sourceRef().isBlank();
        checks.add(new PreparationCheckResponse("RULESET_SOURCE","PREPARATION","sourceRef",
                sourceKnown ? NOT_EVALUATED : UNKNOWN,sourceKnown ? "SOURCE_NOT_VERIFIED" : "SOURCE_REF_MISSING",
                sourceKnown ? snapshot.sourceRef() : null));
        boolean revisionKnown=snapshot.rulesetRowVersion()!=null;
        checks.add(new PreparationCheckResponse("RULESET_REVISION","PREPARATION","rulesetRowVersion",
                revisionKnown ? PASS : UNKNOWN,revisionKnown ? "RECORDED_VALUE_ONLY" : "RULESET_REVISION_MISSING",
                "HEALTH_CHECK.HC_RULESET.ROW_VERSION"));
        checks.add(new PreparationCheckResponse("RULESET_GUARDS_NOT_EVALUATED","PREPARATION","rulesetGuards",
                NOT_EVALUATED,"G01_NOT_IMPLEMENTED",GUARDS));
        checks.add(new PreparationCheckResponse("TRAVEL_NOT_EVALUATED","SCHEDULE","travelEdges",
                NOT_EVALUATED,"REQUIRED_TRAVEL_NOT_EVALUATED",GUARDS));
        return List.copyOf(checks);
    }
    private static String source(String field) {
        return switch(field) {
            case "rulesetStatus" -> "HEALTH_CHECK.HC_RULESET.STATUS";
            case "mode" -> "HEALTH_CHECK.HC_SESSION.MODE";
            case "status" -> "HEALTH_CHECK.HC_SESSION.STATUS";
            case "startsAt" -> "HEALTH_CHECK.HC_SESSION.STARTS_AT";
            case "endsAt" -> "HEALTH_CHECK.HC_SESSION.ENDS_AT";
            case "defaultStartLocal" -> "HEALTH_CHECK.HC_RULESET.DEFAULT_START_LOCAL";
            case "timezoneRegion/defaultStartLocal" -> "HEALTH_CHECK.HC_SESSION.TIMEZONE_REGION;HEALTH_CHECK.HC_RULESET.DEFAULT_START_LOCAL";
            case "activeCalRev" -> "HEALTH_CHECK.HC_SESSION.ACTIVE_CAL_REV;HEALTH_CHECK.HC_CAL_REV";
            case "capacityWindows" -> "HEALTH_CHECK.HC_CP_WINDOW";
            case "offerings" -> "HEALTH_CHECK.HC_OFFERING";
            case "tokenTtlSec" -> "HEALTH_CHECK.HC_RULESET.TOKEN_TTL_SEC";
            case "commandAuthorization","commandCsrf" -> "backend/src/main/java/com/healthcheckassistant/v2/security";
            default -> GUARDS;
        };
    }
}
