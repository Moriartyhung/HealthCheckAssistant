package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.databind.JsonNode;
/** Immutable output transport DTO only, not a full result verifier or publish grant. */
public record UnifiedSchedulingResult(JsonNode document) {
 public UnifiedSchedulingResult {document=document.deepCopy();}
 @Override public JsonNode document(){return document.deepCopy();}
 public String contractVersion(){return document.get("contractVersion").asText();}
 public String inputHash(){return document.get("inputHash").asText();}
 public String snapshotHash(){return document.get("snapshotHash").asText();}
 public String runId(){return document.get("run").get("runId").asText();}
 public String resultStatus(){return document.get("resultStatus").asText();}
 @Override public String toString(){return "UnifiedSchedulingResult[unaccepted, redacted]";}
}
