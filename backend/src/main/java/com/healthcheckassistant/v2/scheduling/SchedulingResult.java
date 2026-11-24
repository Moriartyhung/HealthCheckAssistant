package com.healthcheckassistant.v2.scheduling;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * V2.1 design-only output vocabulary, not deployed tables, a solver adapter, or a publish API.
 * No result binding/feasibility validator is implemented here. Never publish from these DTOs.
 * Objective values remain nullable; UNKNOWN does not imply timeout. No retry policy is implied.
 */
public record SchedulingResult(String contractVersion,String correlationId,String snapshotId,String inputHash,
        PlanRun run,List<Candidate> candidates,List<TaskAssignment> assignments,SafeFailure failure) {
    public SchedulingResult {candidates=SchedulingInput.freeze(candidates);assignments=SchedulingInput.freeze(assignments);}
    @Override public String toString(){return "SchedulingResult[redacted draft]";}
    public enum SolveStatus { NOT_RUN, OPTIMAL, FEASIBLE, INFEASIBLE, MODEL_INVALID, UNKNOWN }
    public enum PublishStatus { DRAFT, PUBLISHED, SUPERSEDED, REJECTED }
    public enum FailureCode { DATA_INCOMPLETE, INVALID_INPUT, UNSUPPORTED_CONTRACT, STALE_SNAPSHOT,
        SOLVER_TIMEOUT, SOLVER_FAILED, RESULT_REJECTED }
    /** Code-only error projection; no exception messages, personal identifiers, or retry defaults. */
    public record SafeFailure(FailureCode code,String correlationId) {
        @Override public String toString(){return "SafeFailure[redacted]";}
    }
    /** Policy references are unresolved opaque proposals; no objective or travel algorithm provided. */
    public record PlanRun(String runId,String sessionId,String rulesetId,String calRev,String parentRunId,
            OffsetDateTime epochAt,Long horizonSec,Long tickSec,String inputSchemaVersion,String inputHash,
            String solverVersion,String baseStateRev,String baseRevisionHash,SolveStatus solveStatus,
            PublishStatus publishStatus,String objectivePolicyRef,String travelPolicyRef,
            BigDecimal objectiveValue,BigDecimal bestBound) {
        @Override public String toString(){return "PlanRun[redacted draft]";}
    }
    public record Candidate(String candidateId,String runId,String taskId,String visitId,String sessionId,
            String rulesetId,String examDefId,String offeringId,String windowNo,Long earliestSec,Long latestEndSec,
            Long durationSec,Long demand,Boolean allowed,String exclusionReason) {
        @Override public String toString(){return "Candidate[redacted draft]";}
    }
    /** checkpointId is an explicit proposal reference, derived/verified by no code in this subset. */
    public record TaskAssignment(String planTaskId,String runId,String taskId,String visitId,String candidateId,
            String checkpointId,String orderNo,Long startSec,Long endSec,String lockKind) {
        @Override public String toString(){return "TaskAssignment[redacted draft]";}
    }
}
