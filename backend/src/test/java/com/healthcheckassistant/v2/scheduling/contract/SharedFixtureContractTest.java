package com.healthcheckassistant.v2.scheduling.contract;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.DynamicTest;
import java.nio.file.*;
import java.util.stream.*;
import static org.junit.jupiter.api.Assertions.*;
class SharedFixtureContractTest {
 static final Path ROOT=Path.of("../shared-contract-fixtures/hc-scheduler-0.2");
 static final ObjectMapper M=new ObjectMapper();
 @TestFactory Stream<DynamicTest> fixtures() throws Exception {
  JsonNode manifest=M.readTree(Files.readAllBytes(ROOT.resolve("manifest.json")));
  return StreamSupport.stream(manifest.get("cases").spliterator(),false).map(c->DynamicTest.dynamicTest(c.get("caseId").asText(),()->{
   byte[] bytes=Files.readAllBytes(ROOT.resolve(c.get("inputFile").asText()));
   if(c.get("expectedCode").isNull()) {
    var dto=new StrictSchedulerJsonReader((task,ref)->c.path("syntheticSelectionEvidence").path(task).asText().equals(ref)).readInput(bytes); assertEquals("SYNTHETIC",dto.payload().get("dataClass").asText());
    assertEquals(dto.inputHash(),SchedulerContractHashes.inputHash(dto.document()));
   } else {var e=assertThrows(SchedulerContractException.class,()->new StrictSchedulerJsonReader().readInput(bytes));assertEquals(c.get("expectedCode").asText(),e.code());assertEquals(c.get("expectedStatus").asText(),e.status());}
  }));
 }
 @Test void resultIsDataNotAcceptance() throws Exception {var dto=new StrictSchedulerJsonReader().readResult(Files.readAllBytes(ROOT.resolve("F01/result-feasible.json"))); assertEquals("PENDING_JAVA_VALIDATION",dto.document().get("acceptanceStatus").asText());}
 @Test void immutableInput() throws Exception {var d=new StrictSchedulerJsonReader().readInput(Files.readAllBytes(ROOT.resolve("F01/normal.json")));var p=d.payload();((com.fasterxml.jackson.databind.node.ObjectNode)p).remove("tasks");assertTrue(d.payload().has("tasks"));}
 @Test void canonicalVectors() throws Exception {for(var v:M.readTree(Files.readAllBytes(ROOT.resolve("F17/canonical-vectors.json")))){assertEquals(v.get("canonicalUtf8Hex").asText(),java.util.HexFormat.of().formatHex(SchedulerContractHashes.canonical(v.get("value"))));assertEquals(v.get("sha256").asText(),SchedulerContractHashes.hash(v.get("value")));}}
}
