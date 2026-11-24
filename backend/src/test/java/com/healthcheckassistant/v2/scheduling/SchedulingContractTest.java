package com.healthcheckassistant.v2.scheduling;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SchedulingContractTest {
    private static final String H = "a".repeat(64);
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final SchedulingInputValidator validator = new SchedulingInputValidator();
    private ObjectNode fixture() throws Exception {
        return (ObjectNode) mapper.readTree("""
          {"contractVersion":"draft1","correlationId":"synthetic","snapshotId":"snapshot-1","inputHash":"HASH","capturedAt":"2026-11-10T07:00:00+08:00","tickSec":1,
           "session":{"sessionId":"9007199254740993","rulesetId":"2","mode":"LIVE","status":"DRAFT","startsAt":"2026-11-10T08:00:00.123456+08:00","endsAt":"2026-11-10T09:00:00.123456+08:00","timezoneRegion":"Asia/Taipei","rowVersion":"0","stateRev":"0","activeCalRev":"1"},
           "ruleset":{"rulesetId":"2","versionCode":"synthetic-v1","status":"APPROVED","sourceRef":"synthetic-source","sourceHash":"HASH","rowVersion":"0"},
           "calendar":{"sessionId":"9007199254740993","rulesetId":"2","calRev":"1","status":"PUBLISHED","contentHash":"HASH","sourceRef":"synthetic-calendar","rowVersion":"0"},
           "proposals":{"subjectAliasPolicyRef":"synthetic-alias","schedulingPolicyRef":"synthetic-policy","objectivePolicyRef":"synthetic-objective","travelPolicyRef":"synthetic-travel"},
           "visits":[{"visitId":"3","sessionId":"9007199254740993","rulesetId":"2","subjectRef":"synthetic-alias-1","occurrenceNo":"1","flowMode":"ADVANCED","status":"PLANNED","mobilityProfile":"WALK","rowVersion":"0","initialLocationId":"10","demandSource":{"reference":"synthetic-demand","revision":"1","contentHash":"HASH","catalogHash":"HASH","generation":"1","approvalStatus":"APPROVED","policyRef":"synthetic-demand-policy","policyHash":"HASH"}}],
           "tasks":[{"taskId":"4","visitId":"3","sessionId":"9007199254740993","rulesetId":"2","examDefId":"5","occurrenceNo":"1","variantCode":"GENERAL","required":true,"status":"PENDING","sourceKind":"LIVE","rowVersion":"0"}],
           "exams":[{"examDefId":"5","rulesetId":"2","examCode":"SYN","kind":"EXAM","flowRole":"NORMAL","fastingMode":"UNKNOWN"}],
           "stations":[{"checkpointId":"6","rulesetId":"2","locationId":"11","sourceRef":"synthetic-station"}],
           "locations":[{"locationId":"10","rulesetId":"2"},{"locationId":"11","rulesetId":"2"}],
           "offerings":[{"offeringId":"7","rulesetId":"2","examDefId":"5","checkpointId":"6","durationSec":60,"resourceDemand":1,"sourceRef":"synthetic-offering"}],
           "capacityWindows":[{"cpWindowId":"8","sessionId":"9007199254740993","rulesetId":"2","calRev":"1","checkpointId":"6","opensAt":"2026-11-10T08:00:00.123456+08:00","closesAt":"2026-11-10T09:00:00.123456+08:00","capacity":1,"sourceRef":"synthetic-capacity"}],
           "offerWindows":[],"travelRecords":[{"travelId":"9","rulesetId":"2","recordKind":"EDGE","fromLocationId":"10","toLocationId":"11","mobilityProfile":"WALK","minSec":0,"maxSec":0,"sourceRef":"synthetic-travel","selectedSec":0,"selectionPolicyRef":"synthetic-travel"}],"rules":[]}
          """.replace("HASH", H));
    }
    private SchedulingInput input(ObjectNode tree) throws Exception { return mapper.treeToValue(tree, SchedulingInput.class); }
    private SchedulingInput input() throws Exception { return input(fixture()); }
    private SchedulingValidationEvidence evidence() throws Exception { return evidence("synthetic", H, true); }
    private SchedulingValidationEvidence evidence(String correlation, String hash, boolean coverage) throws Exception {
        return new SyntheticEvidence(correlation, "snapshot-1", hash, coverage,
                List.of(new SchedulingValidationEvidence.EdgeKey("10", "11", "WALK")),
                List.of(new SchedulingValidationEvidence.TravelSelection("9", "synthetic-travel", 0L)), input());
    }
    private SchedulingValidationEvidence evidence(SchedulingInput snapshot) {
        return new SyntheticEvidence(snapshot.correlationId(),snapshot.snapshotId(),snapshot.inputHash(),true,
            List.of(new SchedulingValidationEvidence.EdgeKey("10","11","WALK")),
            List.of(new SchedulingValidationEvidence.TravelSelection("9","synthetic-travel",0L)),snapshot);
    }
    private record SyntheticEvidence(String correlationId, String snapshotId, String inputHash,
            boolean capacityCoverageComplete, List<SchedulingValidationEvidence.EdgeKey> requiredEdges,
            List<SchedulingValidationEvidence.TravelSelection> travelSelections,SchedulingInput verifiedSnapshot) implements SchedulingValidationEvidence {
        public boolean scopeAndSourcesApproved(){ return true; }
        public boolean schedulingPolicyConfirmed(){ return true; }
        public boolean objectivePolicyConfirmed(){ return true; }
        public boolean actualAndManualLocksComplete(){ return true; }
        public boolean initialLocationsAndObservationsComplete(){ return true; }
    }
    private void issue(ObjectNode tree, String code) throws Exception {
        assertTrue(validator.validate(input(tree), evidence(input(tree))).issues().stream().anyMatch(i -> i.code().equals(code)), code);
    }
    @Test void syntheticCompleteDraftCanPassStructureButDefaultHasNoTrustedEvidence() throws Exception {
        assertEquals(SchedulingValidationResult.Status.STRUCTURALLY_VALID_DRAFT, validator.validate(input(), evidence()).status());
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE, validator.validate(input()).status());
    }
    @Test void rejectsStaleOrMismatchedTrustedEvidence() throws Exception {
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE, validator.validate(input(), evidence("wrong", H, true)).status());
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE, validator.validate(input(), evidence("synthetic", "b".repeat(64), true)).status());
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE, validator.validate(input(), evidence("synthetic", H, false)).status());
    }
    @Test void unknownFactsNeverBecomeDefaults() throws Exception {
        for (String field : List.of("durationSec", "resourceDemand")) {
            ObjectNode t=fixture(); ((ObjectNode)t.withArray("offerings").get(0)).putNull(field); issue(t,"MISSING_FACT");
        }
        ObjectNode t=fixture(); ((ObjectNode)t.withArray("capacityWindows").get(0)).putNull("capacity"); issue(t,"MISSING_FACT");
        t=fixture(); ((ObjectNode)t.withArray("stations").get(0)).putNull("locationId"); issue(t,"MISSING_FACT");
        t=fixture(); ((ObjectNode)t.get("session")).putNull("endsAt"); issue(t,"MISSING_FACT");
        t=fixture(); ((ObjectNode)t.withArray("tasks").get(0)).putNull("required"); issue(t,"MISSING_FACT");
    }
    @Test void approvalAndProposalsAreNeverInferred() throws Exception {
        ObjectNode t=fixture(); ((ObjectNode)t.get("ruleset")).put("status","DRAFT"); issue(t,"NOT_APPROVED");
        for(String status: List.of("PENDING","REVOKED")) {
            t=fixture(); ((ObjectNode)t.withArray("visits").get(0).get("demandSource")).put("approvalStatus",status); issue(t,"NOT_APPROVED");
        }
        t=fixture(); ((ObjectNode)t.get("proposals")).putNull("schedulingPolicyRef"); issue(t,"POLICY_UNCONFIRMED");
        t=fixture(); t.put("contractVersion","v999"); issue(t,"UNSUPPORTED_CONTRACT");
    }
    @Test void requiredEdgesAreDirectedProfileSpecificAndNeverSatisfiedByHints() throws Exception {
        for(String field:List.of("recordKind","fromLocationId","mobilityProfile")) {
            ObjectNode t=fixture(); ((ObjectNode)t.withArray("travelRecords").get(0)).put(field, switch(field){case "recordKind"->"HINT";case "fromLocationId"->"11";default->"OTHER";}); issue(t,"REQUIRED_EDGE_MISSING");
        }
        ObjectNode t=fixture(); ((ObjectNode)t.withArray("travelRecords").get(0)).putNull("minSec"); issue(t,"MISSING_FACT");
        assertEquals(0L,input().travelRecords().get(0).minSec());
    }
    @Test void emptyOverridesInheritAndUnusedOfferingsNeedNoInventedDuration() throws Exception {
        ObjectNode t=fixture(); ObjectNode e=((ObjectNode)t.withArray("exams").get(0)).deepCopy();e.put("examDefId","20");t.withArray("exams").add(e);
        ObjectNode o=((ObjectNode)t.withArray("offerings").get(0)).deepCopy();o.put("offeringId","21");o.put("examDefId","20");o.putNull("durationSec");o.putNull("resourceDemand");t.withArray("offerings").add(o);
        assertEquals(SchedulingValidationResult.Status.STRUCTURALLY_VALID_DRAFT,validator.validate(input(t),evidence(input(t))).status());
        t.putNull("offerWindows");issue(t,"MISSING_FACT");
    }
    @Test void softPreferencesRemainSoftAndUnknownWeightsAreNotZero() throws Exception {
        ObjectNode t=fixture();t.withArray("rules").add(mapper.readTree("{\"ruleId\":\"22\",\"rulesetId\":\"2\",\"ruleType\":\"LOCAL_END_PREF\",\"toExamId\":\"5\",\"appliesVariant\":\"ANY\",\"localTime\":\"09:00\",\"strength\":\"SOFT\",\"penalty\":null,\"sourceRef\":\"synthetic\"}"));
        issue(t,"WEIGHT_UNCONFIRMED");assertEquals("SOFT",input(t).rules().get(0).strength());assertTrue(input(t).offerWindows().isEmpty());
        ((ObjectNode)t.withArray("rules").get(0)).put("penalty",2);assertEquals(SchedulingValidationResult.Status.STRUCTURALLY_VALID_DRAFT,validator.validate(input(t),evidence(input(t))).status());
        ((ObjectNode)t.withArray("rules").get(0)).put("strength","HARD");issue(t,"INVALID_RULE_PENALTY");
    }
    @Test void invalidDomainsAndDuplicateOrCrossParentReferencesAreReported() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.withArray("offerings").get(0)).put("durationSec",0);issue(t,"INVALID_POSITIVE");
        t=fixture();((ObjectNode)t.withArray("tasks").get(0)).put("sessionId","12");issue(t,"REFERENCE_MISMATCH");
        t=fixture();t.withArray("tasks").add(t.withArray("tasks").get(0).deepCopy());issue(t,"DUPLICATE_ID");
        t=fixture();((ObjectNode)t.withArray("tasks").get(0)).put("taskId","04");t.withArray("tasks").add(t.withArray("tasks").get(0).deepCopy());((ObjectNode)t.withArray("tasks").get(1)).put("taskId","4");issue(t,"DUPLICATE_ID");
    }
    @Test void relativeSecondAlignmentPreservesFractionalEpochAndNeverRounds() throws Exception {
        assertEquals(123456000,input().session().startsAt().getNano());
        ObjectNode t=fixture();((ObjectNode)t.get("session")).put("endsAt","2026-11-10T09:00:00.123457+08:00");issue(t,"UNALIGNED_TIME");
        t=fixture();((ObjectNode)t.get("session")).put("startsAt","2026-11-10T08:00:00.123456789+08:00");issue(t,"UNSUPPORTED_TIME_PRECISION");
    }
    @Test void wireTravelSelectionMustBeExplicitBoundedAndMatchTrustedEvidence() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.withArray("travelRecords").get(0)).putNull("selectedSec");issue(t,"TRAVEL_SELECTION_UNCONFIRMED");
        t=fixture();((ObjectNode)t.withArray("travelRecords").get(0)).put("selectedSec",1);issue(t,"INVALID_TRAVEL_SELECTION");
        t=fixture();((ObjectNode)t.withArray("travelRecords").get(0)).put("selectionPolicyRef","different");issue(t,"TRAVEL_POLICY_MISMATCH");
        t=fixture();((ObjectNode)t.withArray("travelRecords").get(0)).putNull("selectionPolicyRef");issue(t,"TRAVEL_SELECTION_UNCONFIRMED");
    }
    @Test void leadingZeroIdsAreDeniedWithoutAcceptingCoercion() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.withArray("tasks").get(0)).put("taskId","04");issue(t,"INVALID_NUMERIC_ID");
    }
    @Test void untrustedEvidenceCannotSupplyNullCoverageOrThrowToEscapeValidation() throws Exception {
        var missing=new SyntheticEvidence("synthetic","snapshot-1",H,true,null,null,input());
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE,validator.validate(input(),missing).status());
        var noSelections=new SyntheticEvidence("synthetic","snapshot-1",H,true,List.of(new SchedulingValidationEvidence.EdgeKey("10","11","WALK")),null,input());
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE,validator.validate(input(),noSelections).status());
        SchedulingValidationEvidence throwing=new SchedulingValidationEvidence(){
            public String correlationId(){throw new IllegalStateException("sensitive");}
            public String snapshotId(){return null;}public String inputHash(){return null;}
            public boolean scopeAndSourcesApproved(){return false;}public boolean schedulingPolicyConfirmed(){return false;}
            public boolean objectivePolicyConfirmed(){return false;}public boolean capacityCoverageComplete(){return false;}
            public boolean actualAndManualLocksComplete(){return false;}public boolean initialLocationsAndObservationsComplete(){return false;}
            public List<EdgeKey> requiredEdges(){return null;}public List<TravelSelection> travelSelections(){return null;}
        };
        var report=assertDoesNotThrow(()->validator.validate(input(),throwing));
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE,report.status());
        assertFalse(report.toString().contains("sensitive"));
    }

    @Test void equalVisitAndTaskBoundsAreSchemaValidButCalendarAndSessionAreStrict() throws Exception {
        ObjectNode t=fixture();ObjectNode v=(ObjectNode)t.withArray("visits").get(0);
        v.put("releaseAt","2026-11-10T08:00:00.123456+08:00");v.put("dueAt","2026-11-10T08:00:00.123456+08:00");
        ObjectNode task=(ObjectNode)t.withArray("tasks").get(0);task.put("earliestStartAt","2026-11-10T08:00:00.123456+08:00");task.put("latestEndAt","2026-11-10T08:00:00.123456+08:00");
        assertEquals(SchedulingValidationResult.Status.STRUCTURALLY_VALID_DRAFT,validator.validate(input(t),evidence(input(t))).status());
        t=fixture();((ObjectNode)t.withArray("capacityWindows").get(0)).put("closesAt","2026-11-10T08:00:00.123456+08:00");issue(t,"INVALID_INTERVAL");
        t=fixture();((ObjectNode)t.get("session")).put("endsAt","2026-11-10T08:00:00.123456+08:00");issue(t,"INVALID_INTERVAL");
    }
    @Test void occurrenceAndDemandRevisionUseTheirSchemaNumericDomains() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.withArray("tasks").get(0)).put("occurrenceNo","10000000000");issue(t,"INVALID_NUMERIC_ID");
        t=fixture();((ObjectNode)t.withArray("visits").get(0)).put("occurrenceNo","10000000000");issue(t,"INVALID_NUMERIC_ID");
        t=fixture();((ObjectNode)t.withArray("visits").get(0).get("demandSource")).put("revision","text-revision");issue(t,"INVALID_NUMERIC_ID");
    }
    @Test void fastingMetadataFollowsSchemaWithoutInventingClinicalReadiness() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.withArray("exams").get(0)).put("fastingMode","REQUIRED");issue(t,"MISSING_FACT");
        ((ObjectNode)t.withArray("exams").get(0)).put("minFastSec",0);
        assertEquals(SchedulingValidationResult.Status.STRUCTURALLY_VALID_DRAFT,validator.validate(input(t),evidence(input(t))).status());
        ((ObjectNode)t.withArray("exams").get(0)).put("fastingMode","UNKNOWN");issue(t,"INVALID_FASTING_METADATA");
    }
    @Test void duplicateNaturalTaskIdentityIsNotASecondOccurrence() throws Exception {
        ObjectNode t=fixture();ObjectNode task=((ObjectNode)t.withArray("tasks").get(0)).deepCopy();task.put("taskId","15");t.withArray("tasks").add(task);
        issue(t,"DUPLICATE_TASK_IDENTITY");
    }
    @Test void sourceMinutesRequireExactDurationEvenForUnusedOffering() throws Exception {
        ObjectNode t=fixture();ObjectNode e=((ObjectNode)t.withArray("exams").get(0)).deepCopy();e.put("examDefId","20");t.withArray("exams").add(e);
        ObjectNode o=((ObjectNode)t.withArray("offerings").get(0)).deepCopy();o.put("offeringId","21");o.put("examDefId","20");o.put("sourceMinutes",1);o.putNull("durationSec");o.putNull("resourceDemand");t.withArray("offerings").add(o);issue(t,"MISSING_FACT");
    }
    @Test void trustedTravelSelectionMustMatchWireEvenWhenBothValuesAreWithinBounds() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.withArray("travelRecords").get(0)).put("maxSec",5);((ObjectNode)t.withArray("travelRecords").get(0)).put("selectedSec",1);
        issue(t,"TRAVEL_SELECTION_MISMATCH");
    }


    @Test void blankOrControlBearingProposalRefsNeverBecomeApprovedByEvidence() throws Exception {
        for(String bad:List.of("", "   ", "opaque\nref","x".repeat(1001))){
            ObjectNode t=fixture();((ObjectNode)t.get("proposals")).put("schedulingPolicyRef",bad);issue(t,"POLICY_UNCONFIRMED");
        }
    }
    @Test void nullRowsHaveBoundedRedactedDiagnosticsAndLargeInputsFailClosed() throws Exception {
        ObjectNode t=fixture();t.withArray("tasks").removeAll();for(int i=0;i<1000;i++)t.withArray("tasks").addNull();
        var report=validator.validate(input(t),evidence(input(t)));assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE,report.status());
        assertTrue(report.issues().size()<=128);assertFalse(report.toString().contains("synthetic-alias"));
        for(int i=0;i<20000;i++)t.withArray("tasks").addNull();issue(t,"RESOURCE_LIMIT_EXCEEDED");
    }
    @Test void constructorDefensivelyCopiesCallerOwnedCollections() throws Exception {
        SchedulingInput x=input();List<SchedulingInput.Task> mutable=new ArrayList<>(x.tasks());
        SchedulingInput copy=new SchedulingInput(x.contractVersion(),x.correlationId(),x.snapshotId(),x.inputHash(),x.capturedAt(),
            x.tickSec(),x.session(),x.ruleset(),x.calendar(),x.proposals(),x.visits(),mutable,x.exams(),x.stations(),x.locations(),
            x.offerings(),x.capacityWindows(),x.offerWindows(),x.travelRecords(),x.rules());
        mutable.clear();assertEquals(1,copy.tasks().size());assertThrows(UnsupportedOperationException.class,()->copy.tasks().clear());
    }
    @Test void designOnlyOutputKeepsUnknownOutcomeSeparateFromFailureAndNullableObjectives() throws Exception {
        SchedulingResult result=mapper.readValue("{\"contractVersion\":\"draft1\",\"run\":{\"solveStatus\":\"UNKNOWN\",\"objectiveValue\":null,\"bestBound\":null},\"candidates\":[],\"assignments\":null,\"failure\":null}",SchedulingResult.class);
        assertEquals(SchedulingResult.SolveStatus.UNKNOWN,result.run().solveStatus());assertNull(result.failure());
        assertNull(result.run().objectiveValue());assertNull(result.run().bestBound());assertNull(result.assignments());
        assertThrows(UnsupportedOperationException.class,()->result.candidates().clear());
    }

    @Test void verifiedEvidenceBindsActualPayloadNotMerelyClaimedHashAndIds() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.withArray("offerings").get(0)).put("durationSec",120);
        var report=validator.validate(input(t),evidence());
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE,report.status());
        assertTrue(report.issues().stream().anyMatch(i->i.code().equals("EVIDENCE_SNAPSHOT_MISMATCH")));
        var missing=new SyntheticEvidence("synthetic","snapshot-1",H,true,List.of(),List.of(),null);
        assertEquals(SchedulingValidationResult.Status.DATA_INCOMPLETE,validator.validate(input(),missing).status());
    }
    @Test void calendarRowVersionIsARequiredNonnegativeRevision() throws Exception {
        ObjectNode t=fixture();((ObjectNode)t.get("calendar")).putNull("rowVersion");issue(t,"MISSING_FACT");
        ((ObjectNode)t.get("calendar")).put("rowVersion","-1");issue(t,"INVALID_NUMERIC_ID");
    }

    @Test void unusedTravelRecordsStillRejectMalformedExplicitSelections() throws Exception {
        for(String kind:List.of("EDGE","HINT"))for(long invalid:List.of(-1L,1L,10000000000L)){
            ObjectNode t=fixture();ObjectNode travel=(ObjectNode)t.withArray("travelRecords").get(0);
            travel.put("recordKind",kind);travel.put("selectedSec",invalid);
            if(invalid==10000000000L)travel.put("maxSec",9999999999L);
            SchedulingInput snapshot=input(t);
            var bound=new SyntheticEvidence(snapshot.correlationId(),snapshot.snapshotId(),snapshot.inputHash(),
                    true,List.of(),List.of(),snapshot);
            var report=validator.validate(snapshot,bound);
            assertEquals(SchedulingValidationResult.Status.INVALID_INPUT,report.status());
            assertTrue(report.issues().stream().anyMatch(i->i.code().equals("INVALID_TRAVEL_SELECTION")));
        }
        ObjectNode t=fixture();((ObjectNode)t.withArray("travelRecords").get(0)).putNull("selectedSec");
        SchedulingInput snapshot=input(t);
        var bound=new SyntheticEvidence(snapshot.correlationId(),snapshot.snapshotId(),snapshot.inputHash(),true,List.of(),List.of(),snapshot);
        assertEquals(SchedulingValidationResult.Status.STRUCTURALLY_VALID_DRAFT,validator.validate(snapshot,bound).status());
    }

    @Test void nullableCollectionsArePreservedImmutableAndDiagnosticsRedactContent() throws Exception {
        SchedulingInput in=input();assertEquals("9007199254740993",in.session().sessionId());
        assertThrows(UnsupportedOperationException.class,()->in.tasks().clear());
        ObjectNode t=fixture();t.putNull("tasks");assertNull(input(t).tasks());issue(t,"MISSING_FACT");
        t=fixture();t.withArray("tasks").addNull();issue(t,"MISSING_FACT");
        assertFalse(in.toString().contains("synthetic-alias-1"));assertFalse(in.visits().get(0).toString().contains("synthetic-alias-1"));
        assertDoesNotThrow(()->validator.validate(null));
    }
}
