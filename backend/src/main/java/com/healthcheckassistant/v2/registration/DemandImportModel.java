package com.healthcheckassistant.v2.registration;
import java.util.*;
/** Immutable offline validation result. None of these objects represents source approval. */
public final class DemandImportModel {
 private DemandImportModel() {}
 public record Manifest(int schemaVersion,String manifestId,String revision,String supersedesRevision,String sessionId,String rulesetId,String versionCode,String rulesetRowVersion,String policyRef,String sourceDocumentRef,String dataFile,String dataSha256) {
  @Override public String toString(){return "Manifest[redacted]";}
 }
 public record Entry(String reference,String patientId,String visitOccurrenceNo,String contentHash,List<VisitRegistrationRequest.ExamRequirement> requirements,List<Location> locations) {
  public Entry { requirements=List.copyOf(requirements); locations=List.copyOf(locations); }
  @Override public String toString(){return "Entry[redacted]";}
 }
 public record Location(int recordNo,int startLine,int endLine,String rawHash) {}
 public record Catalog(Manifest manifest,String metadataRawHash,String csvRawHash,String policyHash,String catalogHash,Map<String,Entry> entries) {
  public Catalog { entries=Collections.unmodifiableMap(new LinkedHashMap<>(entries)); }
  @Override public String toString(){return "Catalog[redacted]";}
 }
 public record Evidence(RegistrationContext context,Set<String> patientIds,boolean patientMasterVerified,String manifestId,String revision,String supersedesRevision,String dataSha256,String sourceDocumentRef) {
  public Evidence { patientIds=patientIds==null?Set.of():Set.copyOf(patientIds); }
  @Override public String toString(){return "Evidence[redacted]";}
 }
 public record Issue(String code,String field,int recordNo,int startLine,int endLine) {
  public Issue { if(code==null || !code.matches("[A-Z_]{1,80}")) code="INVALID_IMPORT_SCHEMA"; if(field==null || !field.matches("[A-Za-z0-9._\\[\\]/-]{0,120}")) field="input"; }
  public String message(){return switch(code){case "SOURCE_NOT_APPROVED" -> "Validated source still requires trusted approval."; case "INVALID_ENCODING" -> "Input must be strict UTF-8."; default -> "Offline demand validation reported "+code+".";};}
  @Override public String toString(){return "Issue[code="+code+", recordNo="+recordNo+", startLine="+startLine+", endLine="+endLine+"]";}
 }
 public record Report(Optional<Catalog> catalog,List<Issue> errors,List<Issue> warnings) {
  public Report { errors=List.copyOf(errors);warnings=List.copyOf(warnings); catalog=errors.isEmpty()?Objects.requireNonNull(catalog):Optional.empty(); }
  @Override public String toString(){return "Report[errors="+errors.size()+", warnings="+warnings.size()+"]";}
 }
}
