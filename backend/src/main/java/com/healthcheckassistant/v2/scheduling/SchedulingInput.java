package com.healthcheckassistant.v2.scheduling;

import java.time.OffsetDateTime;
import java.util.*;

/** Schema-grounded, offline DRAFT subset, not an HTTP contract or a feasibility claim.
 * IDs/revisions are decimal strings; unknown values stay null. Proposal refs are opaque,
 * nullable design placeholders, not approved policies. No patient alias mapping is generated.
 * Absolute TS(6) values retain their offset and precision; solver offsets use [start,end).
 */
public record SchedulingInput(String contractVersion, String correlationId, String snapshotId,
        String inputHash, OffsetDateTime capturedAt, Long tickSec, Session session, Ruleset ruleset,
        Calendar calendar, ProposalReferences proposals, List<Visit> visits, List<Task> tasks,
        List<Exam> exams, List<Station> stations, List<Location> locations, List<Offering> offerings,
        List<CapacityWindow> capacityWindows, List<OfferWindow> offerWindows,
        List<TravelRecord> travelRecords, List<Rule> rules) {
    public SchedulingInput {
        visits=freeze(visits);tasks=freeze(tasks);exams=freeze(exams);stations=freeze(stations);
        locations=freeze(locations);offerings=freeze(offerings);capacityWindows=freeze(capacityWindows);
        offerWindows=freeze(offerWindows);travelRecords=freeze(travelRecords);rules=freeze(rules);
    }
    static <T> List<T> freeze(List<T> list) { return list==null?null:Collections.unmodifiableList(new ArrayList<>(list)); }
    @Override public String toString(){return "SchedulingInput[redacted draft]";}
    public record Session(String sessionId,String rulesetId,String mode,String status,OffsetDateTime startsAt,
            OffsetDateTime endsAt,String timezoneRegion,String rowVersion,String stateRev,String activeCalRev) { @Override public String toString(){return "Session[redacted]";} }
    public record Ruleset(String rulesetId,String versionCode,String status,String sourceRef,String sourceHash,String rowVersion) {
        @Override public String toString(){return "Ruleset[redacted]";}
    }
    public record Calendar(String sessionId,String rulesetId,String calRev,String status,String contentHash,String sourceRef,String rowVersion) { @Override public String toString(){return "Calendar[redacted]";} }
    public record ProposalReferences(String subjectAliasPolicyRef,String schedulingPolicyRef,String objectivePolicyRef,String travelPolicyRef) {
        @Override public String toString(){return "ProposalReferences[redacted]";}
    }
    /** Proposed privacy-safe subjectRef; establishing its mapping is outside this draft. */
    public record Visit(String visitId,String sessionId,String rulesetId,String subjectRef,String occurrenceNo,
            String flowMode,String status,String mobilityProfile,String rowVersion,OffsetDateTime releaseAt,
            OffsetDateTime dueAt,String initialLocationId,DemandSourceEvidence demandSource) {
        @Override public String toString(){return "Visit[redacted]";}
    }
    /** References correspond to F4C provenance; these values alone never attest approval/freshness. */
    public record DemandSourceEvidence(String reference,String revision,String contentHash,String catalogHash,
            String generation,String approvalStatus,String policyRef,String policyHash) {
        @Override public String toString(){return "DemandSourceEvidence[redacted]";}
    }
    public record Task(String taskId,String visitId,String sessionId,String rulesetId,String examDefId,
            String occurrenceNo,String variantCode,Boolean required,String status,OffsetDateTime earliestStartAt,
            OffsetDateTime latestEndAt,OffsetDateTime completedAt,String sourceKind,String rowVersion) { @Override public String toString(){return "Task[redacted]";} }
    public record Exam(String examDefId,String rulesetId,String examCode,String kind,String flowRole,String fastingMode,Long minFastSec) { @Override public String toString(){return "Exam[redacted]";} }
    public record Station(String checkpointId,String rulesetId,String locationId,String sourceRef) { @Override public String toString(){return "Station[redacted]";} }
    public record Location(String locationId,String rulesetId) { @Override public String toString(){return "Location[redacted]";} }
    public record Offering(String offeringId,String rulesetId,String examDefId,String checkpointId,
            Long sourceMinutes,Long durationSec,Long resourceDemand,Long sourceLine,String sourceRef) { @Override public String toString(){return "Offering[redacted]";} }
    public record CapacityWindow(String cpWindowId,String sessionId,String rulesetId,String calRev,String checkpointId,
            OffsetDateTime opensAt,OffsetDateTime closesAt,Long capacity,String sourceRef) { @Override public String toString(){return "CapacityWindow[redacted]";} }
    /** Empty list inherits checkpoint calendar; null list means unevaluated. SOFT rules are separate. */
    public record OfferWindow(String offerWindowId,String sessionId,String rulesetId,String calRev,String offeringId,
            String windowKind,OffsetDateTime opensAt,OffsetDateTime closesAt,String sourceRef) { @Override public String toString(){return "OfferWindow[redacted]";} }
    public record TravelRecord(String travelId,String rulesetId,String recordKind,String fromLocationId,
            String toLocationId,String mobilityProfile,Long minSec,Long maxSec,String sourceRef,Long selectedSec,String selectionPolicyRef) { @Override public String toString(){return "TravelRecord[redacted]";} }
    public record Rule(String ruleId,String rulesetId,String ruleType,String fromExamId,String toExamId,
            String appliesVariant,String fromAnchor,String toAnchor,Long minLagSec,Long maxLagSec,
            String localTime,String strength,Long penalty,String sourceRef) { @Override public String toString(){return "Rule[redacted]";} }
}
