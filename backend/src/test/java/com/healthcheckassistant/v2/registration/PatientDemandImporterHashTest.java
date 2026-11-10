package com.healthcheckassistant.v2.registration;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;
import static com.healthcheckassistant.v2.registration.DemandImportFixtures.*;
class PatientDemandImporterHashTest {
 @Test void callerMutationCannotChangeValidatedMetadataHash(){
  byte[] data=csv(),metadata=metadata(data);String captured=DemandImportHashes.sha256(metadata);var c=context();
  var charset=new java.nio.charset.Charset("synthetic-mutating-utf8",new String[0]){
   public boolean contains(java.nio.charset.Charset other){return StandardCharsets.UTF_8.contains(other);}
   public java.nio.charset.CharsetDecoder newDecoder(){return StandardCharsets.UTF_8.newDecoder();}
   public java.nio.charset.CharsetEncoder newEncoder(){metadata[metadata.length-2]=metadata[metadata.length-2]=='a'?(byte)'b':(byte)'a';return StandardCharsets.UTF_8.newEncoder();}
  };
  var ctx=new RegistrationContext(c.sessionId(),c.rulesetId(),c.versionCode(),c.rulesetStatus(),c.sessionMode(),c.sessionStatus(),c.rulesetRowVersion(),c.sessionRowVersion(),c.stateRev(),c.scopeGeneration(),charset,c.definitions(),c.rules(),c.policy());
  var result=new PatientDemandImporter().dryRun(metadata,data,evidence(data,ctx));
  assertTrue(result.catalog().isPresent(),result.errors().toString());assertNotEquals(captured,DemandImportHashes.sha256(metadata));assertEquals(captured,result.catalog().orElseThrow().metadataRawHash());
 }
 @Test void adviceAndErrorsAreBoundedWithoutBlockingValidCatalog(){
  var c=context();var rules=new ArrayList<>(c.rules());for(int i=0;i<40;i++)rules.add(RegistrationFixtures.precedence("SOFT-"+i,"SOFT","13","12",0L,null));
  var many=new StringBuilder(HEADER);var ids=new HashSet<String>();for(int i=0;i<40;i++){String id="P"+i;ids.add(id);many.append(rows(id,"A"));}
  byte[] data=bytes(many.toString());var ctx=RegistrationFixtures.context("OPEN",c.policy(),c.definitions(),rules);var base=evidence(data);var e=new Evidence(ctx,ids,true,base.manifestId(),base.revision(),null,base.dataSha256(),base.sourceDocumentRef());var r=new PatientDemandImporter().dryRun(metadata(data),data,e);
  assertTrue(r.catalog().isPresent(),r.errors().toString());assertTrue(r.warnings().size()<=1001);assertTrue(r.warnings().stream().anyMatch(i->i.code().equals("DIAGNOSTIC_LIMIT_REACHED")));assertTrue(r.warnings().stream().anyMatch(i->i.code().equals("SOURCE_NOT_APPROVED")));
 }
 @Test void catalogHashPinsAuditLocations(){var cat=run(csv()).catalog().orElseThrow();var altered=new LinkedHashMap<>(cat.entries());var old=altered.values().iterator().next();altered.put(old.reference(),new Entry(old.reference(),old.patientId(),old.visitOccurrenceNo(),old.contentHash(),old.requirements(),List.of(new Location(999,999,999,"a".repeat(64)))));assertNotEquals(cat.catalogHash(),DemandImportHashes.catalogHash(cat.manifest(),cat.metadataRawHash(),cat.csvRawHash(),cat.policyHash(),altered));}
 @Test void entryHashCanonicalizesOffsetToUtcMicroseconds(){var cat=run(csv()).catalog().orElseThrow();var a=List.of(new VisitRegistrationRequest.ExamRequirement("A","1","UNKNOWN",true,"2026-11-08T08:00:00.123456+08:00",null));var b=List.of(new VisitRegistrationRequest.ExamRequirement("A","1","UNKNOWN",true,"2026-11-08T00:00:00.123456Z",null));assertEquals(DemandImportHashes.entryHash(cat.manifest(),"00001","1",a),DemandImportHashes.entryHash(cat.manifest(),"00001","1",b));}
 @Test void duplicateReportsOffendingPhysicalRow(){var r=run(bytes(HEADER+rows("00001","A")+"00001,1,A,1,UNKNOWN,true,,\r\n"));assertTrue(r.errors().stream().anyMatch(i->i.code().equals("DUPLICATE_DEMAND_ROW")&&i.recordNo()==5));}
 @Test void revisionOneCannotSupersede(){var data=csv();var raw=new String(metadata(data),StandardCharsets.UTF_8).replace("\"supersedesRevision\":null","\"supersedesRevision\":\"1\"");var e=evidence(data);var claims=new Evidence(e.context(),e.patientIds(),true,e.manifestId(),"1","1",e.dataSha256(),e.sourceDocumentRef());assertTrue(error(new PatientDemandImporter().dryRun(bytes(raw),data,claims),"INVALID_IMPORT_SCHEMA"));}
}


