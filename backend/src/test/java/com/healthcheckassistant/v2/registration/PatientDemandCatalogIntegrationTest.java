package com.healthcheckassistant.v2.registration;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.healthcheckassistant.v2.registration.DemandImportModel.*;

/** End-to-end offline composition; all identities and approval decisions are synthetic test data. */
class PatientDemandCatalogIntegrationTest {
    private static final class SyntheticAccess implements DemandCatalogAccess {
        View view;
        SyntheticAccess(Catalog c) { view=new View(c,Status.VALIDATED,"synthetic-1",null); }
        public Optional<View> current(String id,String revision) {
            return id.equals(view.catalog().manifest().manifestId()) && revision.equals(view.catalog().manifest().revision())
                ? Optional.of(view) : Optional.empty();
        }
        void decision(Status status,String generation) { view=new View(view.catalog(),status,generation,view.catalog().catalogHash()); }
    }
    private static VisitRegistrationRequest request(Entry entry,Evidence evidence) {
        var c=evidence.context();
        return new VisitRegistrationRequest("synthetic-import-plan",entry.patientId(),entry.visitOccurrenceNo(),
            c.rulesetRowVersion(),c.sessionRowVersion(),c.stateRev(),c.scopeGeneration(),
            null,null,null,entry.reference(),entry.requirements());
    }
    @Test void parserCatalogAdapterAndPlannerComposeWithoutGrantingApproval() {
        var csv=DemandImportFixtures.csv();var evidence=DemandImportFixtures.evidence(csv);
        var report=new PatientDemandImporter().dryRun(DemandImportFixtures.metadata(csv),csv,evidence);
        assertTrue(report.errors().isEmpty());
        var catalog=report.catalog().orElseThrow();
        assertTrue(DemandCatalogRevisionGuard.check(catalog,Optional.empty()).allowed());
        var access=new SyntheticAccess(catalog);
        var planner=new CatalogRegistrationPlanner(access,()->evidence);
        var entries=new ArrayList<>(catalog.entries().values());
        assertEquals("SOURCE_NOT_APPROVED",planner.plan(request(entries.get(0),evidence),evidence.context()).sourceBlockers().get(0).code());
        access.decision(DemandCatalogAccess.Status.APPROVED,"synthetic-2");
        var plans=entries.stream().map(e->planner.plan(request(e,evidence),evidence.context()).plan().orElseThrow()).toList();
        assertEquals(2,plans.size());
        assertEquals(Set.of("FIRST","A","LAST"),plans.get(0).requirements().stream().map(RegistrationPlan.PlannedExam::examCode).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of("FIRST","B","LAST"),plans.get(1).requirements().stream().map(RegistrationPlan.PlannedExam::examCode).collect(java.util.stream.Collectors.toSet()));
        assertEquals(3,plans.get(0).requirements().size(),"No automatic 28-exam expansion");
        assertEquals(entries.get(0).contentHash(),plans.get(0).source().contentHash());
    }
    @Test void parsedSourceCannotBeReboundToAnotherPatientOrReusedAfterRevocation() {
        var csv=DemandImportFixtures.csv();var evidence=DemandImportFixtures.evidence(csv);
        var catalog=DemandImportFixtures.run(csv).catalog().orElseThrow();var access=new SyntheticAccess(catalog);
        access.decision(DemandCatalogAccess.Status.APPROVED,"synthetic-2");
        var source=new CatalogDemandSource(access,()->evidence);var planner=new CatalogRegistrationPlanner(source);
        var entries=new ArrayList<>(catalog.entries().values());var first=entries.get(0);var second=entries.get(1);var c=evidence.context();
        assertTrue(source.resolve(new DemandSource.Query(first.reference(),c.sessionId(),c.rulesetId(),c.versionCode(),second.patientId())).isEmpty());
        assertTrue(planner.plan(request(first,evidence),c).plan().isPresent());
        access.decision(DemandCatalogAccess.Status.REVOKED,"synthetic-3");
        assertTrue(source.resolve(new DemandSource.Query(first.reference(),c.sessionId(),c.rulesetId(),c.versionCode(),first.patientId())).isEmpty());
        assertEquals("SOURCE_REVOKED",planner.plan(request(first,evidence),c).sourceBlockers().get(0).code());
    }
    @Test void draftCollectionStillCannotProduceARegistrationPlan() {
        var csv=DemandImportFixtures.csv();var c=DemandImportFixtures.context();
        var draft=new RegistrationContext(c.sessionId(),c.rulesetId(),c.versionCode(),"DRAFT","LIVE","DRAFT",
            c.rulesetRowVersion(),c.sessionRowVersion(),c.stateRev(),c.scopeGeneration(),c.patientIdCharset(),c.definitions(),c.rules(),c.policy());
        var evidence=DemandImportFixtures.evidence(csv,draft);
        var catalog=new PatientDemandImporter().dryRun(DemandImportFixtures.metadata(csv),csv,evidence).catalog().orElseThrow();
        var access=new SyntheticAccess(catalog);access.decision(DemandCatalogAccess.Status.APPROVED,"synthetic-2");
        var result=new CatalogRegistrationPlanner(access,()->evidence).plan(request(catalog.entries().values().iterator().next(),evidence),draft);
        assertTrue(result.plan().isEmpty());assertFalse(result.sourceBlockers().isEmpty());
    }
}