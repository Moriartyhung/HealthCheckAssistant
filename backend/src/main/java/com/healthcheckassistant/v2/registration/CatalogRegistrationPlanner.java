package com.healthcheckassistant.v2.registration;

import java.util.*;
import java.util.function.Supplier;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;

/** Pure planning wrapper, not write authorization. Any future writer must recheck source approval and generation. */
public final class CatalogRegistrationPlanner {
    private final CatalogDemandSource source;
    private final RegistrationPlanner planner;
    public CatalogRegistrationPlanner() { this(new CatalogDemandSource()); }
    public CatalogRegistrationPlanner(DemandCatalogAccess access,Supplier<Evidence> evidence) { this(new CatalogDemandSource(access,evidence)); }
    public CatalogRegistrationPlanner(CatalogDemandSource source) {
        this.source=Objects.requireNonNull(source);this.planner=new RegistrationPlanner(source);
    }
    public Result plan(VisitRegistrationRequest request,RegistrationContext context) {
        var issues=new ArrayList<Issue>();
        if(request!=null) {
            if(!"1".equals(request.occurrenceNo())) issues.add(issue("VISIT_OCCURRENCE_UNSUPPORTED","occurrenceNo"));
            if(request.releaseAt()!=null || request.dueAt()!=null || request.mobilityProfile()!=null)
                issues.add(issue("VISIT_METADATA_UNSUPPORTED","visitMetadata"));
        }
        if(!issues.isEmpty()) return new Result(Optional.empty(),issues,List.of(),List.of());
        if(request==null || context==null) {
            var failed=planner.plan(request,context);
            return new Result(Optional.empty(),List.of(),failed.blockers(),failed.warnings());
        }
        var query=new DemandSource.Query(request.demandSourceRef(),context.sessionId(),context.rulesetId(),context.versionCode(),request.patientId());
        var before=source.inspect(query);
        if(!before.valid()) return denied(before.code(),List.of(),List.of());
        if(!Objects.equals(context,before.evidence().context())) return denied("SOURCE_CONTEXT_MISMATCH",List.of(),List.of());
        var planned=planner.plan(request,context);
        var after=source.inspect(query);
        if(!after.valid()) return denied(after.code(),planned.blockers(),planned.warnings());
        if(!before.same(after)) return denied("SOURCE_GENERATION_CHANGED",planned.blockers(),planned.warnings());
        return new Result(planned.plan(),List.of(),planned.blockers(),planned.warnings());
    }
    private static Issue issue(String code,String field) { return new Issue(code,field,0,0,0); }
    private static Result denied(String code,List<RegistrationIssue> blockers,List<RegistrationIssue> warnings) {
        return new Result(Optional.empty(),List.of(issue(code,"demandSourceRef")),blockers,warnings);
    }
    public record Result(Optional<RegistrationPlan> plan,List<Issue> sourceBlockers,List<RegistrationIssue> blockers,List<RegistrationIssue> warnings) {
        public Result {
            Objects.requireNonNull(plan);sourceBlockers=List.copyOf(sourceBlockers);blockers=List.copyOf(blockers);warnings=List.copyOf(warnings);
            if(plan.isPresent()!= (sourceBlockers.isEmpty() && blockers.isEmpty())) throw new IllegalArgumentException("Plan requires no blockers");
        }
        @Override public String toString() { return "CatalogRegistrationResult[planPresent="+plan.isPresent()+", sourceBlockers="+sourceBlockers.size()+", blockers="+blockers.size()+"]"; }
    }
}
