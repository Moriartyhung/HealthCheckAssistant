package com.healthcheckassistant.v2.registration;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;
import static com.healthcheckassistant.v2.registration.RegistrationInputValidator.*;

/** Explicit in-process adapter. Approval comes solely from the trusted external port, never file metadata. */
public final class CatalogDemandSource implements DemandSource {
    private static final Pattern REFERENCE=Pattern.compile("demand:([A-Za-z0-9_-]{1,64})/r([1-9][0-9]{0,18})/entry-([0-9]{4})");
    private final DemandCatalogAccess access;
    private final Supplier<Evidence> evidence;
    public CatalogDemandSource() { this(DemandCatalogAccess.unavailable(),()->null); }
    public CatalogDemandSource(DemandCatalogAccess access,Supplier<Evidence> evidence) {
        this.access=Objects.requireNonNull(access);this.evidence=Objects.requireNonNull(evidence);
    }
    @Override public Optional<Snapshot> resolve(Query query) {
        var checked=inspect(query);
        return checked.valid()?Optional.of(checked.snapshot()):Optional.empty();
    }
    /** Exposes the existing inspection result; no additional registry read and no new acceptance path. */
    @Override public Resolution check(Query query) {
        var checked=inspect(query);
        return checked.valid()
            ? new Resolution(checked.snapshot(),null,checked.view().approvedCatalogHash())
            : new Resolution(null,checked.code(),null);
    }
    // Internal stamp contains no externally reusable approval token; a future writer must recheck the trusted port.
    record Check(String code,Snapshot snapshot,DemandCatalogAccess.View view,Evidence evidence) {
        boolean valid() { return code==null; }
        boolean same(Check other) {
            return valid() && other.valid() && Objects.equals(view,other.view) && Objects.equals(evidence,other.evidence);
        }
        @Override public String toString() { return "CatalogCheck[redacted]"; }
    }
    private static Check denied(String code) { return new Check(code,null,null,null); }
    Check inspect(Query q) {
        try {
            if(q==null || q.reference()==null) return denied("INVALID_DEMAND_REFERENCE");
            var matcher=REFERENCE.matcher(q.reference());
            if(!matcher.matches()) return denied("INVALID_DEMAND_REFERENCE");
            int number=Integer.parseInt(matcher.group(3));
            if(number<1 || number>1000) return denied("INVALID_DEMAND_REFERENCE");
            String manifestId=matcher.group(1),revision=matcher.group(2);
            var found=access.current(manifestId,revision);
            if(found==null || found.isEmpty()) return denied("DEMAND_SOURCE_UNAVAILABLE");
            var view=found.get();String state=state(view);
            if(state!=null) return denied(state);
            if(view.generation()==null || !view.generation().matches("[A-Za-z0-9._:-]{1,128}")) return denied("SOURCE_GENERATION_INVALID");
            var c=view.catalog();
            if(c==null || c.manifest()==null) return denied("INVALID_IMPORT_SCHEMA");
            var m=c.manifest();
            if(!validManifest(m) || !manifestId.equals(m.manifestId()) || !revision.equals(m.revision())) return denied("INVALID_IMPORT_SCHEMA");
            var e=evidence.get();
            if(e==null || e.context()==null) return denied("TARGET_CONTEXT_UNVERIFIED");
            var context=e.context();
            if(!validContext(context)) return denied("TARGET_CONTEXT_UNVERIFIED");
            if(!Objects.equals(m.manifestId(),e.manifestId()) || !Objects.equals(m.revision(),e.revision())
                    || !Objects.equals(m.supersedesRevision(),e.supersedesRevision())
                    || !Objects.equals(m.sourceDocumentRef(),e.sourceDocumentRef())) return denied("SOURCE_EVIDENCE_MISMATCH");
            if(!Objects.equals(m.sessionId(),q.sessionId()) || !Objects.equals(m.rulesetId(),q.rulesetId())
                    || !Objects.equals(m.versionCode(),q.versionCode()) || !Objects.equals(m.sessionId(),context.sessionId())
                    || !Objects.equals(m.rulesetId(),context.rulesetId()) || !Objects.equals(m.versionCode(),context.versionCode())
                    || !Objects.equals(m.rulesetRowVersion(),context.rulesetRowVersion())
                    || !Objects.equals(m.policyRef(),context.policy().reference())) return denied("SOURCE_CONTEXT_MISMATCH");
            if(!e.patientMasterVerified()) return denied("PATIENT_MASTER_UNVERIFIED");
            if(!e.patientIds().contains(q.patientId())) return denied("PATIENT_NOT_FOUND");
            if(!hash(c.metadataRawHash()) || !hash(c.csvRawHash()) || !hash(c.policyHash()) || !hash(c.catalogHash())
                    || !hash(view.approvedCatalogHash()) || !hash(e.dataSha256())
                    || !sameHash(c.csvRawHash(),m.dataSha256()) || !sameHash(c.csvRawHash(),e.dataSha256())
                    || !sameHash(c.policyHash(),DemandImportHashes.policyHash(context.policy()))) return denied("HASH_MISMATCH");
            if(c.entries()==null || c.entries().isEmpty() || c.entries().size()>1000) return denied("INVALID_IMPORT_SCHEMA");
            if(!sameHash(c.catalogHash(),DemandImportHashes.catalogHash(m,c.metadataRawHash(),c.csvRawHash(),c.policyHash(),c.entries()))
                    || !sameHash(c.catalogHash(),view.approvedCatalogHash())) return denied("HASH_MISMATCH");
            int rowCount=0;var patients=new HashSet<String>();
            for(var item:c.entries().entrySet()) {
                var row=item.getValue();
                if(row==null || !Objects.equals(item.getKey(),row.reference()) || row.reference()==null)
                    return denied("INVALID_IMPORT_SCHEMA");
                var entryReference=REFERENCE.matcher(row.reference());
                if(!entryReference.matches() || !manifestId.equals(entryReference.group(1)) || !revision.equals(entryReference.group(2))
                        || Integer.parseInt(entryReference.group(3))<1 || Integer.parseInt(entryReference.group(3))>1000
                        || !"1".equals(row.visitOccurrenceNo()) || !patients.add(row.patientId())) return denied("INVALID_IMPORT_SCHEMA");
                if(!text(row.patientId(),20)) return denied("INVALID_PATIENT_ID");
                try {
                    if(context.patientIdCharset().newEncoder().encode(java.nio.CharBuffer.wrap(row.patientId())).remaining()>20)
                        return denied("INVALID_PATIENT_ID");
                } catch(java.nio.charset.CharacterCodingException ex) { return denied("INVALID_PATIENT_ID"); }
                if(!e.patientIds().contains(row.patientId())) return denied("PATIENT_NOT_FOUND");
                var rowIssues=new ArrayList<RegistrationIssue>();
                requirements(row.requirements(),"source.requirements",rowIssues);
                if(!rowIssues.isEmpty()) return denied("INVALID_REQUIREMENT");
                rowCount+=row.requirements().size();if(rowCount>10000) return denied("IMPORT_LIMIT_EXCEEDED");
                if(!hash(row.contentHash()) || !sameHash(row.contentHash(),DemandImportHashes.entryHash(m,row.patientId(),row.visitOccurrenceNo(),row.requirements())))
                    return denied("HASH_MISMATCH");
            }
            var entry=c.entries().get(q.reference());
            if(entry==null) return denied("DEMAND_SOURCE_UNAVAILABLE");
            if(!Objects.equals(q.reference(),entry.reference()) || !Objects.equals(q.patientId(),entry.patientId())
                    || !"1".equals(entry.visitOccurrenceNo())) return denied("DEMAND_SOURCE_MISMATCH");

            var fresh=evidence.get();
            if(!Objects.equals(e,fresh)) return denied("SOURCE_EVIDENCE_CHANGED");
            // Read the protected registry last, after all validation and evidence refreshes.
            var finalView=access.current(manifestId,revision);
            if(finalView==null || finalView.isEmpty()) return denied("DEMAND_SOURCE_UNAVAILABLE");
            state=state(finalView.get());if(state!=null) return denied(state);
            if(!view.equals(finalView.get())) return denied("SOURCE_GENERATION_CHANGED");
            var snapshot=new Snapshot(entry.reference(),m.revision(),entry.contentHash(),m.sessionId(),m.rulesetId(),m.versionCode(),
                m.rulesetRowVersion(),entry.patientId(),true,entry.requirements());
            return new Check(null,snapshot,view,e);
        } catch(RuntimeException ex) { return denied("DEMAND_SOURCE_UNAVAILABLE"); }
    }
    private static String state(DemandCatalogAccess.View view) {
        if(view.status()==DemandCatalogAccess.Status.REVOKED) return "SOURCE_REVOKED";
        if(view.status()==DemandCatalogAccess.Status.SUPERSEDED) return "SOURCE_SUPERSEDED";
        return view.status()==DemandCatalogAccess.Status.APPROVED?null:"SOURCE_NOT_APPROVED";
    }
    private static boolean hash(String s) { return s!=null && s.matches("[0-9a-fA-F]{64}"); }
    private static boolean sameHash(String a,String b) { return a!=null && b!=null && a.equalsIgnoreCase(b); }
    private static boolean validManifest(Manifest m) {
        return m.schemaVersion()==1 && m.manifestId()!=null && m.manifestId().matches("[A-Za-z0-9_-]{1,64}")
            && id(m.revision()) && (m.supersedesRevision()==null || (id(m.supersedesRevision())
                && new BigInteger(m.supersedesRevision()).compareTo(new BigInteger(m.revision()))<0))
            && (("1".equals(m.revision()))==(m.supersedesRevision()==null))
            && id(m.sessionId()) && id(m.rulesetId()) && text(m.versionCode(),64) && revision(m.rulesetRowVersion())
            && text(m.policyRef(),1000) && text(m.sourceDocumentRef(),1000) && "demands.csv".equals(m.dataFile()) && hash(m.dataSha256());
    }
    private static boolean validContext(RegistrationContext c) {
        return id(c.sessionId()) && id(c.rulesetId()) && text(c.versionCode(),64) && revision(c.rulesetRowVersion())
            && revision(c.sessionRowVersion()) && revision(c.stateRev()) && revision(c.scopeGeneration())
            && "APPROVED".equals(c.rulesetStatus()) && "LIVE".equals(c.sessionMode()) && "OPEN".equals(c.sessionStatus())
            && c.patientIdCharset()!=null && c.definitions()!=null && !c.definitions().isEmpty() && c.rules()!=null
            && c.policy()!=null && text(c.policy().reference(),1000);
    }
}


