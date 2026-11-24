package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** JCS for the contract's safe-integer JSON subset. No normalization or float conversion. */
public final class SchedulerContractHashes {
 public static final List<String> FACT_KEYS=List.of("dataClass","capturedAt","time","session","ruleset","calendar","revisionVector","policies","visits","exams","tasks","locations","stations","offerings","capacityWindows","travelEdges","constraints","softPreferences","locks","initialObservationsComplete");
 private SchedulerContractHashes(){}
 public static byte[] canonical(JsonNode n){var b=new StringBuilder();write(n,b);return b.toString().getBytes(StandardCharsets.UTF_8);}
 public static String hash(JsonNode n){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical(n)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
 public static String inputHash(JsonNode envelope){ObjectNode copy=envelope.deepCopy();copy.remove("inputHash");return hash(copy);}
 public static String snapshotHash(JsonNode payload){var m=new com.fasterxml.jackson.databind.ObjectMapper();var root=m.createObjectNode();root.put("snapshotProfile","hc-scheduler-facts/0.2");var facts=root.putObject("facts");for(String k:FACT_KEYS){if(!payload.has(k))throw fail("MISSING_FACT");facts.set(k,payload.get(k));}return hash(root);}
 public static String baseRevisionHash(JsonNode payload){if(!payload.has("revisionVector"))throw fail("MISSING_FACT");return hash(payload.get("revisionVector"));}
 private static SchedulerContractException fail(String c){return new SchedulerContractException("INPUT_INVALID",c,"$");}
 private static void write(JsonNode n,StringBuilder b){
  if(n==null)throw fail("MISSING_FACT");
  if(n.isObject()){b.append('{');var keys=new ArrayList<String>();n.fieldNames().forEachRemaining(keys::add);Collections.sort(keys);boolean first=true;for(var k:keys){if(!first)b.append(',');first=false;quote(k,b);b.append(':');write(n.get(k),b);}b.append('}');}
  else if(n.isArray()){b.append('[');boolean first=true;for(var x:n){if(!first)b.append(',');first=false;write(x,b);}b.append(']');}
  else if(n.isTextual())quote(n.textValue(),b);
  else if(n.isIntegralNumber()){if(n.bigIntegerValue().abs().compareTo(java.math.BigInteger.valueOf(9007199254740991L))>0)throw fail("INTEGER_RANGE_INVALID");b.append(n.bigIntegerValue());}
  else if(n.isNull())b.append("null");else if(n.isBoolean())b.append(n.booleanValue());else throw fail("INTEGER_LEXEME_INVALID");
 }
 static void unicode(String s){for(int i=0;i<s.length();i++){char c=s.charAt(i);if(Character.isHighSurrogate(c)){if(++i>=s.length()||!Character.isLowSurrogate(s.charAt(i)))throw fail("INVALID_UNICODE");}else if(Character.isLowSurrogate(c))throw fail("INVALID_UNICODE");}}
 private static void quote(String s,StringBuilder b){unicode(s);b.append('"');for(int i=0;i<s.length();i++){char c=s.charAt(i);switch(c){case '"'->b.append("\\\"");case '\\'->b.append("\\\\");case '\b'->b.append("\\b");case '\f'->b.append("\\f");case '\n'->b.append("\\n");case '\r'->b.append("\\r");case '\t'->b.append("\\t");default->{if(c<32)b.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else b.append(c);}}}b.append('"');}
}
