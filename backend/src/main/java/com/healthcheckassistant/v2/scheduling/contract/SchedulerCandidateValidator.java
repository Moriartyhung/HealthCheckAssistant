package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
/** Basic input integrity only; no solver, clinical approval, capacity feasibility or live provider. */
final class SchedulerCandidateValidator {
 private SchedulerCandidateValidator(){}
 static String text(JsonNode n,String k){return n.get(k).asText();}
 static void same(JsonNode a,JsonNode b,String... fields){for(String f:fields)if(!a.get(f).equals(b.get(f)))bad("PARENT_MISMATCH");}
 static Map<String,JsonNode> index(JsonNode a,String id){Map<String,JsonNode> m=new HashMap<>();for(var v:a)if(m.put(text(v,id),v)!=null)bad("DUPLICATE_ID");return m;}
 static JsonNode ref(Map<String,JsonNode> m,JsonNode n,String key){var x=m.get(text(n,key));if(x==null)bad("REFERENCE_UNKNOWN");return x;}
 static void validate(JsonNode p,SyntheticSelectionEvidence evidence){
  var session=p.get("session");var ruleset=p.get("ruleset");var calendar=p.get("calendar");same(session,ruleset,"rulesetId");same(session,calendar,"sessionId","rulesetId");if(!session.get("activeCalRev").equals(calendar.get("calRev")))bad("PARENT_MISMATCH");same(p.get("run"),session,"sessionId","rulesetId");
  if(!text(ruleset,"status").equals("APPROVED")||!text(calendar,"status").equals("PUBLISHED"))missing("SOURCE_UNAPPROVED");
  sources(p);
  var visits=index(p.get("visits"),"visitId");var tasks=index(p.get("tasks"),"taskId");var exams=index(p.get("exams"),"examDefId");var locations=index(p.get("locations"),"locationId");var stations=index(p.get("stations"),"checkpointId");var offers=index(p.get("offerings"),"offeringId");var windows=index(p.get("capacityWindows"),"cpWindowId");index(p.get("candidates"),"candidateId");
  for(String group:List.of("visits","tasks","capacityWindows"))for(var n:p.get(group))same(n,session,"sessionId","rulesetId");
  for(String group:List.of("exams","locations","stations","offerings"))for(var n:p.get(group))same(n,session,"rulesetId");
  Set<String> subjects=new HashSet<>();for(var v:visits.values()){if(!subjects.add(text(v,"subjectRef")))bad("MULTIPLE_VISITS_PER_SUBJECT");ref(locations,v.get("initialObservation"),"locationId");}
  for(var st:stations.values())ref(locations,st,"locationId");
  for(var offer:offers.values()){ref(stations,offer,"checkpointId");ref(exams,offer,"examDefId");positive(offer,"durationSec");positive(offer,"resourceDemand");if(!offer.get("sourceMinutes").isNull()&&!offer.get("sourceMinutes").bigIntegerValue().multiply(java.math.BigInteger.valueOf(60)).equals(offer.get("durationSec").bigIntegerValue()))bad("DURATION_MISMATCH");}
  for(var w:windows.values()){ref(stations,w,"checkpointId");if(!w.get("calRev").equals(calendar.get("calRev")))bad("PARENT_MISMATCH");positive(w,"capacity");if(w.get("endSec").longValue()<=w.get("startSec").longValue())bad("TIME_WINDOW_INVALID");}
  Map<String,List<JsonNode>> capacityByStation=new HashMap<>();
  for(var w:windows.values())capacityByStation.computeIfAbsent(text(w,"checkpointId"),k->new ArrayList<>()).add(w);
  for(var list:capacityByStation.values()){list.sort(Comparator.comparingLong((JsonNode w)->w.get("startSec").longValue()));long previousEnd=-1;for(var w:list){if(w.get("startSec").longValue()<previousEnd)bad("CAPACITY_WINDOW_OVERLAP");previousEnd=w.get("endSec").longValue();}}
  Set<String> natural=new HashSet<>();for(var t:tasks.values()){
   var v=ref(visits,t,"visitId");same(t,v,"sessionId","rulesetId");ref(exams,t,"examDefId");
   if(!natural.add(text(t,"visitId")+":"+text(t,"examDefId")+":"+text(t,"occurrenceNo")))bad("DUPLICATE_TASK_KEY");
   if(!text(t,"status").equals("PENDING"))bad("UNSUPPORTED_CAPABILITY");String decision=text(t,"selectionDecision");if(!Set.of("SELECTED","EXCLUDED","UNDECIDED").contains(decision))bad("VALUE_INVALID");
   if(t.get("required").booleanValue()&&!decision.equals("SELECTED"))bad("SELECTION_CONFLICT");
   if(!t.get("required").booleanValue()&&decision.equals("SELECTED")&&t.get("selectionEvidenceRef").isNull())missing("SELECTION_EVIDENCE_MISSING");
   if(!t.get("required").booleanValue()&&decision.equals("SELECTED")&&!evidence.verified(text(t,"taskId"),text(t,"selectionEvidenceRef")))missing("SELECTION_EVIDENCE_UNVERIFIED");
  }
  Map<String,JsonNode> effective=new HashMap<>();for(var w:p.get("effectiveOfferWindows")){var off=ref(offers,w,"offeringId");if(effective.put(text(w,"offeringId")+":"+text(w,"windowNo"),w)!=null)bad("DUPLICATE_ID");if(w.get("endSec").longValue()<=w.get("startSec").longValue())bad("TIME_WINDOW_INVALID");List<JsonNode> sources=new ArrayList<>();for(var id:w.get("sourceWindowRefs")){var cpw=windows.get(id.asText());if(cpw==null)bad("REFERENCE_UNKNOWN");same(cpw,off,"checkpointId");sources.add(cpw);}sources.sort(Comparator.comparingLong((JsonNode source)->source.get("startSec").longValue()));long cursor=w.get("startSec").longValue();for(var source:sources){if(cursor>=w.get("endSec").longValue())break;if(source.get("endSec").longValue()<=cursor)continue;if(source.get("startSec").longValue()>cursor)bad("WINDOW_COVERAGE_INVALID");cursor=source.get("endSec").longValue();}if(cursor<w.get("endSec").longValue())bad("WINDOW_COVERAGE_INVALID");}
  Map<String,Integer> counts=new HashMap<>();Map<String,Set<List<String>>> candidateWindows=new HashMap<>();Map<String,Set<String>> candidateLocations=new HashMap<>();
  for(var c:p.get("candidates")){
   var t=ref(tasks,c,"taskId");same(c,t,"visitId","sessionId","rulesetId","examDefId");same(c,p.get("run"),"runId");if(!text(t,"selectionDecision").equals("SELECTED"))bad("SELECTION_CONFLICT");
   var off=ref(offers,c,"offeringId");same(c,off,"examDefId","rulesetId","checkpointId","durationSec","resourceDemand");var st=ref(stations,c,"checkpointId");same(c,st,"locationId");
   var w=effective.get(text(c,"offeringId")+":"+text(c,"windowNo"));if(w==null)bad("REFERENCE_UNKNOWN");var v=ref(visits,c,"visitId");long lo=Math.max(w.get("startSec").longValue(),Math.max(bound(v,"releaseSec",0),bound(t,"earliestStartSec",0)));long hi=Math.min(w.get("endSec").longValue(),Math.min(p.get("time").get("horizonSec").longValue(),Math.min(bound(v,"dueSec",Long.MAX_VALUE),bound(t,"latestEndSec",Long.MAX_VALUE))));
   if(c.get("earliestSec").longValue()!=lo||c.get("latestEndSec").longValue()!=hi)bad("CANDIDATE_BOUNDS_INVALID");
   if(lo>hi||c.get("durationSec").longValue()>hi-lo)bad("CANDIDATE_BOUNDS_INVALID");
   if(!candidateWindows.computeIfAbsent(text(t,"taskId"), key -> new HashSet<>()).add(List.of(text(c,"offeringId"),text(c,"windowNo"))))bad("DUPLICATE_CANDIDATE");
   counts.merge(text(t,"taskId"),1,Integer::sum);candidateLocations.computeIfAbsent(text(t,"taskId"),x->new HashSet<>()).add(text(c,"locationId"));
  }
  for(var t:tasks.values())if(text(t,"selectionDecision").equals("SELECTED")&&!counts.containsKey(text(t,"taskId")))SchedulerCandidateAvailability.missingCandidate(t,ref(visits,t,"visitId"),p,offers,effective);
  if(counts.isEmpty())missing("EMPTY_SELECTED_TASKS");
  SchedulerCandidateAvailability.requireComplete(p,visits,tasks,offers,effective,candidateWindows);
  Set<String> edges=new HashSet<>();for(var e:p.get("travelEdges")){ref(locations,e,"fromLocationId");ref(locations,e,"toLocationId");if(!edges.add(text(e,"fromLocationId")+":"+text(e,"toLocationId")+":"+text(e,"mobilityProfile")))bad("DUPLICATE_ID");long min=e.get("minSec").longValue(),max=e.get("maxSec").longValue(),sel=e.get("selectedSec").longValue();if(min>max||sel<min||sel>max)bad("VALUE_INVALID");}
  for(var v:visits.values()){List<JsonNode> selected=tasks.values().stream().filter(t->text(t,"visitId").equals(text(v,"visitId"))&&text(t,"selectionDecision").equals("SELECTED")).toList();for(var t:selected)for(var loc:candidateLocations.get(text(t,"taskId"))){edge(edges,text(v.get("initialObservation"),"locationId"),loc,text(v,"mobilityProfile"));for(var u:selected)if(t!=u)for(var to:candidateLocations.get(text(u,"taskId")))edge(edges,loc,to,text(v,"mobilityProfile"));}}
  index(p.get("constraints"),"constraintId");for(var c:p.get("constraints")){if(!text(c,"type").equals("PRECEDENCE")||!text(c,"strength").equals("HARD"))bad("UNSUPPORTED_CAPABILITY");var a=ref(tasks,c,"fromTaskId");var b=ref(tasks,c,"toTaskId");same(a,b,"visitId");if(!text(a,"selectionDecision").equals("SELECTED")||!text(b,"selectionDecision").equals("SELECTED"))bad("CONSTRAINT_ON_UNSELECTED_TASK");for(var k:List.of("fromAnchor","toAnchor"))if(!Set.of("START","END").contains(text(c,k)))bad("VALUE_INVALID");if(!c.get("maxLagSec").isNull()&&c.get("maxLagSec").longValue()<c.get("minLagSec").longValue())bad("VALUE_INVALID");}
  index(p.get("softPreferences"),"preferenceId");for(var soft:p.get("softPreferences")){if(!text(soft,"type").equals("END_BY"))bad("UNSUPPORTED_CAPABILITY");for(var id:soft.get("taskIds"))if(!tasks.containsKey(id.asText()))bad("REFERENCE_UNKNOWN");}
  var rv=p.get("revisionVector");for(var pair:List.of(new String[]{"sessionRowVersion","rowVersion"},new String[]{"stateRev","stateRev"},new String[]{"calendarRev","activeCalRev"}))if(!rv.get(pair[0]).equals(session.get(pair[1])))bad("PARENT_MISMATCH");if(!rv.get("rulesetRowVersion").equals(ruleset.get("rowVersion"))||!rv.get("calendarRowVersion").equals(calendar.get("rowVersion")))bad("PARENT_MISMATCH");
  var obj=p.get("objective");if(!text(obj,"direction").equals("MINIMIZE")||!text(obj,"aggregation").equals("WEIGHTED_SUM"))bad("UNSUPPORTED_CAPABILITY");for(var c:obj.get("components")){String component=text(c,"componentId");boolean known=component.equals("MAKESPAN");for(var soft:p.get("softPreferences"))known|=component.equals("END_BY:"+text(soft,"preferenceId"));if(!known)bad("UNSUPPORTED_CAPABILITY");if(!text(c,"weight").matches("0|[1-9][0-9]{0,18}")||!text(c,"unit").equals("SECOND"))bad("VALUE_INVALID");}
 }
 private static void sources(JsonNode n){if(n.isObject()){if(n.has("approvalStatus")&&!Set.of("SYNTHETIC_TEST_ONLY","APPROVED").contains(text(n,"approvalStatus")))missing("SOURCE_UNAPPROVED");for(var child:n)sources(child);}else if(n.isArray())for(var child:n)sources(child);}
 private static long bound(JsonNode n,String k,long fallback){return n.get(k).isNull()?fallback:n.get(k).longValue();}
 private static void edge(Set<String> e,String a,String b,String mobility){if(!e.contains(a+":"+b+":"+mobility))missing("TRAVEL_EDGE_MISSING");}
 private static void positive(JsonNode n,String k){if(n.get(k).longValue()<=0)bad("VALUE_INVALID");}
 private static void missing(String c){throw new SchedulerContractException("DATA_INCOMPLETE",c,"$/payload");}
 private static void bad(String c){SchedulerSchema.bad(c,"$/payload");}
}
