package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
/** Narrow mathematical precheck on supplied facts; NEVER source approval or a CP-SAT result. */
final class SchedulerCandidateAvailability {
 private SchedulerCandidateAvailability(){}
 static void missingCandidate(JsonNode task,JsonNode visit,JsonNode payload,Map<String,JsonNode> offers,Map<String,JsonNode> windows){
  long lo=Math.max(0,Math.max(bound(visit,"releaseSec",0),bound(task,"earliestStartSec",0)));
  long hi=Math.min(payload.get("time").get("horizonSec").longValue(),Math.min(bound(visit,"dueSec",Long.MAX_VALUE),bound(task,"latestEndSec",Long.MAX_VALUE)));
  // Every service duration is positive. This proves impossibility independently of missing offerings.
  if(lo>=hi)hardEmpty();
  boolean hasOffering=false,complete=true,anyFits=false;
  for(var offer:offers.values())if(offer.get("examDefId").equals(task.get("examDefId"))){
   hasOffering=true;boolean hasWindow=false;
   for(var w:windows.values())if(w.get("offeringId").equals(offer.get("offeringId"))){
    hasWindow=true;long l=Math.max(lo,w.get("startSec").longValue()),u=Math.min(hi,w.get("endSec").longValue());
    if(l<=u&&offer.get("durationSec").longValue()<=u-l)anyFits=true;
   }
   if(!hasWindow)complete=false; // no exclusion evidence: do not invent a closed or infeasible offering
  }
  if(hasOffering&&complete&&!anyFits)hardEmpty();
  throw new SchedulerContractException("DATA_INCOMPLETE","CANDIDATE_MISSING","$/payload/candidates");
 }
 private static long bound(JsonNode n,String key,long fallback){return n.get(key).isNull()?fallback:n.get(key).longValue();}
 private static void hardEmpty(){throw new SchedulerContractException("INFEASIBLE","HARD_WINDOW_EMPTY","$/payload/candidates");}
}
