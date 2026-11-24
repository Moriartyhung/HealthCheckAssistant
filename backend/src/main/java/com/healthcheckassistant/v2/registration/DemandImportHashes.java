package com.healthcheckassistant.v2.registration;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.math.BigInteger;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;
/** DEMAND-CANON-1: fixed keys, UTF-8 ordering and UTC microsecond timestamps. */
public final class DemandImportHashes {
 private DemandImportHashes() {}
 private static final ObjectMapper JSON=new ObjectMapper();
 private static final Comparator<String> UTF8=(a,b)->Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8));
 private static LinkedHashMap<String,Object> object(Object... pairs){var map=new LinkedHashMap<String,Object>();for(int i=0;i<pairs.length;i+=2)map.put((String)pairs[i],pairs[i+1]);return map;}
 private static String hash(Object value){try{return sha256(JSON.writeValueAsBytes(value));}catch(Exception e){throw new IllegalArgumentException("Invalid canonical content");}}
 public static String sha256(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}}
 private static Object sorted(Set<String> values){return values==null?null:values.stream().sorted(UTF8).toList();}
 public static String policyHash(RegistrationPolicy p){
  var variants=new TreeMap<String,Object>(UTF8);if(p.allowedVariants()!=null)p.allowedVariants().forEach((k,v)->variants.put(k,sorted(v)));
  return hash(object("format","DEMAND-POLICY-1","reference",p.reference(),"firstLast",p.firstLast()==null?null:p.firstLast().name(),"allowedVariants",p.allowedVariants()==null?null:variants,"variantDecisionRequiredExamCodes",sorted(p.variantDecisionRequiredExamCodes()),"allowedMobilityProfiles",sorted(p.allowedMobilityProfiles())));
 }
 private static Object identity(Manifest m){return object("schemaVersion",m.schemaVersion(),"manifestId",m.manifestId(),"revision",m.revision(),"supersedesRevision",m.supersedesRevision(),"sessionId",m.sessionId(),"rulesetId",m.rulesetId(),"versionCode",m.versionCode(),"rulesetRowVersion",m.rulesetRowVersion(),"policyRef",m.policyRef(),"sourceDocumentRef",m.sourceDocumentRef());}
 static String time(String value){return value==null?null:OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'"));}
 public static String entryHash(Manifest m,String patientId,String visitOccurrenceNo,List<VisitRegistrationRequest.ExamRequirement> requirements){
  var rows=new ArrayList<>(requirements);rows.sort(Comparator.comparing(VisitRegistrationRequest.ExamRequirement::examCode,UTF8).thenComparing(r->new BigInteger(r.occurrenceNo())));
  var body=rows.stream().map(r->object("examCode",r.examCode(),"examOccurrenceNo",r.occurrenceNo(),"variantCode",r.variantCode(),"required",r.required(),"earliestStartAt",time(r.earliestStartAt()),"latestEndAt",time(r.latestEndAt()))).toList();
  return hash(object("format","DEMAND-CANON-1","manifest",identity(m),"patientId",patientId,"visitOccurrenceNo",visitOccurrenceNo,"requirements",body));
 }
 public static String catalogHash(Manifest m,String metadataRawHash,String csvRawHash,String policyHash,Map<String,Entry> entries){
  var sorted=new TreeMap<String,Object>(UTF8);entries.forEach((k,v)->sorted.put(k,object("reference",v.reference(),"patientId",v.patientId(),"visitOccurrenceNo",v.visitOccurrenceNo(),"contentHash",v.contentHash(),"locations",v.locations().stream().sorted(Comparator.comparingInt(Location::recordNo).thenComparingInt(Location::startLine).thenComparingInt(Location::endLine).thenComparing(Location::rawHash,UTF8)).map(l->object("recordNo",l.recordNo(),"startLine",l.startLine(),"endLine",l.endLine(),"rawHash",l.rawHash())).toList())));
  return hash(object("format","DEMAND-CATALOG-1","manifest",identity(m),"dataFile",m.dataFile(),"dataSha256",m.dataSha256(),"metadataRawHash",metadataRawHash,"csvRawHash",csvRawHash,"policyHash",policyHash,"entries",sorted));
 }
}

