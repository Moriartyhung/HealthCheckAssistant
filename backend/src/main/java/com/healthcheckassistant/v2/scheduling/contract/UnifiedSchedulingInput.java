package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
/** Typed envelope and defensively copied, schema-checked payload; no authorization/readiness claim. */
public record UnifiedSchedulingInput(String contractVersion,String hashProfile,String correlationId,
        String snapshotId,String snapshotHash,String inputHash,JsonNode payload) {
 public UnifiedSchedulingInput {payload=payload.deepCopy();}
 public UnifiedSchedulingInput(JsonNode n){this(n.get("contractVersion").asText(),n.get("hashProfile").asText(),n.get("correlationId").asText(),n.get("snapshotId").asText(),n.get("snapshotHash").asText(),n.get("inputHash").asText(),n.get("payload"));}
 @Override public JsonNode payload(){return payload.deepCopy();}
 public JsonNode document(){var n=new ObjectMapper().createObjectNode();n.put("contractVersion",contractVersion);n.put("hashProfile",hashProfile);n.put("correlationId",correlationId);n.put("snapshotId",snapshotId);n.put("snapshotHash",snapshotHash);n.put("inputHash",inputHash);n.set("payload",payload.deepCopy());return n;}
 @Override public String toString(){return "UnifiedSchedulingInput[offline synthetic, redacted]";}
}
