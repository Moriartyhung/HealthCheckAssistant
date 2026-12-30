package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
/** Offline synthetic-only parser. Does not register a Spring bean, grant access, or call a repository. */
public final class StrictSchedulerJsonReader {
 private static final int DEFAULT_TOKEN_LIMIT=100_000;
 private final int inputTokenLimit;
 private final SyntheticSelectionEvidence selectionEvidence;
 public StrictSchedulerJsonReader(){this(SyntheticSelectionEvidence.unavailable());}
 public StrictSchedulerJsonReader(SyntheticSelectionEvidence evidence){this(evidence,DEFAULT_TOKEN_LIMIT);}
 private StrictSchedulerJsonReader(SyntheticSelectionEvidence evidence,int inputTokenLimit){
  this.selectionEvidence=Objects.requireNonNull(evidence);
  this.inputTokenLimit=inputTokenLimit;
 }
 /** Larger synthetic requests only. Replies and the byte limit retain their usual bounds. */
 static StrictSchedulerJsonReader forV3Load(){return new StrictSchedulerJsonReader(SyntheticSelectionEvidence.unavailable(),180_000);}

 private static final JsonFactory FACTORY=JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(128).maxStringLength(4096).maxNumberLength(32).build()).build();
 private static final ObjectMapper M=new ObjectMapper(FACTORY);
 private static final Set<String> CAPS=Set.of("SECONDS","OCCURRENCE","CROSS_LOCATION_CANDIDATES","PRECEDENCE","CAPACITY_WINDOWS","UNSELECTED_OPTIONAL_EXCLUSION");
 private static final JsonNode INPUT=SchedulerSchema.load("input"),RESULT=SchedulerSchema.load("result");
 public UnifiedSchedulingInput readInput(byte[] bytes){
  var input=readInputEnvelope(bytes);
  validateCandidates(input);
  return input;
 }

 UnifiedSchedulingInput readInputEnvelope(byte[] bytes){
  JsonNode n=parseInput(bytes);version(n);if(n.at("/payload/locks").isArray()&&!n.at("/payload/locks").isEmpty())bad("UNSUPPORTED_CAPABILITY");SchedulerSchema.check(n,INPUT,"$");JsonNode p=n.get("payload");
  if(!p.get("dataClass").asText().equals("SYNTHETIC"))bad("NON_SYNTHETIC_DATA_REJECTED");
  if(!p.get("executionMode").asText().equals("INITIAL_PENDING_ONLY")||!p.get("locks").isEmpty())bad("UNSUPPORTED_CAPABILITY");
  for(var c:p.get("run").get("requiredCapabilities"))if(!CAPS.contains(c.asText()))bad("UNSUPPORTED_CAPABILITY");
  if(!p.get("initialObservationsComplete").booleanValue())throw new SchedulerContractException("DATA_INCOMPLETE","MISSING_FACT","$/payload/initialObservationsComplete");
  SchedulerTimeBounds.validate(p);
  if(!SchedulerContractHashes.snapshotHash(p).equals(n.get("snapshotHash").asText()))bad("SNAPSHOT_HASH_MISMATCH");
  if(!SchedulerContractHashes.inputHash(n).equals(n.get("inputHash").asText()))bad("INPUT_HASH_MISMATCH");
  return new UnifiedSchedulingInput(n);
 }

 void validateCandidates(UnifiedSchedulingInput input){
  SchedulerCandidateValidator.validate(input.payload(),selectionEvidence);
 }
 /** Structural output DTO only. This method deliberately does NOT accept or publish a schedule. */
 public UnifiedSchedulingResult readResult(byte[] bytes){var n=parse(bytes);version(n);SchedulerSchema.check(n,RESULT,"$");
  if(!Set.of("OPTIMAL","FEASIBLE","INFEASIBLE","UNKNOWN","MODEL_INVALID","DATA_INCOMPLETE","INPUT_INVALID","SOLVER_UNAVAILABLE","CHECK_FAILED").contains(n.get("resultStatus").asText()))bad("VALUE_INVALID");
  if(!n.get("publishStatus").asText().equals("NOT_PUBLISHED")||n.get("isOfficialSchedule").booleanValue()||!Set.of("PENDING_JAVA_VALIDATION","REJECTED").contains(n.get("acceptanceStatus").asText()))bad("RESULT_NOT_ACCEPTED");
  var status=n.get("resultStatus").asText();var solver=n.get("solver");
  if(!Set.of("NOT_RUN","OPTIMAL","FEASIBLE","INFEASIBLE","UNKNOWN","MODEL_INVALID").contains(solver.get("solveStatus").asText()))bad("VALUE_INVALID");
  if(!Set.of("NOT_STARTED","PROVEN_OPTIMAL","PROVEN_INFEASIBLE","MODEL_REJECTED","TIME_LIMIT","DETERMINISTIC_LIMIT","CANCELLED","RESOURCE_LIMIT","UNSPECIFIED").contains(solver.get("terminationReason").asText()))bad("VALUE_INVALID");
  if(!Set.of("OPTIMAL","FEASIBLE").contains(status)&&!n.get("assignments").isEmpty())bad("RESULT_NOT_ACCEPTED");
  for(String k:List.of("objectiveValue","bestBound","relativeGap"))decimal(solver.get(k));
  var diagnostics=solver.get("diagnostics");decimal(diagnostics.get("wallTimeSec"));decimal(diagnostics.get("deterministicTime"));decimal(diagnostics.get("limits").get("maxDeterministicTime"));
  if(Set.of("TIME_LIMIT","DETERMINISTIC_LIMIT","CANCELLED","RESOURCE_LIMIT").contains(solver.get("terminationReason").asText())&&diagnostics.get("terminationEvidence").isNull())bad("TERMINATION_EVIDENCE_MISSING");
  return new UnifiedSchedulingResult(n);
 }
 /** Basic binding to the original offline input only; deliberately not a feasibility/freshness validator. */
 public UnifiedSchedulingResult readResult(byte[] bytes,UnifiedSchedulingInput input){
  Objects.requireNonNull(input);var result=readResult(bytes);var n=result.document();var original=input.document();var p=input.payload();
  for(var key:List.of("contractVersion","hashProfile","correlationId","snapshotId","snapshotHash","inputHash"))if(!n.get(key).equals(original.get(key)))bad("RESULT_BINDING_MISMATCH");
  var run=n.get("run");if(!run.get("baseRevisionHash").asText().equals(SchedulerContractHashes.baseRevisionHash(p)))bad("BASE_REVISION_HASH_MISMATCH");
  for(var key:List.of("runId","sessionId","rulesetId","parentRunId"))if(!run.get(key).equals(p.get("run").get(key)))bad("RESULT_BINDING_MISMATCH");
  if(!run.get("baseStateRev").equals(p.get("session").get("stateRev"))||!run.get("calRev").equals(p.get("calendar").get("calRev")))bad("RESULT_BINDING_MISMATCH");
  var tasks=SchedulerCandidateValidator.index(p.get("tasks"),"taskId");var candidates=SchedulerCandidateValidator.index(p.get("candidates"),"candidateId");
  for(var a:n.get("assignments")){
   var task=tasks.get(a.get("taskId").asText());var c=candidates.get(a.get("candidateId").asText());if(task==null||c==null)bad("RESULT_BINDING_MISMATCH");
   for(var key:List.of("runId","taskId","visitId","offeringId","checkpointId","locationId"))if(!a.get(key).equals(c.get(key)))bad("RESULT_BINDING_MISMATCH");
  }
  return result;
 }
 private static void decimal(JsonNode v){if(!v.isNull()&&!v.asText().matches("(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?"))bad("VALUE_INVALID");}
 private static void version(JsonNode n){if(!n.isObject())bad("TYPE_INVALID");if(n.has("contractVersion")&&!n.get("contractVersion").asText().equals("hc-scheduler/0.2-proposal"))bad("UNSUPPORTED_CONTRACT");if(n.has("hashProfile")&&!n.get("hashProfile").asText().equals("JCS-SHA256-V1"))bad("UNSUPPORTED_CONTRACT");}
 JsonNode parseInput(byte[] bytes){return parse(bytes,inputTokenLimit);}
 static JsonNode parse(byte[] bytes){return parse(bytes,DEFAULT_TOKEN_LIMIT);}
 private static JsonNode parse(byte[] bytes,int tokenLimit){
  if(bytes==null||bytes.length>2_000_000)bad("RESOURCE_LIMIT");
  try{
   String raw=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
   try(var p=FACTORY.createParser(raw)){JsonToken t;int tokens=0;while((t=p.nextToken())!=null){if(++tokens>tokenLimit)bad("RESOURCE_LIMIT");if(t==JsonToken.VALUE_NUMBER_FLOAT||(t==JsonToken.VALUE_NUMBER_INT&&!p.getText().matches("0|[1-9][0-9]*")))bad("INTEGER_LEXEME_INVALID");}}
   try(var p=FACTORY.createParser(raw)){JsonNode n=M.readTree(p);if(n==null||p.nextToken()!=null)bad("INVALID_JSON");unicode(n);return n;}
  }catch(SchedulerContractException e){throw e;}catch(java.io.IOException e){throw new SchedulerContractException("INPUT_INVALID","INVALID_JSON","$");}
 }
 private static void unicode(JsonNode n){if(n.isTextual())SchedulerContractHashes.unicode(n.asText());else if(n.isObject()){n.fieldNames().forEachRemaining(SchedulerContractHashes::unicode);for(var c:n)unicode(c);}else if(n.isArray())for(var c:n)unicode(c);}
 private static void bad(String c){SchedulerSchema.bad(c,"$");}
}
