package com.healthcheckassistant.v2.registration;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.healthcheckassistant.v2.registration.CatalogAdapterFixtures.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;

class CatalogDemandSourceTest {
    static DemandSource.Query query() { var c=RegistrationFixtures.context();return new DemandSource.Query(REF,c.sessionId(),c.rulesetId(),c.versionCode(),"SYNTHETIC-A"); }
    @Test void approvedCatalogSuppliesIndependentRequirements() {
        var r=new Registry();var result=new CatalogDemandSource(r,CatalogAdapterFixtures::evidence).resolve(query()).orElseThrow();
        assertTrue(result.confirmed());assertEquals(RegistrationFixtures.selected(),result.requirements());assertTrue(r.reads>=2);
    }
    @Test void defaultAndUnavailableDeny() {
        assertTrue(new CatalogDemandSource().resolve(query()).isEmpty());
        assertTrue(new CatalogDemandSource((a,b)->{throw new IllegalStateException("private");},CatalogAdapterFixtures::evidence).resolve(query()).isEmpty());
        assertTrue(new CatalogDemandSource(new Registry(),()->{throw new IllegalStateException("private");}).resolve(query()).isEmpty());
    }
    @Test void unapprovedRevokedSupersededAndMissingNeverUseLastGood() {
        var r=new Registry();var source=new CatalogDemandSource(r,CatalogAdapterFixtures::evidence);
        assertTrue(source.resolve(query()).isPresent());
        for(var state:DemandCatalogAccess.Status.values()) if(state!=DemandCatalogAccess.Status.APPROVED) {
            r.status(state);assertTrue(source.resolve(query()).isEmpty(),state.name());
        }
        r.value=null;assertTrue(source.resolve(query()).isEmpty());
    }
    @Test void revocationDuringFreshEvidenceReadDeny() {
        var registry=new Registry();var reads=new int[1];
        var source=new CatalogDemandSource(registry,()->{if(++reads[0]==2)registry.status(DemandCatalogAccess.Status.REVOKED);return evidence();});
        assertTrue(source.resolve(query()).isEmpty());
    }
    @Test void exactQueryAndReferenceBindings() {
        var source=new CatalogDemandSource(new Registry(),CatalogAdapterFixtures::evidence);var q=query();
        for(var bad:List.of(new DemandSource.Query(REF,q.sessionId(),q.rulesetId(),q.versionCode(),"OTHER"),
            new DemandSource.Query(REF,"3",q.rulesetId(),q.versionCode(),q.patientId()),
            new DemandSource.Query(REF,q.sessionId(),"3",q.versionCode(),q.patientId()),
            new DemandSource.Query(REF,q.sessionId(),q.rulesetId(),"other",q.patientId()))) assertTrue(source.resolve(bad).isEmpty());
        for(var ref:List.of("demand:synthetic-catalog/r01/entry-0001","demand:synthetic-catalog/r2/entry-0001",REF+" ","demand:synthetic-catalog/r1/entry-1001"))
            assertTrue(source.resolve(new DemandSource.Query(ref,q.sessionId(),q.rulesetId(),q.versionCode(),q.patientId())).isEmpty());
    }
    @Test void hashesAreRecomputedRatherThanTrusted() {
        var r=new Registry();var c=r.value.catalog();var e=c.entries().get(REF);
        var altered=new Entry(REF,e.patientId(),"1",e.contentHash(),List.of(RegistrationFixtures.exam("B")),e.locations());
        var entries=Map.of(REF,altered);
        // Even a recomputed catalog pin cannot bless a stale entry hash.
        var corrupt=catalog(c.manifest(),entries);
        r.value=new DemandCatalogAccess.View(corrupt,DemandCatalogAccess.Status.APPROVED,"gen",corrupt.catalogHash());
        assertTrue(new CatalogDemandSource(r,CatalogAdapterFixtures::evidence).resolve(query()).isEmpty());
        r.value=new DemandCatalogAccess.View(c,DemandCatalogAccess.Status.APPROVED,"gen","0".repeat(64));
        assertTrue(new CatalogDemandSource(r,CatalogAdapterFixtures::evidence).resolve(query()).isEmpty());
    }
    @Test void unrelatedCorruptedEntryBlocksWholeCatalog() {
        var original=catalog();var m=original.manifest();var otherRef="demand:synthetic-catalog/r1/entry-0002";
        var other=new Entry(otherRef,"SYNTHETIC-B","1",DemandImportHashes.entryHash(m,"SYNTHETIC-B","1",RegistrationFixtures.selected()),RegistrationFixtures.selected(),List.of());
        var entries=new LinkedHashMap<>(original.entries());entries.put(otherRef,other);
        var trusted=catalog(m,entries);var registry=new Registry();registry.value=new DemandCatalogAccess.View(trusted,DemandCatalogAccess.Status.APPROVED,"gen",trusted.catalogHash());
        var evidence=evidence();var both=new Evidence(evidence.context(),Set.of("SYNTHETIC-A","SYNTHETIC-B"),true,evidence.manifestId(),evidence.revision(),null,evidence.dataSha256(),evidence.sourceDocumentRef());
        assertTrue(new CatalogDemandSource(registry,()->both).resolve(query()).isPresent());
        entries.put(otherRef,new Entry(otherRef,other.patientId(),"1",other.contentHash(),List.of(RegistrationFixtures.exam("B")),List.of()));
        var corrupt=catalog(m,entries);registry.value=new DemandCatalogAccess.View(corrupt,DemandCatalogAccess.Status.APPROVED,"gen",corrupt.catalogHash());
        assertTrue(new CatalogDemandSource(registry,()->both).resolve(query()).isEmpty());
    }
    @Test void everyEntryRequiresUniqueVerifiedPatientWithinCharsetByteLimit() {
        var original=catalog();var m=original.manifest();var otherRef="demand:synthetic-catalog/r1/entry-0002";
        for(var patient:List.of("UNKNOWN","SYNTHETIC-A","A".repeat(21),"\u4e2d".repeat(8))) {
            var entry=new Entry(otherRef,patient,"1",DemandImportHashes.entryHash(m,patient,"1",RegistrationFixtures.selected()),RegistrationFixtures.selected(),List.of());
            var entries=new LinkedHashMap<>(original.entries());entries.put(otherRef,entry);var c=catalog(m,entries);
            var registry=new Registry();registry.value=new DemandCatalogAccess.View(c,DemandCatalogAccess.Status.APPROVED,"gen",c.catalogHash());
            var e=evidence();var patients=new HashSet<>(e.patientIds());if(!"UNKNOWN".equals(patient))patients.add(patient);
            var ev=new Evidence(e.context(),patients,true,e.manifestId(),e.revision(),null,e.dataSha256(),e.sourceDocumentRef());
            assertTrue(new CatalogDemandSource(registry,()->ev).resolve(query()).isEmpty());
        }
        var context=RegistrationFixtures.context();
        var ascii=new RegistrationContext(context.sessionId(),context.rulesetId(),context.versionCode(),context.rulesetStatus(),context.sessionMode(),context.sessionStatus(),context.rulesetRowVersion(),context.sessionRowVersion(),context.stateRev(),context.scopeGeneration(),java.nio.charset.StandardCharsets.US_ASCII,context.definitions(),context.rules(),context.policy());
        var patient="\u4e2d";var entry=new Entry(otherRef,patient,"1",DemandImportHashes.entryHash(m,patient,"1",RegistrationFixtures.selected()),RegistrationFixtures.selected(),List.of());
        var entries=new LinkedHashMap<>(original.entries());entries.put(otherRef,entry);var c=catalog(m,entries);
        var registry=new Registry();registry.value=new DemandCatalogAccess.View(c,DemandCatalogAccess.Status.APPROVED,"gen",c.catalogHash());
        var e=evidence(ascii);var ev=new Evidence(ascii,Set.of("SYNTHETIC-A",patient),true,e.manifestId(),e.revision(),null,e.dataSha256(),e.sourceDocumentRef());
        assertTrue(new CatalogDemandSource(registry,()->ev).resolve(query()).isEmpty());
    }
    @Test void freshEvidenceAndGenerationChangesDeny() {
        var r=new Registry();var ev=new Evidence[]{evidence()};var source=new CatalogDemandSource(r,()->ev[0]);
        assertTrue(source.resolve(query()).isPresent());
        var e=evidence();ev[0]=new Evidence(e.context(),Set.of(),true,e.manifestId(),e.revision(),e.supersedesRevision(),e.dataSha256(),e.sourceDocumentRef());
        assertTrue(source.resolve(query()).isEmpty());ev[0]=e;
        r.onRead=n->{if(n%2==0)r.status(DemandCatalogAccess.Status.REVOKED);};r.reads=0;
        assertTrue(source.resolve(query()).isEmpty());
    }
    @Test void evidenceRevisionRawHashSourceAndMasterAreAllBound() {
        var e=evidence();var r=new Registry();
        for(var bad:List.of(
            new Evidence(e.context(),e.patientIds(),false,e.manifestId(),e.revision(),null,e.dataSha256(),e.sourceDocumentRef()),
            new Evidence(e.context(),e.patientIds(),true,"other",e.revision(),null,e.dataSha256(),e.sourceDocumentRef()),
            new Evidence(e.context(),e.patientIds(),true,e.manifestId(),"2",null,e.dataSha256(),e.sourceDocumentRef()),
            new Evidence(e.context(),e.patientIds(),true,e.manifestId(),e.revision(),"1",e.dataSha256(),e.sourceDocumentRef()),
            new Evidence(e.context(),e.patientIds(),true,e.manifestId(),e.revision(),null,"0".repeat(64),e.sourceDocumentRef()),
            new Evidence(e.context(),e.patientIds(),true,e.manifestId(),e.revision(),null,e.dataSha256(),"other")))
            assertTrue(new CatalogDemandSource(r,()->bad).resolve(query()).isEmpty());
    }
    @Test void changedRowVersionAndUnapprovedContextDeny() {
        var c=RegistrationFixtures.context();
        var stale=new RegistrationContext(c.sessionId(),c.rulesetId(),c.versionCode(),c.rulesetStatus(),c.sessionMode(),c.sessionStatus(),"8",c.sessionRowVersion(),c.stateRev(),c.scopeGeneration(),c.patientIdCharset(),c.definitions(),c.rules(),c.policy());
        assertTrue(new CatalogDemandSource(new Registry(),()->evidence(stale)).resolve(query()).isEmpty());
        assertTrue(new CatalogDemandSource(new Registry(),()->evidence(RegistrationFixtures.context("DRAFT",c.policy(),c.definitions(),c.rules()))).resolve(query()).isEmpty());
    }
    @Test void malformedManifestEvenWithFreshCanonicalPinDeny() {
        var good=manifest();
        for(var bad:List.of(
            new Manifest(2,good.manifestId(),good.revision(),null,good.sessionId(),good.rulesetId(),good.versionCode(),good.rulesetRowVersion(),good.policyRef(),good.sourceDocumentRef(),good.dataFile(),good.dataSha256()),
            new Manifest(1,good.manifestId(),good.revision(),null,good.sessionId(),good.rulesetId(),good.versionCode(),good.rulesetRowVersion(),good.policyRef(),good.sourceDocumentRef(),"../demands.csv",good.dataSha256()))) {
            var rows=RegistrationFixtures.selected();var entry=new Entry(REF,"SYNTHETIC-A","1",DemandImportHashes.entryHash(bad,"SYNTHETIC-A","1",rows),rows,List.of());
            var c=catalog(bad,Map.of(REF,entry));var r=new Registry();r.value=new DemandCatalogAccess.View(c,DemandCatalogAccess.Status.APPROVED,"gen",c.catalogHash());
            assertTrue(new CatalogDemandSource(r,CatalogAdapterFixtures::evidence).resolve(query()).isEmpty());
        }
    }
    @Test void changedPolicyWithSameReferenceDeny() {
        var p=RegistrationFixtures.policy();var changed=new RegistrationPolicy(p.reference(),p.firstLast(),p.allowedVariants(),p.variantDecisionRequiredExamCodes(),Set.of("NEW"));
        var context=RegistrationFixtures.context("OPEN",changed,RegistrationFixtures.definitions(),RegistrationFixtures.rules());
        assertTrue(new CatalogDemandSource(new Registry(),()->evidence(context)).resolve(query()).isEmpty());
    }
}




