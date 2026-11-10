package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.regex.Pattern;
/** Exact TS(6) to SECOND conversion. All checks are offline, never an arrival authorization. */
public final class SchedulerTimeBounds {
 private static final Pattern TS=Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-5][0-9](?:\\.[0-9]{1,6})?(?:Z|[+-][0-9]{2}:[0-9]{2})");
 private SchedulerTimeBounds(){}
 public static OffsetDateTime timestamp(String text){
  if(text.matches(".*\\.[0-9]{7,}(?:Z|[+-][0-9]{2}:[0-9]{2})$"))bad("TIME_PRECISION_UNSUPPORTED");
  if(!TS.matcher(text).matches()||text.startsWith("0000"))bad("TIME_FORMAT_INVALID");
  try{return OffsetDateTime.parse(text);}catch(DateTimeException e){bad("TIME_FORMAT_INVALID");return null;}
 }
 public static long seconds(OffsetDateTime epoch,OffsetDateTime t){var d=Duration.between(epoch.toInstant(),t.toInstant());if(d.getNano()!=0)bad("TIME_PRECISION_UNSUPPORTED");return d.getSeconds();}
 public static OffsetDateTime restore(String epoch,long offset,String region){return timestamp(epoch).toInstant().plusSeconds(offset).atZone(ZoneId.of(region)).toOffsetDateTime();}
 static void validate(JsonNode p){
  var time=p.get("time");if(!time.get("unit").asText().equals("SECOND")||time.get("tickSec").longValue()!=1)bad("UNSUPPORTED_CAPABILITY");
  var epoch=timestamp(time.get("epochAt").asText());var session=p.get("session");var start=timestamp(session.get("startsAt").asText());var end=timestamp(session.get("endsAt").asText());timestamp(p.get("capturedAt").asText());
  if(!epoch.toInstant().equals(start.toInstant()))bad("EPOCH_MISMATCH");
  var duration=seconds(start,end);if(duration<=0||duration!=time.get("horizonSec").longValue())bad("TIME_WINDOW_INVALID");
  try{var zone=ZoneId.of(time.get("timezoneRegion").asText());for(var t:new OffsetDateTime[]{epoch,start,end})if(!zone.getRules().getValidOffsets(t.toLocalDateTime()).contains(t.getOffset()))bad("TIMEZONE_MISMATCH");}catch(DateTimeException e){bad("TIMEZONE_MISMATCH");}
  checkOffsets(p,time.get("horizonSec").longValue());
 }
 private static void checkOffsets(JsonNode n,long h){if(n.isObject()){for(var it=n.fields();it.hasNext();){var e=it.next();String k=e.getKey();JsonNode v=e.getValue();if(java.util.Set.of("releaseSec","dueSec","earliestStartSec","latestEndSec","completedSec","atSec","startSec","endSec","earliestSec","targetSec").contains(k)&&!v.isNull()&&(v.longValue()<0||v.longValue()>h))bad("TIME_WINDOW_INVALID");checkOffsets(v,h);}}else if(n.isArray())for(var v:n)checkOffsets(v,h);}
 private static void bad(String c){SchedulerSchema.bad(c,"$/payload/time");}
}
