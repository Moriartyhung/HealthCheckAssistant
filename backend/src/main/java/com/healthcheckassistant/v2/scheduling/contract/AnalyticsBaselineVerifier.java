package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/** Validates a synthetic dispatch proposal using the same hard constraints as CP-SAT results. */
public final class AnalyticsBaselineVerifier {
    private static final List<String> CANDIDATE_FIELDS = List.of(
            "runId", "taskId", "visitId", "offeringId", "checkpointId", "locationId");

    private AnalyticsBaselineVerifier() {}

    public static SchedulerIndependentResultValidator.Verdict validate(JsonNode input, JsonNode proposal) {
        try {
            var checked = new StrictSchedulerJsonReader().readInput(SchedulerContractHashes.canonical(input));
            require("COMPLETE".equals(proposal.path("status").asText()), "BASELINE_INCOMPLETE");
            require(proposal.path("inputHash").asText().equals(checked.inputHash()), "RESULT_BINDING_MISMATCH");
            require(proposal.path("assignments").isArray() && proposal.path("omissions").isArray()
                    && proposal.path("unassignedTaskIds").isArray() && proposal.path("unassignedTaskIds").isEmpty(),
                    "INVALID_BASELINE");
            var payload = checked.payload();
            var candidates = SchedulerCandidateValidator.index(payload.get("candidates"), "candidateId");
            long horizon = payload.at("/time/horizonSec").longValue();
            for (var row : proposal.get("assignments")) {
                var candidate = candidates.get(row.path("candidateId").asText());
                require(candidate != null && row.path("candidateId").isTextual()
                        && CANDIDATE_FIELDS.stream().allMatch(key -> row.path(key).equals(candidate.get(key))),
                        "RESULT_BINDING_MISMATCH");
                require(validSecond(row.path("startSec"), horizon) && validSecond(row.path("endSec"), horizon)
                        && row.path("orderNo").isTextual(), "INVALID_BASELINE");
            }
            for (var row : proposal.get("omissions")) {
                require(row.path("taskId").isTextual() && row.path("reason").isTextual(), "INVALID_BASELINE");
            }
            SchedulerIndependentResultValidator.verifyAssignments(payload, proposal);
            return new SchedulerIndependentResultValidator.Verdict(true, null);
        } catch (SchedulerContractException invalid) {
            return new SchedulerIndependentResultValidator.Verdict(false, invalid.code());
        }
    }

    private static boolean validSecond(JsonNode value, long horizon) {
        return value.isIntegralNumber() && value.canConvertToLong()
                && value.longValue() >= 0 && value.longValue() <= horizon;
    }

    private static void require(boolean condition, String code) {
        if (!condition) throw new SchedulerContractException("CHECK_FAILED", code, "$");
    }
}
