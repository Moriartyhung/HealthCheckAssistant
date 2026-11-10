package com.healthcheckassistant.v2.registration;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;
final class DemandImportFixtures {
 static final String HEADER="patientId,visitOccurrenceNo,examCode,examOccurrenceNo,variantCode,required,earliestStartAt,latestEndAt\r\n";
 static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
 static String rows(String patient,String exam){return patient+",1,FIRST,1,UNKNOWN,true,,\r\n"+patient+",1,"+exam+",1,UNKNOWN,true,,\r\n"+patient+",1,LAST,1,UNKNOWN,true,,\r\n";}
 static byte[] csv(){return bytes(HEADER+rows("00001","A")+rows("00002","B"));}
 static RegistrationContext context(){return RegistrationFixtures.context();}
 static Evidence evidence(byte[] csv){return evidence(csv,context());}
 static Evidence evidence(byte[] csv,RegistrationContext c){return new Evidence(c,Set.of("00001","00002"),true,"synthetic-demo","1",null,DemandImportHashes.sha256(csv),"synthetic:teacher-list-v1");}
 static byte[] metadata(byte[] csv){try{
  var c=context();var m=new Manifest(1,"synthetic-demo","1",null,c.sessionId(),c.rulesetId(),c.versionCode(),c.rulesetRowVersion(),c.policy().reference(),"synthetic:teacher-list-v1","demands.csv",DemandImportHashes.sha256(csv));
  return new ObjectMapper().writeValueAsBytes(m);
 }catch(Exception e){throw new AssertionError(e);}}
 static Report run(byte[] csv){return new PatientDemandImporter().dryRun(metadata(csv),csv,evidence(csv));}
 static boolean error(Report r,String code){return r.errors().stream().anyMatch(i->i.code().equals(code));}
}
