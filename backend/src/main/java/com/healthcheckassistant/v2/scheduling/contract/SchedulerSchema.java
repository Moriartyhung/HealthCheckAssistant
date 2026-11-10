package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.databind.*;
/** Evaluates precisely the closed, portable JSON-Schema keywords shipped with this stage. */
final class SchedulerSchema {
 private SchedulerSchema(){}
 static JsonNode load(String name){try(var in=SchedulerSchema.class.getResourceAsStream("/scheduler-v02/"+name+".schema.json")){if(in==null)throw new IllegalStateException("Missing contract schema");return new ObjectMapper().readTree(in);}catch(java.io.IOException e){throw new IllegalStateException("Cannot load contract schema",e);}}
 static void check(JsonNode n,JsonNode s,String path){
  if(s.isBoolean()){if(!s.booleanValue())bad("UNSUPPORTED_STAGE1_SHAPE",path);return;}
  JsonNode type=s.get("type");boolean ok=false;if(type.isArray()){for(var t:type)ok|=matches(n,t.asText());}else ok=matches(n,type.asText());
  if(!ok){if(n.isNull())throw new SchedulerContractException("DATA_INCOMPLETE","MISSING_FACT",path);bad("TYPE_INVALID",path);}
  if(n.isObject()){
   var props=s.get("properties");for(var it=n.fieldNames();it.hasNext();){String k=it.next();SchedulerContractHashes.unicode(k);if(!props.has(k))bad("UNKNOWN_FIELD",path+"/"+k);}
   for(var k:s.get("required"))if(!n.has(k.asText()))throw new SchedulerContractException("DATA_INCOMPLETE","MISSING_FACT",path+"/"+k.asText());
   for(var it=n.fields();it.hasNext();){var e=it.next();check(e.getValue(),props.get(e.getKey()),path+"/"+e.getKey());}
  }else if(n.isArray()){
   if(n.size()>s.path("maxItems").asInt(20000))bad("RESOURCE_LIMIT",path);for(int i=0;i<n.size();i++)check(n.get(i),s.get("items"),path+"/"+i);
  }else if(n.isTextual()){
   String v=n.textValue();SchedulerContractHashes.unicode(v);
   if(v.length()<s.path("minLength").asInt(0)||v.length()>s.path("maxLength").asInt(4096))bad("VALUE_INVALID",path);
   if(s.has("pattern")&&!v.matches(s.get("pattern").asText()))bad("VALUE_INVALID",path);
  }else if(n.isIntegralNumber()){
   if(n.bigIntegerValue().compareTo(s.path("minimum").bigIntegerValue())<0||n.bigIntegerValue().compareTo(s.path("maximum").bigIntegerValue())>0)bad("VALUE_INVALID",path);
  }
 }
 private static boolean matches(JsonNode n,String type){return switch(type){case "object"->n.isObject();case "array"->n.isArray();case "string"->n.isTextual();case "integer"->n.isIntegralNumber();case "boolean"->n.isBoolean();case "null"->n.isNull();default->false;};}
 static void bad(String code,String path){throw new SchedulerContractException("INPUT_INVALID",code,path);}
}
