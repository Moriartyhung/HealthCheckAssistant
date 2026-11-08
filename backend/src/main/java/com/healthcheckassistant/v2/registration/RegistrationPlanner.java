package com.healthcheckassistant.v2.registration;

import java.math.BigInteger;
import java.nio.*;
import java.nio.charset.*;
import java.time.OffsetDateTime;
import java.util.*;
import static com.healthcheckassistant.v2.registration.RegistrationInputValidator.*;
import static com.healthcheckassistant.v2.registration.RegistrationIssue.Code.*;

/** Pure planning API. No Spring registration, authorization decision, persistence or production policy provider. */
public final class RegistrationPlanner {
    private final DemandSource source;
    public RegistrationPlanner() { this(new UnavailableDemandSource()); }
    public RegistrationPlanner(DemandSource source) { this.source=Objects.requireNonNull(source); }

    public RegistrationPlanningResult plan(VisitRegistrationRequest request,RegistrationContext context) {
        var blockers=new ArrayList<RegistrationIssue>();var warnings=new ArrayList<RegistrationIssue>();
        if(request==null) { issue(blockers,INVALID_REQUEST,"request");return blocked(blockers,warnings); }
        if(context==null) { issue(blockers,CONTEXT_INCOMPLETE,"context");return blocked(blockers,warnings); }
        validateHeader(request,context,blockers);
        var release=time(request.releaseAt(),"releaseAt",blockers);
        var due=time(request.dueAt(),"dueAt",blockers);
        ordered(release,due,"releaseAt/dueAt",blockers);
        var requirements=requirements(request.examRequirements(),"examRequirements",blockers);
        var catalog=catalog(context,blockers);
        if(!blockers.isEmpty()) return blocked(blockers,warnings);
        validateState(request,context,blockers);
        validatePolicy(context,request,requirements,catalog,blockers);
        var constraints=RegistrationRuleValidator.validate(context,requirements,catalog,blockers,warnings);
        if(!blockers.isEmpty()) return blocked(blockers,warnings);
        var snapshot=resolveSource(request,context,requirements,blockers);
        if(!blockers.isEmpty()) return blocked(blockers,warnings);
        var exams=new ArrayList<RegistrationPlan.PlannedExam>();
        for(var row:requirements) {
            var exam=catalog.get(row.examCode());
            exams.add(new RegistrationPlan.PlannedExam(context.rulesetId(),exam.examDefId(),exam.examCode(),exam.flowRole(),
                row.occurrenceNo(),row.variantCode(),row.required(),row.earliestStartAt(),row.latestEndAt()));
        }
        exams.sort(Comparator.comparing((RegistrationPlan.PlannedExam e)->new BigInteger(e.examDefId()))
            .thenComparing(e->new BigInteger(e.occurrenceNo())));
        var versions=new RegistrationPlan.Versions(context.rulesetRowVersion(),context.sessionRowVersion(),context.stateRev(),context.scopeGeneration());
        var evidence=new RegistrationPlan.SourceEvidence(snapshot.reference(),snapshot.revision(),snapshot.contentHash().toLowerCase(Locale.ROOT),
            context.policy().reference());
        return RegistrationPlanningResult.success(new RegistrationPlan(context.sessionId(),context.rulesetId(),context.versionCode(),
            request.patientId(),request.occurrenceNo(),request.requestKey(),versions,evidence,exams,constraints,warnings,release,due,request.mobilityProfile()));
    }
    private static RegistrationPlanningResult blocked(List<RegistrationIssue> blockers,List<RegistrationIssue> warnings) {
        return RegistrationPlanningResult.blocked(blockers,warnings);
    }
    private static void validateHeader(VisitRegistrationRequest r,RegistrationContext c,List<RegistrationIssue> issues) {
        if(r.requestKey()==null || !r.requestKey().matches("[A-Za-z0-9._:-]{1,64}")) issue(issues,INVALID_REQUEST,"requestKey");
        if(!text(r.patientId(),20) || !occurrence(r.occurrenceNo())) issue(issues,INVALID_REQUEST,"patientId/occurrenceNo");
        if(!revision(r.expectedRulesetRowVersion()) || !revision(r.expectedSessionRowVersion())
                || !revision(r.expectedStateRev()) || !revision(r.expectedScopeGeneration())) issue(issues,INVALID_REQUEST,"expectedVersions");
        if(r.demandSourceRef()==null || r.demandSourceRef().isBlank()) issue(issues,DEMAND_SOURCE_MISSING,"demandSourceRef");
        else if(!text(r.demandSourceRef(),1000)) issue(issues,INVALID_REQUEST,"demandSourceRef");
        if(r.mobilityProfile()!=null && !text(r.mobilityProfile(),64)) issue(issues,INVALID_REQUEST,"mobilityProfile");
        if(!id(c.sessionId()) || !id(c.rulesetId()) || !text(c.versionCode(),64)
                || !revision(c.rulesetRowVersion()) || !revision(c.sessionRowVersion()) || !revision(c.stateRev())
                || !revision(c.scopeGeneration())) issue(issues,CONTEXT_INCOMPLETE,"context.versions");
        if(c.patientIdCharset()==null) issue(issues,PATIENT_ID_ENCODING_UNCONFIRMED,"context.patientIdCharset");
        else if(r.patientId()!=null) {
            try {
                int bytes=c.patientIdCharset().newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(r.patientId())).remaining();
                if(bytes>20) issue(issues,INVALID_REQUEST,"patientId");
            } catch(CharacterCodingException e) { issue(issues,INVALID_REQUEST,"patientId"); }
        }
    }
    private static Map<String,RegistrationContext.ExamDefinition> catalog(RegistrationContext c,List<RegistrationIssue> issues) {
        var result=new LinkedHashMap<String,RegistrationContext.ExamDefinition>();var ids=new HashSet<String>();
        if(c.definitions()==null || c.definitions().isEmpty() || c.definitions().size()>4096) {
            issue(issues,DEFINITION_DATA_INVALID,"context.definitions");return result;
        }
        for(var d:c.definitions()) {
            if(d==null || !Objects.equals(c.rulesetId(),d.rulesetId()) || !id(d.examDefId()) || !text(d.examCode(),64)
                    || d.kind()==null || !Set.of("EXAM","SERVICE").contains(d.kind())
                    || d.flowRole()==null || !Set.of("FIRST","LAST","NORMAL").contains(d.flowRole())
                    || (!"NORMAL".equals(d.flowRole()) && !"SERVICE".equals(d.kind()))) {
                issue(issues,DEFINITION_DATA_INVALID,"context.definitions");continue;
            }
            if(!ids.add(d.examDefId()) || result.putIfAbsent(d.examCode(),d)!=null)
                issue(issues,DEFINITION_DATA_INVALID,"context.definitions");
        }
        return result;
    }
    private static void validateState(VisitRegistrationRequest r,RegistrationContext c,List<RegistrationIssue> issues) {
        if(!"APPROVED".equals(c.rulesetStatus())) issue(issues,RULESET_NOT_APPROVED,"context.rulesetStatus");
        if(!"LIVE".equals(c.sessionMode())) issue(issues,SESSION_NOT_LIVE,"context.sessionMode");
        if("DRAFT".equals(c.sessionStatus())) issue(issues,SESSION_DRAFT_REGISTRATION_FORBIDDEN,"context.sessionStatus");
        else if(!"OPEN".equals(c.sessionStatus())) issue(issues,SESSION_NOT_OPEN,"context.sessionStatus");
        if(!r.expectedRulesetRowVersion().equals(c.rulesetRowVersion()) || !r.expectedSessionRowVersion().equals(c.sessionRowVersion())
                || !r.expectedStateRev().equals(c.stateRev()) || !r.expectedScopeGeneration().equals(c.scopeGeneration()))
            issue(issues,CONTEXT_VERSION_CONFLICT,"expectedVersions");
    }
    private static void validatePolicy(RegistrationContext c,VisitRegistrationRequest r,List<Requirement> requirements,
            Map<String,RegistrationContext.ExamDefinition> catalog,List<RegistrationIssue> issues) {
        var p=c.policy();
        boolean evidence=p!=null && text(p.reference(),1000);
        if(!evidence || p.firstLast()!=RegistrationPolicy.FirstLast.EXPLICIT_REQUIREMENTS_ONLY)
            issue(issues,FIRST_LAST_POLICY_UNCONFIRMED,"context.policy.firstLast");
        if(r.mobilityProfile()!=null && (!evidence || p.allowedMobilityProfiles()==null
                || !p.allowedMobilityProfiles().contains(r.mobilityProfile())))
            issue(issues,MOBILITY_POLICY_UNCONFIRMED,"mobilityProfile");
        for(int i=0;i<requirements.size();i++) {
            var row=requirements.get(i);String at="examRequirements["+i+"]";
            if(!catalog.containsKey(row.examCode())) { issue(issues,UNKNOWN_EXAM,at+".examCode");continue; }
            var allowed=evidence && p.allowedVariants()!=null?p.allowedVariants().get(row.examCode()):null;
            if(allowed==null || allowed.isEmpty() || allowed.stream().anyMatch(v->v==null || !VARIANTS.contains(v))
                    || p.variantDecisionRequiredExamCodes()==null) {
                issue(issues,VARIANT_POLICY_UNCONFIRMED,at+".variantCode");continue;
            }
            if("UNKNOWN".equals(row.variantCode()) && p.variantDecisionRequiredExamCodes().contains(row.examCode()))
                issue(issues,VARIANT_DECISION_REQUIRED,at+".variantCode");
            else if(!allowed.contains(row.variantCode())) issue(issues,VARIANT_NOT_ALLOWED,at+".variantCode");
        }
    }
    private DemandSource.Snapshot resolveSource(VisitRegistrationRequest request,RegistrationContext context,
            List<Requirement> requirements,List<RegistrationIssue> issues) {
        DemandSource.Snapshot snapshot;
        try {
            var resolved=source.resolve(new DemandSource.Query(request.demandSourceRef(),context.sessionId(),context.rulesetId(),context.versionCode(),request.patientId()));
            snapshot=resolved==null?null:resolved.orElse(null);
        } catch(RuntimeException e) { issue(issues,DEMAND_SOURCE_UNAVAILABLE,"demandSourceRef");return null; }
        if(snapshot==null) { issue(issues,DEMAND_SOURCE_UNAVAILABLE,"demandSourceRef");return null; }
        if(!snapshot.confirmed() || !id(snapshot.revision()) || snapshot.contentHash()==null
                || !snapshot.contentHash().matches("[a-fA-F0-9]{64}")) {
            issue(issues,DEMAND_SOURCE_INVALID,"demandSourceRef");return null;
        }
        if(!Objects.equals(request.demandSourceRef(),snapshot.reference()) || !Objects.equals(request.patientId(),snapshot.patientId())
                || !Objects.equals(context.sessionId(),snapshot.sessionId()) || !Objects.equals(context.rulesetId(),snapshot.rulesetId())
                || !Objects.equals(context.versionCode(),snapshot.versionCode()) || !Objects.equals(context.rulesetRowVersion(),snapshot.rulesetRowVersion()))
            issue(issues,DEMAND_SOURCE_MISMATCH,"demandSourceRef");
        var sourceIssues=new ArrayList<RegistrationIssue>();
        var sourceRequirements=requirements(snapshot.requirements(),"source.requirements",sourceIssues);
        if(!sourceIssues.isEmpty()) issue(issues,DEMAND_SOURCE_INVALID,"demandSourceRef");
        else {
            var expected=new HashMap<Key,Requirement>();var actual=new HashMap<Key,Requirement>();
            requirements.forEach(row->expected.put(row.key(),row));sourceRequirements.forEach(row->actual.put(row.key(),row));
            if(!expected.equals(actual)) issue(issues,DEMAND_SOURCE_MISMATCH,"examRequirements");
        }
        return snapshot;
    }
}
