package com.healthcheckassistant.v2.scheduling;

import java.math.BigInteger;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import static com.healthcheckassistant.v2.scheduling.SchedulingInput.*;

/**
 * Pure offline structural DRAFT validator. No solver, database lookup, approval provider,
 * candidate generation, G01/G08 evaluation, policy derivation, or publication permission.
 * A Java caller must independently attest coverage and source freshness for this snapshot.
 */
public final class SchedulingInputValidator {
    private static final int MAX_ROWS=20000, MAX_ISSUES=128;
    public SchedulingValidationResult validate(SchedulingInput input) { return validate(input,null); }
    public SchedulingValidationResult validate(SchedulingInput input,SchedulingValidationEvidence evidence) {
        Check c=new Check();
        if(input==null){ c.missing("input");return c.result(); }
        c.input=input;
        c.text(input.correlationId(),"correlationId");c.text(input.snapshotId(),"snapshotId");
        c.hash(input.inputHash(),"inputHash");c.time(input.capturedAt(),"capturedAt",false);
        if(!"draft1".equals(input.contractVersion()))c.incomplete("UNSUPPORTED_CONTRACT","contractVersion");
        if(input.tickSec()==null)c.missing("tickSec");else if(input.tickSec()!=1)c.incomplete("UNSUPPORTED_TICK","tickSec");
        if(!c.bounded(input.visits(),input.tasks(),input.exams(),input.stations(),input.locations(),input.offerings(),
                input.capacityWindows(),input.offerWindows(),input.travelRecords(),input.rules()))return c.result();
        c.session();c.ruleset();c.calendar();c.proposals();
        Map<String,Visit> visits=c.index(input.visits(),Visit::visitId,"visits");
        Map<String,Task> tasks=c.index(input.tasks(),Task::taskId,"tasks");
        Map<String,Exam> exams=c.index(input.exams(),Exam::examDefId,"exams");
        Map<String,Station> stations=c.index(input.stations(),Station::checkpointId,"stations");
        Map<String,Location> locations=c.index(input.locations(),Location::locationId,"locations");
        Map<String,Offering> offerings=c.index(input.offerings(),Offering::offeringId,"offerings");
        c.index(input.capacityWindows(),CapacityWindow::cpWindowId,"capacityWindows");
        c.index(input.offerWindows(),OfferWindow::offerWindowId,"offerWindows");
        Map<String,TravelRecord> travel=c.index(input.travelRecords(),TravelRecord::travelId,"travelRecords");
        c.index(input.rules(),Rule::ruleId,"rules");
        forEach(input.visits(),(v,p)-> {
            c.parent(v.sessionId(),v.rulesetId(),p);c.text(v.subjectRef(),p+".subjectRef");c.occurrence(v.occurrenceNo(),p+".occurrenceNo");
            c.number(v.rowVersion(),p+".rowVersion",true);c.enumValue(v.flowMode(),p+".flowMode","ADVANCED","LEGACY_COMPAT","ARCHIVE");
            c.enumValue(v.status(),p+".status","PLANNED","CHECKED_IN","FINISHED","CANCELLED","ARCHIVED");
            c.text(v.mobilityProfile(),p+".mobilityProfile");c.reference(locations,v.initialLocationId(),p+".initialLocationId");
            c.time(v.releaseAt(),p+".releaseAt",true);c.time(v.dueAt(),p+".dueAt",true);c.boundsOrder(v.releaseAt(),v.dueAt(),p);
            DemandSourceEvidence d=v.demandSource();
            if(d==null)c.missing(p+".demandSource");else {
                c.text(d.reference(),p+".demandSource.reference");c.number(d.revision(),p+".demandSource.revision",false);
                c.hash(d.contentHash(),p+".demandSource.contentHash");c.hash(d.catalogHash(),p+".demandSource.catalogHash");
                c.text(d.generation(),p+".demandSource.generation");c.text(d.policyRef(),p+".demandSource.policyRef");
                c.hash(d.policyHash(),p+".demandSource.policyHash");
                if(!"APPROVED".equals(d.approvalStatus()))c.incomplete("NOT_APPROVED",p+".demandSource.approvalStatus");
            }
        },"visits");
        Set<String> selectedExams=new HashSet<>();Set<List<String>> taskIdentities=new HashSet<>();
        forEach(input.tasks(),(t,p)-> {
            if(!taskIdentities.add(Arrays.asList(key(t.visitId()),key(t.examDefId()),key(t.occurrenceNo()))))c.invalid("DUPLICATE_TASK_IDENTITY",p);
            c.parent(t.sessionId(),t.rulesetId(),p);Visit v=c.reference(visits,t.visitId(),p+".visitId");
            if(v!=null){c.same(t.sessionId(),v.sessionId(),p+".sessionId");c.same(t.rulesetId(),v.rulesetId(),p+".rulesetId");}
            c.reference(exams,t.examDefId(),p+".examDefId");selectedExams.add(key(t.examDefId()));
            c.occurrence(t.occurrenceNo(),p+".occurrenceNo");c.number(t.rowVersion(),p+".rowVersion",true);
            if(t.required()==null)c.missing(p+".required");
            c.enumValue(t.variantCode(),p+".variantCode","UNKNOWN","GENERAL","ABDOMEN");
            c.enumValue(t.status(),p+".status","PENDING","QUEUED","IN_PROGRESS","COMPLETED","CANCELLED","SKIPPED");
            c.enumValue(t.sourceKind(),p+".sourceKind","LIVE","LEGACY_IMPORT");
            c.time(t.earliestStartAt(),p+".earliestStartAt",true);c.time(t.latestEndAt(),p+".latestEndAt",true);
            c.time(t.completedAt(),p+".completedAt",true);c.boundsOrder(t.earliestStartAt(),t.latestEndAt(),p);
            if("COMPLETED".equals(t.status()) && t.completedAt()==null)c.missing(p+".completedAt");
            if(!"COMPLETED".equals(t.status()) && t.completedAt()!=null)c.invalid("INVALID_COMPLETED_TIME",p+".completedAt");
        },"tasks");
        forEach(input.exams(),(e,p)->{
            c.rulesetParent(e.rulesetId(),p);c.text(e.examCode(),p+".examCode");
            c.enumValue(e.kind(),p+".kind","EXAM","SERVICE");c.enumValue(e.flowRole(),p+".flowRole","FIRST","NORMAL","LAST");
            c.enumValue(e.fastingMode(),p+".fastingMode","UNKNOWN","NONE","REQUIRED");if("REQUIRED".equals(e.fastingMode()))c.nonnegative(e.minFastSec(),p+".minFastSec");
            else if(e.minFastSec()!=null)c.invalid("INVALID_FASTING_METADATA",p+".minFastSec");
        },"exams");
        forEach(input.locations(),(l,p)->c.rulesetParent(l.rulesetId(),p),"locations");
        Set<String> relevantStations=new HashSet<>();Set<String> coveredExams=new HashSet<>();
        forEach(input.offerings(),(o,p)-> {
            c.rulesetParent(o.rulesetId(),p);c.reference(exams,o.examDefId(),p+".examDefId");
            Station station=c.reference(stations,o.checkpointId(),p+".checkpointId");c.text(o.sourceRef(),p+".sourceRef");
            boolean relevant=selectedExams.contains(key(o.examDefId()));
            c.positive(o.durationSec(),p+".durationSec",!relevant);c.positive(o.resourceDemand(),p+".resourceDemand",!relevant);
            c.positive(o.sourceMinutes(),p+".sourceMinutes",true);c.positive(o.sourceLine(),p+".sourceLine",true);
            if(o.sourceMinutes()!=null && o.durationSec()==null)c.missing(p+".durationSec");
            if(o.sourceMinutes()!=null && o.durationSec()!=null &&
                    !BigInteger.valueOf(o.sourceMinutes()).multiply(BigInteger.valueOf(60)).equals(BigInteger.valueOf(o.durationSec())))
                c.invalid("INVALID_MINUTE_CONVERSION",p+".durationSec");
            if(relevant){coveredExams.add(key(o.examDefId()));relevantStations.add(key(o.checkpointId()));
                if(station!=null)c.reference(locations,station.locationId(),"stations.locationId");}
        },"offerings");
        for(String exam:selectedExams)if(!coveredExams.contains(exam))c.incomplete("NO_OFFERING","tasks.examDefId");
        forEach(input.stations(),(s,p)->{
            c.rulesetParent(s.rulesetId(),p);c.text(s.sourceRef(),p+".sourceRef");
            if(s.locationId()!=null)c.reference(locations,s.locationId(),p+".locationId");
        },"stations");
        Set<String> windowStations=new HashSet<>();
        forEach(input.capacityWindows(),(w,p)->{
            c.windowParent(w.sessionId(),w.rulesetId(),w.calRev(),p);c.reference(stations,w.checkpointId(),p+".checkpointId");
            c.interval(w.opensAt(),w.closesAt(),p);c.positive(w.capacity(),p+".capacity",false);c.text(w.sourceRef(),p+".sourceRef");
            windowStations.add(key(w.checkpointId()));
        },"capacityWindows");
        for(String station:relevantStations)if(!windowStations.contains(station))c.incomplete("CAPACITY_MISSING","capacityWindows");
        forEach(input.offerWindows(),(w,p)->{
            c.windowParent(w.sessionId(),w.rulesetId(),w.calRev(),p);c.reference(offerings,w.offeringId(),p+".offeringId");
            c.enumValue(w.windowKind(),p+".windowKind","ALLOW","BLOCK");c.interval(w.opensAt(),w.closesAt(),p);c.text(w.sourceRef(),p+".sourceRef");
        },"offerWindows");
        Set<SchedulingValidationEvidence.EdgeKey> edgeKeys=new HashSet<>();
        forEach(input.travelRecords(),(t,p)->{
            c.rulesetParent(t.rulesetId(),p);c.enumValue(t.recordKind(),p+".recordKind","HINT","EDGE");
            c.reference(locations,t.toLocationId(),p+".toLocationId");
            if(t.fromLocationId()!=null)c.reference(locations,t.fromLocationId(),p+".fromLocationId");
            c.nonnegative(t.minSec(),p+".minSec");c.nonnegative(t.maxSec(),p+".maxSec");c.text(t.sourceRef(),p+".sourceRef");
            if(t.minSec()!=null && t.maxSec()!=null && t.maxSec()<t.minSec())c.invalid("INVALID_TRAVEL_RANGE",p);
            // Supplied facts must be valid even when an approved coverage policy does not require this edge.
            if(t.selectedSec()!=null && (t.selectedSec()<0 || t.selectedSec()>9999999999L ||
                    (t.minSec()!=null && t.selectedSec()<t.minSec()) ||
                    (t.maxSec()!=null && t.selectedSec()>t.maxSec())))
                c.invalid("INVALID_TRAVEL_SELECTION",p+".selectedSec");
            if("EDGE".equals(t.recordKind())){
                c.reference(locations,t.fromLocationId(),p+".fromLocationId");c.text(t.mobilityProfile(),p+".mobilityProfile");
                if(t.fromLocationId()!=null && Objects.equals(key(t.fromLocationId()),key(t.toLocationId())))c.invalid("INVALID_EDGE_CONTEXT",p);
                if(!edgeKeys.add(edge(t)))c.invalid("DUPLICATE_EDGE",p);
            }
        },"travelRecords");
        forEach(input.rules(),(r,p)->c.rule(r,p,exams),"rules");
        c.evidence(evidence,travel);
        return c.result();
    }
    private interface RowConsumer<T>{void accept(T row,String path);}
    private static <T> void forEach(List<T> rows,RowConsumer<T> consumer,String path){
        if(rows!=null)for(int i=0;i<rows.size();i++)if(rows.get(i)!=null)consumer.accept(rows.get(i),path+"["+i+"]");
    }
    private static String key(String id){
        if(id==null || id.length()>19 || !id.matches("[0-9]{1,19}"))return null;
        return new BigInteger(id).toString();
    }
    private static SchedulingValidationEvidence.EdgeKey edge(TravelRecord t){
        return new SchedulingValidationEvidence.EdgeKey(key(t.fromLocationId()),key(t.toLocationId()),t.mobilityProfile());
    }
    private static final class Check {
        SchedulingInput input;boolean invalid,incomplete;
        final List<SchedulingValidationResult.Issue> issues=new ArrayList<>();
        void add(String code,String field){if(issues.size()<MAX_ISSUES)issues.add(new SchedulingValidationResult.Issue(code,field));}
        void invalid(String code,String field){invalid=true;add(code,field);}
        void incomplete(String code,String field){incomplete=true;add(code,field);}
        void missing(String field){incomplete("MISSING_FACT",field);}
        SchedulingValidationResult result(){return new SchedulingValidationResult(invalid?SchedulingValidationResult.Status.INVALID_INPUT:
                incomplete?SchedulingValidationResult.Status.DATA_INCOMPLETE:SchedulingValidationResult.Status.STRUCTURALLY_VALID_DRAFT,issues);}
        boolean bounded(List<?>... lists){
            long total=0;for(List<?> list:lists)if(list!=null)total+=list.size();
            if(total>MAX_ROWS){incomplete("RESOURCE_LIMIT_EXCEEDED","input");return false;}return true;
        }
        void text(String value,String path){if(value==null || value.isBlank())missing(path);else if(value.length()>1000)invalid("FIELD_TOO_LONG",path);}
        void hash(String value,String path){if(value==null)missing(path);else if(!value.matches("[0-9a-fA-F]{64}"))invalid("INVALID_HASH",path);}
        void number(String value,String path,boolean zero){
            if(value==null){missing(path);return;}String k=key(value);
            if(k==null || (value.length()>1 && value.startsWith("0")) || (!zero && "0".equals(k)))invalid("INVALID_NUMERIC_ID",path);
        }
        void occurrence(String value,String path){
            number(value,path,false);if(value!=null && value.length()>10)invalid("INVALID_NUMERIC_ID",path);
        }
        void boundsOrder(OffsetDateTime start,OffsetDateTime end,String path){
            if(start!=null && end!=null && end.isBefore(start))invalid("INVALID_INTERVAL",path);
        }
        void positive(Long value,String path,boolean optional){
            if(value==null){if(!optional)missing(path);}else if(value<=0 || value>9999999999L)invalid("INVALID_POSITIVE",path);
        }
        void nonnegative(Long value,String path){
            if(value==null)missing(path);else if(value<0 || value>9999999999L)invalid("INVALID_NONNEGATIVE",path);
        }
        void enumValue(String value,String path,String... allowed){
            if(value==null){missing(path);return;}for(String a:allowed)if(a.equals(value))return;invalid("INVALID_ENUM",path);
        }
        void time(OffsetDateTime value,String path,boolean optional){
            if(value==null){if(!optional)missing(path);return;}
            if(value.getNano()%1000!=0)incomplete("UNSUPPORTED_TIME_PRECISION",path);
            if(optional && input.session()!=null && input.session().startsAt()!=null &&
                    Duration.between(input.session().startsAt().toInstant(),value.toInstant()).getNano()!=0)
                incomplete("UNALIGNED_TIME",path);
        }
        void optionalOrder(OffsetDateTime start,OffsetDateTime end,String path){
            if(start!=null && end!=null && !end.isAfter(start))invalid("INVALID_INTERVAL",path);
        }
        void interval(OffsetDateTime start,OffsetDateTime end,String path){
            time(start,path+".opensAt",true);time(end,path+".closesAt",true);
            if(start==null)missing(path+".opensAt");if(end==null)missing(path+".closesAt");optionalOrder(start,end,path);
        }
        void same(String actual,String expected,String path){
            number(actual,path,false);if(expected==null)missing(path);else if(actual!=null && !Objects.equals(key(actual),key(expected)))invalid("REFERENCE_MISMATCH",path);
        }
        void rulesetParent(String actual,String path){
            if(input.ruleset()==null){missing(path+".rulesetId");return;}same(actual,input.ruleset().rulesetId(),path+".rulesetId");
        }
        void parent(String sessionId,String rulesetId,String path){
            if(input.session()==null)missing(path+".sessionId");else same(sessionId,input.session().sessionId(),path+".sessionId");
            rulesetParent(rulesetId,path);
        }
        void windowParent(String sessionId,String rulesetId,String calRev,String path){
            parent(sessionId,rulesetId,path);if(input.calendar()==null)missing(path+".calRev");else same(calRev,input.calendar().calRev(),path+".calRev");
        }
        <T> Map<String,T> index(List<T> list,Function<T,String> id,String path){
            Map<String,T> map=new HashMap<>();
            if(list==null){missing(path);return map;}
            for(int i=0;i<list.size();i++){T row=list.get(i);String p=path+"["+i+"]";
                if(row==null){missing(p);continue;}String value=id.apply(row);number(value,p+".id",false);String k=key(value);
                if(k!=null && map.putIfAbsent(k,row)!=null)invalid("DUPLICATE_ID",p+".id");
            }return map;
        }
        <T> T reference(Map<String,T> map,String value,String path){
            number(value,path,false);T result=map.get(key(value));if(value!=null && result==null)incomplete("REFERENCE_MISSING",path);return result;
        }
        void session(){
            Session s=input.session();if(s==null){missing("session");return;}
            number(s.sessionId(),"session.sessionId",false);number(s.rulesetId(),"session.rulesetId",false);
            number(s.rowVersion(),"session.rowVersion",true);number(s.stateRev(),"session.stateRev",true);number(s.activeCalRev(),"session.activeCalRev",false);
            enumValue(s.mode(),"session.mode","LIVE","ARCHIVE");enumValue(s.status(),"session.status","DRAFT","OPEN","CLOSED","ARCHIVED");
            if(!"LIVE".equals(s.mode()))incomplete("UNSUPPORTED_SCOPE","session.mode");
            time(s.startsAt(),"session.startsAt",false);time(s.endsAt(),"session.endsAt",true);
            if(s.endsAt()==null)missing("session.endsAt");optionalOrder(s.startsAt(),s.endsAt(),"session");
            text(s.timezoneRegion(),"session.timezoneRegion");
            if(s.timezoneRegion()!=null && s.timezoneRegion().length()<=64)try{ZoneId.of(s.timezoneRegion());}catch(DateTimeException ex){invalid("INVALID_TIMEZONE","session.timezoneRegion");}
            else if(s.timezoneRegion()!=null)invalid("INVALID_TIMEZONE","session.timezoneRegion");
        }
        void ruleset(){
            Ruleset r=input.ruleset();if(r==null){missing("ruleset");return;}
            number(r.rulesetId(),"ruleset.rulesetId",false);number(r.rowVersion(),"ruleset.rowVersion",true);
            if(input.session()!=null)same(r.rulesetId(),input.session().rulesetId(),"ruleset.rulesetId");
            text(r.versionCode(),"ruleset.versionCode");text(r.sourceRef(),"ruleset.sourceRef");hash(r.sourceHash(),"ruleset.sourceHash");
            if(!"APPROVED".equals(r.status()))incomplete("NOT_APPROVED","ruleset.status");
        }
        void calendar(){
            SchedulingInput.Calendar ca=input.calendar();if(ca==null){missing("calendar");return;}
            parent(ca.sessionId(),ca.rulesetId(),"calendar");number(ca.calRev(),"calendar.calRev",false);
            if(input.session()!=null)same(ca.calRev(),input.session().activeCalRev(),"calendar.calRev");
            number(ca.rowVersion(),"calendar.rowVersion",true);
            hash(ca.contentHash(),"calendar.contentHash");text(ca.sourceRef(),"calendar.sourceRef");
            if(!"PUBLISHED".equals(ca.status()))incomplete("CALENDAR_NOT_PUBLISHED","calendar.status");
        }
        void policy(String value,String path){
            if(value==null || value.isBlank() || value.length()>1000 || value.codePoints().anyMatch(Character::isISOControl))
                incomplete("POLICY_UNCONFIRMED",path);
        }
        void proposals(){
            ProposalReferences p=input.proposals();if(p==null){incomplete("POLICY_UNCONFIRMED","proposals");return;}
            policy(p.subjectAliasPolicyRef(),"proposals.subjectAliasPolicyRef");
            policy(p.schedulingPolicyRef(),"proposals.schedulingPolicyRef");
            policy(p.objectivePolicyRef(),"proposals.objectivePolicyRef");
            policy(p.travelPolicyRef(),"proposals.travelPolicyRef");
        }
        void rule(Rule r,String p,Map<String,Exam> exams){
            rulesetParent(r.rulesetId(),p);reference(exams,r.toExamId(),p+".toExamId");
            if(r.fromExamId()!=null)reference(exams,r.fromExamId(),p+".fromExamId");
            enumValue(r.ruleType(),p+".ruleType","PRECEDENCE","FIRST","LAST","LOCAL_END_PREF","PRIORITY_PREF");
            enumValue(r.strength(),p+".strength","HARD","SOFT");enumValue(r.appliesVariant(),p+".appliesVariant","ANY","ABDOMEN");text(r.sourceRef(),p+".sourceRef");
            if("HARD".equals(r.strength()) && r.penalty()!=null)invalid("INVALID_RULE_PENALTY",p+".penalty");
            if("SOFT".equals(r.strength())){if(r.penalty()==null)incomplete("WEIGHT_UNCONFIRMED",p+".penalty");else positive(r.penalty(),p+".penalty",false);}
            if("PRECEDENCE".equals(r.ruleType())){
                reference(exams,r.fromExamId(),p+".fromExamId");enumValue(r.fromAnchor(),p+".fromAnchor","START","END");
                enumValue(r.toAnchor(),p+".toAnchor","START","END");nonnegative(r.minLagSec(),p+".minLagSec");
                if(r.maxLagSec()!=null){nonnegative(r.maxLagSec(),p+".maxLagSec");if(r.minLagSec()!=null && r.maxLagSec()<r.minLagSec())invalid("INVALID_LAG_RANGE",p);}
                if(Objects.equals(key(r.fromExamId()),key(r.toExamId())) || r.localTime()!=null || !"ANY".equals(r.appliesVariant()))invalid("INVALID_RULE_SHAPE",p);
            }else if(r.ruleType()!=null){
                if(r.fromExamId()!=null || r.fromAnchor()!=null || r.toAnchor()!=null || r.minLagSec()!=null || r.maxLagSec()!=null)invalid("INVALID_RULE_SHAPE",p);
                if(Set.of("FIRST","LAST").contains(r.ruleType()) &&
                        (!"HARD".equals(r.strength()) || !"ANY".equals(r.appliesVariant()) || r.localTime()!=null))invalid("INVALID_RULE_SHAPE",p);
                if(Set.of("LOCAL_END_PREF","PRIORITY_PREF").contains(r.ruleType()) && !"SOFT".equals(r.strength()))invalid("INVALID_RULE_SHAPE",p);
                if("LOCAL_END_PREF".equals(r.ruleType())){
                    if(r.localTime()==null)missing(p+".localTime");
                    else if(!r.localTime().matches("([01][0-9]|2[0-3]):[0-5][0-9]"))invalid("INVALID_LOCAL_TIME",p+".localTime");
                }else if(r.localTime()!=null)invalid("INVALID_RULE_SHAPE",p+".localTime");
            }
        }
        void evidence(SchedulingValidationEvidence e,Map<String,TravelRecord> travel){
            if(e==null){incomplete("TRUSTED_EVIDENCE_MISSING","evidence");return;}
            try{
                if(!Objects.equals(input,e.verifiedSnapshot()))incomplete("EVIDENCE_SNAPSHOT_MISMATCH","evidence.verifiedSnapshot");
                if(!Objects.equals(input.correlationId(),e.correlationId()) || !Objects.equals(input.snapshotId(),e.snapshotId()) ||
                        input.inputHash()==null || !input.inputHash().equalsIgnoreCase(e.inputHash()))
                    incomplete("EVIDENCE_BINDING_MISMATCH","evidence");
                if(!e.scopeAndSourcesApproved())incomplete("SCOPE_SOURCE_UNCONFIRMED","evidence");
                if(!e.schedulingPolicyConfirmed())incomplete("POLICY_UNCONFIRMED","evidence.schedulingPolicy");
                if(!e.objectivePolicyConfirmed())incomplete("POLICY_UNCONFIRMED","evidence.objectivePolicy");
                if(!e.capacityCoverageComplete())incomplete("CAPACITY_COVERAGE_UNCONFIRMED","evidence.capacity");
                if(!e.actualAndManualLocksComplete())incomplete("LOCK_STATE_UNCONFIRMED","evidence.locks");
                if(!e.initialLocationsAndObservationsComplete())incomplete("INITIAL_STATE_UNCONFIRMED","evidence.initialState");
                List<SchedulingValidationEvidence.EdgeKey> required=e.requiredEdges();
                List<SchedulingValidationEvidence.TravelSelection> selections=e.travelSelections();
                if(required==null){incomplete("EDGE_COVERAGE_UNCONFIRMED","evidence.requiredEdges");return;}
                if(required.size()>MAX_ROWS || (selections!=null && selections.size()>MAX_ROWS)){incomplete("RESOURCE_LIMIT_EXCEEDED","evidence");return;}
                Map<String,SchedulingValidationEvidence.TravelSelection> chosen=new HashMap<>();
                if(selections!=null)for(var selection:selections){
                    if(selection==null){missing("evidence.travelSelections");continue;}
                    String id=key(selection.travelId());if(id==null){invalid("INVALID_NUMERIC_ID","evidence.travelSelections");continue;}
                    if(chosen.putIfAbsent(id,selection)!=null)invalid("DUPLICATE_ID","evidence.travelSelections");
                }
                Map<SchedulingValidationEvidence.EdgeKey,TravelRecord> edges=new HashMap<>();
                for(TravelRecord t:travel.values())if("EDGE".equals(t.recordKind()))edges.put(edge(t),t);
                for(var requiredEdge:required){
                    if(requiredEdge==null || key(requiredEdge.fromLocationId())==null || key(requiredEdge.toLocationId())==null ||
                            requiredEdge.mobilityProfile()==null || requiredEdge.mobilityProfile().isBlank()){
                        incomplete("EDGE_COVERAGE_UNCONFIRMED","evidence.requiredEdges");continue;
                    }
                    var normalized=new SchedulingValidationEvidence.EdgeKey(key(requiredEdge.fromLocationId()),key(requiredEdge.toLocationId()),requiredEdge.mobilityProfile());
                    TravelRecord t=edges.get(normalized);
                    if(t==null){incomplete("REQUIRED_EDGE_MISSING","travelRecords");continue;}
                    if(t.selectedSec()==null || t.selectionPolicyRef()==null || t.selectionPolicyRef().isBlank())
                        incomplete("TRAVEL_SELECTION_UNCONFIRMED","travelRecords.selectedSec");
                    if(t.selectedSec()!=null && (t.selectedSec()<0 || (t.minSec()!=null && t.selectedSec()<t.minSec()) ||
                            (t.maxSec()!=null && t.selectedSec()>t.maxSec())))
                        invalid("INVALID_TRAVEL_SELECTION","travelRecords.selectedSec");
                    if(input.proposals()==null || !Objects.equals(t.selectionPolicyRef(),input.proposals().travelPolicyRef()))
                        incomplete("TRAVEL_POLICY_MISMATCH","travelRecords.selectionPolicyRef");
                    var selection=chosen.get(key(t.travelId()));
                    if(selection==null || selection.chosenSeconds()==null || selection.policyRef()==null || selection.policyRef().isBlank()){
                        incomplete("TRAVEL_SELECTION_UNCONFIRMED","evidence.travelSelections");continue;
                    }
                    if(input.proposals()==null || !Objects.equals(input.proposals().travelPolicyRef(),selection.policyRef()))
                        incomplete("TRAVEL_POLICY_MISMATCH","evidence.travelSelections");
                    if(!Objects.equals(t.selectedSec(),selection.chosenSeconds()) ||
                            !Objects.equals(t.selectionPolicyRef(),selection.policyRef()))
                        incomplete("TRAVEL_SELECTION_MISMATCH","evidence.travelSelections");
                    if(selection.chosenSeconds()<0 || (t.minSec()!=null && selection.chosenSeconds()<t.minSec()) ||
                            (t.maxSec()!=null && selection.chosenSeconds()>t.maxSec()))invalid("INVALID_TRAVEL_SELECTION","evidence.travelSelections");
                }
            }catch(RuntimeException unavailable){incomplete("EVIDENCE_UNAVAILABLE","evidence");}
        }
    }
}

