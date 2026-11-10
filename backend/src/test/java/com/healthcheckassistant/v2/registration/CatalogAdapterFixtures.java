package com.healthcheckassistant.v2.registration;

import java.util.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;

/** Synthetic approval registry only; never used by production composition. */
final class CatalogAdapterFixtures {
    static final String REF="demand:synthetic-catalog/r1/entry-0001";
    static final String RAW="a".repeat(64), META="b".repeat(64);
    static Manifest manifest() {
        var c=RegistrationFixtures.context();
        return new Manifest(1,"synthetic-catalog","1",null,c.sessionId(),c.rulesetId(),c.versionCode(),
            c.rulesetRowVersion(),c.policy().reference(),"synthetic:source","demands.csv",RAW);
    }
    static Evidence evidence() { return evidence(RegistrationFixtures.context()); }
    static Evidence evidence(RegistrationContext c) {
        return new Evidence(c,Set.of("SYNTHETIC-A"),true,"synthetic-catalog","1",null,RAW,"synthetic:source");
    }
    static Catalog catalog() {
        var m=manifest();var rows=RegistrationFixtures.selected();
        var e=new Entry(REF,"SYNTHETIC-A","1",DemandImportHashes.entryHash(m,"SYNTHETIC-A","1",rows),rows,List.of());
        return catalog(m,Map.of(REF,e));
    }
    static Catalog catalog(Manifest m,Map<String,Entry> entries) {
        var policy=DemandImportHashes.policyHash(RegistrationFixtures.policy());
        return new Catalog(m,META,RAW,policy,DemandImportHashes.catalogHash(m,META,RAW,policy,entries),entries);
    }
    static VisitRegistrationRequest request() { return request("1",null,null,null,RegistrationFixtures.selected()); }
    static VisitRegistrationRequest request(String occurrence,String release,String due,String mobility,List<VisitRegistrationRequest.ExamRequirement> rows) {
        return new VisitRegistrationRequest("catalog-test","SYNTHETIC-A",occurrence,"7","9","11","2",release,due,mobility,REF,rows);
    }
    static final class Registry implements DemandCatalogAccess {
        View value=new View(catalog(),Status.APPROVED,"generation-1",catalog().catalogHash());
        int reads;
        java.util.function.IntConsumer onRead=n->{};
        public Optional<View> current(String id,String revision) {
            onRead.accept(++reads);
            return Optional.ofNullable(value);
        }
        void status(Status status) { value=new View(value.catalog(),status,"generation-"+reads,value.approvedCatalogHash()); }
    }
}
