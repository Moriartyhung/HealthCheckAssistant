package com.healthcheckassistant.v2.registration;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;

class DemandCatalogRevisionGuardTest {
    private static Catalog catalog(String revision,String previous,String metadataHash,String sessionId) {
        var original=CatalogAdapterFixtures.catalog();var m=original.manifest();
        var manifest=new Manifest(m.schemaVersion(),m.manifestId(),revision,previous,sessionId,m.rulesetId(),
            m.versionCode(),m.rulesetRowVersion(),m.policyRef(),m.sourceDocumentRef(),m.dataFile(),m.dataSha256());
        var rows=original.entries().values().iterator().next().requirements();
        var reference="demand:"+m.manifestId()+"/r"+revision+"/entry-0001";
        var entry=new Entry(reference,"SYNTHETIC-A","1",DemandImportHashes.entryHash(manifest,"SYNTHETIC-A","1",rows),rows,List.of());
        var entries=Map.of(reference,entry);
        return new Catalog(manifest,metadataHash,original.csvRawHash(),original.policyHash(),
            DemandImportHashes.catalogHash(manifest,metadataHash,original.csvRawHash(),original.policyHash(),entries),entries);
    }
    private static Catalog catalog(String revision,String previous) {
        return catalog(revision,previous,"b".repeat(64),RegistrationFixtures.SID);
    }
    @Test void initialRevisionNeedsExplicitlyKnownEmptyHistory() {
        assertEquals(DemandCatalogRevisionGuard.Change.INITIAL,DemandCatalogRevisionGuard.check(catalog("1",null),Optional.empty()).change());
        assertFalse(DemandCatalogRevisionGuard.check(catalog("1",null),null).allowed());
        assertFalse(DemandCatalogRevisionGuard.check(catalog("2","1"),Optional.empty()).allowed());
    }
    @Test void exactReplayIsANoOpAndDoesNotApproveAnything() {
        var value=catalog("1",null);
        var result=DemandCatalogRevisionGuard.check(value,Optional.of(value));
        assertEquals(DemandCatalogRevisionGuard.Change.REPLAY,result.change());
        assertTrue(result.allowed());
    }
    @Test void sameRevisionWithDifferentRawMetadataIsConflict() {
        var changed=catalog("1",null,"c".repeat(64),RegistrationFixtures.SID);
        assertEquals("MANIFEST_REVISION_CONFLICT",DemandCatalogRevisionGuard.check(changed,Optional.of(catalog("1",null))).code());
    }
    @Test void replacementMustNameCurrentRevision() {
        assertEquals(DemandCatalogRevisionGuard.Change.NEXT_REVISION,DemandCatalogRevisionGuard.check(catalog("2","1"),Optional.of(catalog("1",null))).change());
        assertFalse(DemandCatalogRevisionGuard.check(catalog("2",null),Optional.of(catalog("1",null))).allowed());
        assertFalse(DemandCatalogRevisionGuard.check(catalog("3","2"),Optional.of(catalog("1",null))).allowed());
        assertFalse(DemandCatalogRevisionGuard.check(catalog("1",null),Optional.of(catalog("2","1"))).allowed());
    }
    @Test void sameManifestCannotMoveBetweenSessionScopes() {
        var changed=catalog("2","1","b".repeat(64),"123");
        assertEquals("MANIFEST_SCOPE_CONFLICT",DemandCatalogRevisionGuard.check(changed,Optional.of(catalog("1",null))).code());
    }
    @Test void invalidOrTamperedCatalogCannotPassVersionGuard() {
        var c=catalog("1",null);
        var tampered=new Catalog(c.manifest(),c.metadataRawHash(),c.csvRawHash(),c.policyHash(),"0".repeat(64),c.entries());
        assertEquals("INVALID_CATALOG",DemandCatalogRevisionGuard.check(tampered,Optional.empty()).code());
        assertFalse(DemandCatalogRevisionGuard.check(null,Optional.empty()).allowed());
        assertFalse(DemandCatalogRevisionGuard.check(c,Optional.of(tampered)).allowed());
    }
    @Test void entryDigestTamperingIsRejectedEvenWithNewOuterDigest() {
        var c=catalog("1",null);var e=c.entries().values().iterator().next();
        var forged=new Entry(e.reference(),e.patientId(),e.visitOccurrenceNo(),"0".repeat(64),e.requirements(),e.locations());
        var entries=Map.of(forged.reference(),forged);
        var changed=new Catalog(c.manifest(),c.metadataRawHash(),c.csvRawHash(),c.policyHash(),
            DemandImportHashes.catalogHash(c.manifest(),c.metadataRawHash(),c.csvRawHash(),c.policyHash(),entries),entries);
        assertFalse(DemandCatalogRevisionGuard.check(changed,Optional.empty()).allowed());
    }
}