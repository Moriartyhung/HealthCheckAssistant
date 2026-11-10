package com.healthcheckassistant.v2.registration;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.healthcheckassistant.v2.registration.CatalogAdapterFixtures.*;

class CatalogRegistrationPlannerTest {
    @Test void plansApprovedSourceAndDefaultStillDeny() {
        assertTrue(new CatalogRegistrationPlanner(new Registry(),CatalogAdapterFixtures::evidence).plan(request(),RegistrationFixtures.context()).plan().isPresent());
        assertTrue(new CatalogRegistrationPlanner().plan(request(),RegistrationFixtures.context()).plan().isEmpty());
        assertTrue(new RegistrationPlanner().plan(request(),RegistrationFixtures.context()).plan().isEmpty());
    }
    @Test void unsupportedVisitMetadataAndOccurrenceAreExplicit() {
        var planner=new CatalogRegistrationPlanner(new Registry(),CatalogAdapterFixtures::evidence);
        assertEquals("VISIT_OCCURRENCE_UNSUPPORTED",planner.plan(request("2",null,null,null,RegistrationFixtures.selected()),RegistrationFixtures.context()).sourceBlockers().get(0).code());
        for(var r:List.of(request("1","2026-01-01T00:00:00Z",null,null,RegistrationFixtures.selected()),request("1",null,"2026-01-01T00:00:00Z",null,RegistrationFixtures.selected()),request("1",null,null,"WALK",RegistrationFixtures.selected())))
            assertEquals("VISIT_METADATA_UNSUPPORTED",planner.plan(r,RegistrationFixtures.context()).sourceBlockers().get(0).code());
    }
    @Test void requestCannotReplaceCatalogDemands() {
        var result=new CatalogRegistrationPlanner(new Registry(),CatalogAdapterFixtures::evidence).plan(request("1",null,null,null,List.of(RegistrationFixtures.exam("FIRST"),RegistrationFixtures.exam("B"),RegistrationFixtures.exam("LAST"))),RegistrationFixtures.context());
        assertTrue(result.plan().isEmpty());assertFalse(result.blockers().isEmpty());
    }
    @Test void revokeDuringPlanningDiscardsPlanAndNoLastGoodFallback() {
        var registry=new Registry();var planner=new CatalogRegistrationPlanner(registry,CatalogAdapterFixtures::evidence);
        assertTrue(planner.plan(request(),RegistrationFixtures.context()).plan().isPresent());
        registry.reads=0;registry.onRead=n->{if(n==5)registry.status(DemandCatalogAccess.Status.REVOKED);};
        var result=planner.plan(request(),RegistrationFixtures.context());
        assertTrue(result.plan().isEmpty());assertFalse(result.sourceBlockers().isEmpty());
    }
    @Test void immutableResultAndRedactedIssues() {
        var registry=new Registry();registry.status(DemandCatalogAccess.Status.REVOKED);
        var result=new CatalogRegistrationPlanner(registry,CatalogAdapterFixtures::evidence).plan(request(),RegistrationFixtures.context());
        assertEquals("SOURCE_REVOKED",result.sourceBlockers().get(0).code());
        assertThrows(UnsupportedOperationException.class,()->result.sourceBlockers().clear());
        assertFalse(result.toString().contains("SYNTHETIC-A"));
    }
}
