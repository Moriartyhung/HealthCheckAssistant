package com.healthcheckassistant.v2.registration;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;
import static com.healthcheckassistant.v2.registration.RegistrationInputValidator.*;
/** Bounded, read-only offline importer. Validation never grants approval or registration readiness. */
public final class PatientDemandImporter {
 private static final int META_MAX=65536,CSV_MAX=5*1024*1024;
 private static final String HEADER="patientId,visitOccurrenceNo,examCode,examOccurrenceNo,variantCode,required,earliestStartAt,latestEndAt";
 private static final Set<String> KEYS=Set.of("schemaVersion","manifestId","revision","supersedesRevision","sessionId","rulesetId","versionCode","rulesetRowVersion","policyRef","sourceDocumentRef","dataFile","dataSha256");
 private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build());
 private static final class Invalid extends Exception {final String code;Invalid(String code){this.code=code;}}
 private static final class Diagnostics extends ArrayList<Issue> {
  @Override public boolean add(Issue value){if(size()<1000)return super.add(value);if(size()==1000)super.add(issue("DIAGNOSTIC_LIMIT_REACHED","report",null));return false;}
 }
 private record Row(List<String> fields,int number,int start,int end,String raw) {}
 private static Issue issue(String code,String field,Row row){return new Issue(code,field,row==null?0:row.number(),row==null?0:row.start(),row==null?0:row.end());}
 private static Report failed(String code){return new Report(Optional.empty(),List.of(issue(code,"input",null)),List.of());}
 public Report dryRun(Path directory,Evidence evidence){
  try {
   Path dir=directory.toAbsolutePath().normalize();
   for(Path p=dir;p!=null;p=p.getParent())if(Files.isSymbolicLink(p))return failed("UNSAFE_IMPORT_PATH");
   if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))return failed("UNSAFE_IMPORT_PATH");
   return dryRun(read(dir.resolve("manifest.json"),META_MAX),read(dir.resolve("demands.csv"),CSV_MAX),evidence);
  }catch(Invalid e){return failed(e.code);}catch(IOException|RuntimeException e){return failed("IMPORT_IO_ERROR");}
 }
 private static byte[] read(Path p,int max)throws IOException,Invalid {
  if(Files.isSymbolicLink(p)||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))throw new Invalid("UNSAFE_IMPORT_PATH");
  try(var in=Files.newByteChannel(p,Set.of(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS));var stream=java.nio.channels.Channels.newInputStream(in)){
   byte[] bytes=stream.readNBytes(max+1);if(bytes.length>max)throw new Invalid("IMPORT_LIMIT_EXCEEDED");return bytes;
  }
 }
 private static String utf8(byte[] bytes)throws Invalid {
  try {String value=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();return value.startsWith("\ufeff")?value.substring(1):value;}
  catch(CharacterCodingException e){throw new Invalid("INVALID_ENCODING");}
 }
 private static Manifest manifest(String source)throws Invalid {
  try(var parser=JSON.createParser(source)){
   JsonNode n=JSON.readTree(parser);if(n==null||!n.isObject()||parser.nextToken()!=null||n.size()!=KEYS.size())throw new Invalid("INVALID_IMPORT_SCHEMA");
   var names=n.fieldNames();while(names.hasNext())if(!KEYS.contains(names.next()))throw new Invalid("INVALID_IMPORT_SCHEMA");
   if(!n.get("schemaVersion").isIntegralNumber()||!n.get("schemaVersion").canConvertToInt()||n.get("schemaVersion").intValue()!=1)throw new Invalid("INVALID_IMPORT_SCHEMA");
   for(String k:KEYS)if(!k.equals("schemaVersion")&&!k.equals("supersedesRevision")&&!n.get(k).isTextual())throw new Invalid("INVALID_IMPORT_SCHEMA");
   if(!n.get("supersedesRevision").isNull()&&!n.get("supersedesRevision").isTextual())throw new Invalid("INVALID_IMPORT_SCHEMA");
   Manifest m=new Manifest(1,n.get("manifestId").textValue(),n.get("revision").textValue(),n.get("supersedesRevision").textValue(),n.get("sessionId").textValue(),n.get("rulesetId").textValue(),n.get("versionCode").textValue(),n.get("rulesetRowVersion").textValue(),n.get("policyRef").textValue(),n.get("sourceDocumentRef").textValue(),n.get("dataFile").textValue(),n.get("dataSha256").textValue());
   if(!m.manifestId().matches("[A-Za-z0-9_-]{1,64}")||!id(m.revision())||(m.supersedesRevision()!=null&&!id(m.supersedesRevision()))||!id(m.sessionId())||!id(m.rulesetId())||!text(m.versionCode(),64)||!revision(m.rulesetRowVersion())||!text(m.policyRef(),1000)||!text(m.sourceDocumentRef(),1000)||!"demands.csv".equals(m.dataFile())||!m.dataSha256().matches("[a-fA-F0-9]{64}"))throw new Invalid("INVALID_IMPORT_SCHEMA");
   if(("1".equals(m.revision()))!=(m.supersedesRevision()==null) || (m.supersedesRevision()!=null && new java.math.BigInteger(m.supersedesRevision()).compareTo(new java.math.BigInteger(m.revision()))>=0))throw new Invalid("INVALID_IMPORT_SCHEMA");
   return m;
  }catch(Invalid e){throw e;}catch(IOException|RuntimeException e){throw new Invalid("INVALID_IMPORT_SCHEMA");}
 }
 public Report dryRun(byte[] metadata,byte[] csv,Evidence evidence){
  if(metadata==null||csv==null)return failed("INVALID_IMPORT_SCHEMA");
  if(metadata.length>META_MAX||csv.length>CSV_MAX)return failed("IMPORT_LIMIT_EXCEEDED");
  metadata=metadata.clone();csv=csv.clone();
  var errors=new Diagnostics();var warnings=new Diagnostics();
  try {
   Manifest m=manifest(utf8(metadata));String source=utf8(csv);String csvHash=DemandImportHashes.sha256(csv);
   if(evidence==null||evidence.context()==null)return failed("TARGET_CONTEXT_UNVERIFIED");
   RegistrationContext c=evidence.context();
   if(!evidence.patientMasterVerified())errors.add(issue("PATIENT_MASTER_UNVERIFIED","evidence",null));
   if(!Objects.equals(m.manifestId(),evidence.manifestId())||!Objects.equals(m.revision(),evidence.revision())||!Objects.equals(m.supersedesRevision(),evidence.supersedesRevision()))errors.add(issue("MANIFEST_REVISION_CONFLICT","manifest",null));
   if(!csvHash.equalsIgnoreCase(m.dataSha256())||evidence.dataSha256()==null||!csvHash.equalsIgnoreCase(evidence.dataSha256()))errors.add(issue("DATA_HASH_MISMATCH","dataSha256",null));
   if(!Objects.equals(m.sourceDocumentRef(),evidence.sourceDocumentRef()))errors.add(issue("SOURCE_DOCUMENT_UNVERIFIED","sourceDocumentRef",null));
   if(!Objects.equals(m.sessionId(),c.sessionId())||!Objects.equals(m.rulesetId(),c.rulesetId())||!Objects.equals(m.versionCode(),c.versionCode())||!Objects.equals(m.rulesetRowVersion(),c.rulesetRowVersion())||!id(c.sessionId())||!id(c.rulesetId())||!text(c.versionCode(),64)||!revision(c.rulesetRowVersion())||c.patientIdCharset()==null)errors.add(issue("DEFINITION_VERSION_MISMATCH","context",null));
   RegistrationPolicy p=c.policy();
   if(p==null||!Objects.equals(m.policyRef(),p.reference())||p.firstLast()!=RegistrationPolicy.FirstLast.EXPLICIT_REQUIREMENTS_ONLY||p.allowedVariants()==null||p.variantDecisionRequiredExamCodes()==null)errors.add(issue("POLICY_UNCONFIRMED","policyRef",null));
   Map<String,RegistrationContext.ExamDefinition> defs=definitions(c,errors);
   if(!errors.isEmpty())return new Report(Optional.empty(),errors,warnings);
   List<Row> rows=parse(source);
   if(rows.isEmpty()||!rows.get(0).fields().equals(List.of(HEADER.split(","))))return failed("INVALID_IMPORT_SCHEMA");
   if(rows.size()==1)return failed("EMPTY_REQUIREMENTS");
   if(rows.size()-1>10000)return failed("IMPORT_LIMIT_EXCEEDED");
   var groups=new LinkedHashMap<String,List<VisitRegistrationRequest.ExamRequirement>>();var locations=new HashMap<String,List<Location>>();
   var compoundKeys=new HashSet<List<String>>();
   for(Row row:rows.subList(1,rows.size())){
    if(row.fields().size()!=8){errors.add(issue("INVALID_IMPORT_SCHEMA","csv",row));continue;}
    var f=row.fields();String patient=f.get(0);
    if(!compoundKeys.add(List.of(patient,f.get(1),f.get(2),f.get(3))))errors.add(issue("DUPLICATE_DEMAND_ROW","csv",row));
    if(!patient(patient,c.patientIdCharset()))errors.add(issue("INVALID_PATIENT_ID","patientId",row));
    if(!evidence.patientIds().contains(patient))errors.add(issue("UNKNOWN_PATIENT","patientId",row));
    if(!"1".equals(f.get(1)))errors.add(issue("INVALID_VISIT_OCCURRENCE","visitOccurrenceNo",row));
    if(!Set.of("true","false").contains(f.get(5)))errors.add(issue("INVALID_REQUIREMENT","required",row));
    var demand=new VisitRegistrationRequest.ExamRequirement(f.get(2),f.get(3),f.get(4),Set.of("true","false").contains(f.get(5))?Boolean.valueOf(f.get(5)):null,empty(f.get(6)),empty(f.get(7)));
    var individual=new ArrayList<RegistrationIssue>();requirements(List.of(demand),"requirements",individual);for(var i:individual)errors.add(issue(i.code().name(),"requirements",row));
    if(!defs.containsKey(demand.examCode()))errors.add(issue("UNKNOWN_EXAM","examCode",row));
    else {Set<String> allowed=p.allowedVariants().get(demand.examCode());if(allowed==null||allowed.isEmpty()||allowed.stream().anyMatch(v->!VARIANTS.contains(v)))errors.add(issue("VARIANT_POLICY_UNCONFIRMED","variantCode",row));else if("UNKNOWN".equals(demand.variantCode())&&p.variantDecisionRequiredExamCodes().contains(demand.examCode()))errors.add(issue("VARIANT_DECISION_REQUIRED","variantCode",row));else if(!allowed.contains(demand.variantCode()))errors.add(issue("VARIANT_NOT_ALLOWED","variantCode",row));}
    groups.computeIfAbsent(patient,k->new ArrayList<>()).add(demand);locations.computeIfAbsent(patient,k->new ArrayList<>()).add(new Location(row.number(),row.start(),row.end(),DemandImportHashes.sha256(row.raw().getBytes(StandardCharsets.UTF_8))));
    if(groups.size()>1000||groups.get(patient).size()>256)return failed("IMPORT_LIMIT_EXCEEDED");
   }
   var entries=new LinkedHashMap<String,Entry>();int number=0;
   for(var group:groups.entrySet()){
    var blockers=new ArrayList<RegistrationIssue>();var advice=new ArrayList<RegistrationIssue>();
    var normalized=requirements(group.getValue(),"requirements",blockers);
    if(blockers.isEmpty())RegistrationRuleValidator.validate(c,normalized,defs,blockers,advice);
    Row first=rows.stream().skip(1).filter(r->r.fields().size()==8&&r.fields().get(0).equals(group.getKey())).findFirst().orElse(null);
    blockers.forEach(i->errors.add(issue(i.code().name(),"requirements",first)));advice.forEach(i->warnings.add(issue(i.code().name(),"rules",first)));
    if(blockers.isEmpty()&&errors.isEmpty()){
     String ref="demand:"+m.manifestId()+"/r"+m.revision()+"/entry-"+String.format(Locale.ROOT,"%04d",++number);
     entries.put(ref,new Entry(ref,group.getKey(),"1",DemandImportHashes.entryHash(m,group.getKey(),"1",group.getValue()),group.getValue(),locations.get(group.getKey())));
    }
   }
   if(!errors.isEmpty())return new Report(Optional.empty(),errors,warnings);
   String metaHash=DemandImportHashes.sha256(metadata),policyHash=DemandImportHashes.policyHash(p);
   Catalog catalog=new Catalog(m,metaHash,csvHash,policyHash,DemandImportHashes.catalogHash(m,metaHash,csvHash,policyHash,entries),entries);
   if(warnings.size()>=1000)warnings.set(999,issue("SOURCE_NOT_APPROVED","source",null));else warnings.add(issue("SOURCE_NOT_APPROVED","source",null));return new Report(Optional.of(catalog),errors,warnings);
  }catch(Invalid e){return failed(e.code);}catch(RuntimeException e){return failed("INVALID_IMPORT_SCHEMA");}
 }
 private static String empty(String s){return s.isEmpty()?null:s;}
 private static boolean patient(String id,Charset charset){if(!text(id,20)||charset==null)return false;try{return charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(id)).remaining()<=20;}catch(CharacterCodingException e){return false;}}
 private static Map<String,RegistrationContext.ExamDefinition> definitions(RegistrationContext c,List<Issue> errors){
  var defs=new LinkedHashMap<String,RegistrationContext.ExamDefinition>();var ids=new HashSet<String>();
  if(c.definitions()==null||c.definitions().isEmpty()||c.definitions().size()>4096){errors.add(issue("DEFINITION_DATA_INVALID","definitions",null));return defs;}
  for(var d:c.definitions())if(d==null||!Objects.equals(d.rulesetId(),c.rulesetId())||!id(d.examDefId())||!text(d.examCode(),64)||!Set.of("EXAM","SERVICE").contains(d.kind())||!Set.of("FIRST","LAST","NORMAL").contains(d.flowRole())||(!"NORMAL".equals(d.flowRole())&&!"SERVICE".equals(d.kind()))||!ids.add(d.examDefId())||defs.putIfAbsent(d.examCode(),d)!=null)errors.add(issue("DEFINITION_DATA_INVALID","definitions",null));return defs;
 }
 private static List<Row> parse(String s)throws Invalid {
  var rows=new ArrayList<Row>();var fields=new ArrayList<String>();var field=new StringBuilder();int start=0,line=1,startLine=1;boolean quoted=false,closed=false,fieldStart=true;
  for(int i=0;i<s.length();i++){
   char ch=s.charAt(i);
   if(quoted){if(ch=='"'){if(i+1<s.length()&&s.charAt(i+1)=='"'){field.append('"');i++;}else{quoted=false;closed=true;}}else{field.append(ch);if(ch=='\n'||(ch=='\r'&&(i+1==s.length()||s.charAt(i+1)!='\n')))line++;}continue;}
   if(ch=='"'){if(!fieldStart||closed)throw new Invalid("CSV_PARSE_ERROR");quoted=true;fieldStart=false;continue;}
   if(ch==','||ch=='\r'||ch=='\n'){
    fields.add(field.toString());field.setLength(0);closed=false;fieldStart=true;
    if(ch!=','){int end=i;if(ch=='\r'&&i+1<s.length()&&s.charAt(i+1)=='\n')i++;rows.add(new Row(List.copyOf(fields),rows.size()+1,startLine,line,s.substring(start,i+1)));fields.clear();line++;startLine=line;start=i+1;if(rows.size()>10001)throw new Invalid("IMPORT_LIMIT_EXCEEDED");}
   }else{if(closed)throw new Invalid("CSV_PARSE_ERROR");field.append(ch);fieldStart=false;}
  }
  if(quoted)throw new Invalid("CSV_PARSE_ERROR");
  if(start<s.length()){fields.add(field.toString());rows.add(new Row(List.copyOf(fields),rows.size()+1,startLine,line,s.substring(start)));}
  return rows;
 }
}



