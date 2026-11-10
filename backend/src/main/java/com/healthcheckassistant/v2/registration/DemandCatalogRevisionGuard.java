package com.healthcheckassistant.v2.registration;

import java.math.BigInteger;
import java.util.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;
import static com.healthcheckassistant.v2.registration.RegistrationInputValidator.*;

/** Pure revision comparison. A successful check neither publishes nor approves a catalog. */
public final class DemandCatalogRevisionGuard {
    private DemandCatalogRevisionGuard() {}
    public enum Change { INITIAL, REPLAY, NEXT_REVISION, REJECTED }
    public record Outcome(Change change,String code) {
        public boolean allowed() { return change != Change.REJECTED; }
    }
    private static Outcome reject(String code) { return new Outcome(Change.REJECTED,code); }

    /** Empty means a trusted registry explicitly has no prior revision; null means history is unknown. */
    public static Outcome check(Catalog candidate,Optional<Catalog> current) {
        if(!intact(candidate)) return reject("INVALID_CATALOG");
        if(current==null) return reject("REVISION_STATE_UNVERIFIED");
        var m=candidate.manifest();
        if(current.isEmpty())
            return "1".equals(m.revision()) && m.supersedesRevision()==null
                ? new Outcome(Change.INITIAL,null) : reject("REVISION_CHAIN_INVALID");
        var previous=current.get();
        if(!intact(previous)) return reject("REVISION_STATE_UNVERIFIED");
        var p=previous.manifest();
        if(!Objects.equals(m.manifestId(),p.manifestId()) || !Objects.equals(m.sessionId(),p.sessionId())
                || !Objects.equals(m.rulesetId(),p.rulesetId()) || !Objects.equals(m.versionCode(),p.versionCode()))
            return reject("MANIFEST_SCOPE_CONFLICT");
        if(m.revision().equals(p.revision()))
            return candidate.catalogHash().equalsIgnoreCase(previous.catalogHash())
                ? new Outcome(Change.REPLAY,null) : reject("MANIFEST_REVISION_CONFLICT");
        if(new BigInteger(m.revision()).compareTo(new BigInteger(p.revision()))<=0
                || !Objects.equals(m.supersedesRevision(),p.revision()))
            return reject("REVISION_CHAIN_INVALID");
        return new Outcome(Change.NEXT_REVISION,null);
    }

    private static boolean digest(String value) { return value!=null && value.matches("[a-fA-F0-9]{64}"); }
    private static boolean intact(Catalog c) {
        try {
            if(c==null || c.manifest()==null || c.entries().isEmpty() || c.entries().size()>1000
                    || !digest(c.metadataRawHash()) || !digest(c.csvRawHash())
                    || !digest(c.policyHash()) || !digest(c.catalogHash())) return false;
            var m=c.manifest();
            if(m.schemaVersion()!=1 || m.manifestId()==null || !m.manifestId().matches("[A-Za-z0-9_-]{1,64}")
                    || !id(m.revision()) || !id(m.sessionId()) || !id(m.rulesetId())
                    || !text(m.versionCode(),64) || !revision(m.rulesetRowVersion())
                    || !text(m.policyRef(),1000) || !text(m.sourceDocumentRef(),1000)
                    || !"demands.csv".equals(m.dataFile()) || !digest(m.dataSha256())
                    || !c.csvRawHash().equalsIgnoreCase(m.dataSha256())) return false;
            if("1".equals(m.revision())!=(m.supersedesRevision()==null)) return false;
            if(m.supersedesRevision()!=null && (!id(m.supersedesRevision())
                    || new BigInteger(m.supersedesRevision()).compareTo(new BigInteger(m.revision()))>=0)) return false;
            int count=0;
            var patients=new HashSet<String>();
            for(var pair:c.entries().entrySet()) {
                var e=pair.getValue();
                String prefix="demand:"+m.manifestId()+"/r"+m.revision()+"/entry-";
                if(e==null || !Objects.equals(pair.getKey(),e.reference()) || !e.reference().startsWith(prefix)
                        || e.reference().length()!=prefix.length()+4 || !e.reference().substring(prefix.length()).matches("[0-9]{4}")
                        || !text(e.patientId(),20) || !patients.add(e.patientId()) || !"1".equals(e.visitOccurrenceNo())
                        || !digest(e.contentHash())) return false;
                int number=Integer.parseInt(e.reference().substring(prefix.length()));
                if(number<1 || number>1000) return false;
                var issues=new ArrayList<RegistrationIssue>();
                requirements(e.requirements(),"requirements",issues);
                if(!issues.isEmpty() || (count+=e.requirements().size())>10000) return false;
                if(!e.contentHash().equalsIgnoreCase(DemandImportHashes.entryHash(m,e.patientId(),e.visitOccurrenceNo(),e.requirements())))
                    return false;
            }
            return c.catalogHash().equalsIgnoreCase(DemandImportHashes.catalogHash(m,c.metadataRawHash(),c.csvRawHash(),c.policyHash(),c.entries()));
        } catch(RuntimeException ex) { return false; }
    }
}