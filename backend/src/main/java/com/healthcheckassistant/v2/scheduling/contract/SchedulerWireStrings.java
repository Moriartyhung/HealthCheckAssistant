package com.healthcheckassistant.v2.scheduling.contract;
/** Wire-domain restrictions, deliberately separate from lossless JCS string canonicalization. */
final class SchedulerWireStrings {
 private SchedulerWireStrings(){}
 static void validate(String s,int min,int max,String path){
  SchedulerContractHashes.unicode(s);
  int length=s.codePointCount(0,s.length());
  boolean controls=s.codePoints().anyMatch(c->c<=0x1f||(c>=0x7f&&c<=0x9f));
  if(length<min||length>max||controls||s.codePoints().allMatch(SchedulerWireStrings::whiteSpace))SchedulerSchema.bad("VALUE_INVALID",path);
 }
 // Frozen Unicode White_Space set: do not substitute Java isBlank or Python isspace.
 private static boolean whiteSpace(int c){return (c>=9&&c<=13)||c==0x20||c==0x85||c==0xa0||c==0x1680||(c>=0x2000&&c<=0x200a)||c==0x2028||c==0x2029||c==0x202f||c==0x205f||c==0x3000;}
}
