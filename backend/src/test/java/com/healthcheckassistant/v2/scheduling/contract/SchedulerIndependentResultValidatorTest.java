package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SchedulerIndependentResultValidatorTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final SchedulerIndependentResultValidator validator = new SchedulerIndependentResultValidator();
    private ObjectNode input;
    private ObjectNode result;

    @BeforeEach
    void loadFixture() throws Exception {
        input = (ObjectNode) mapper.readTree(Files.readAllBytes(SharedFixtureContractTest.ROOT.resolve("F01/normal.json")));
        result = (ObjectNode) mapper.readTree(Files.readAllBytes(SharedFixtureContractTest.ROOT.resolve("F01/result-feasible.json")));
    }

    @Test void acceptsHandwrittenF01WithoutChangingIt() throws Exception {
        byte[] before = mapper.writeValueAsBytes(result);
        assertTrue(validator.validate(mapper.writeValueAsBytes(input), before).accepted());
        assertArrayEquals(mapper.writeValueAsBytes(result), before);
        assertEquals("FEASIBLE", result.get("resultStatus").asText());
        assertEquals("NOT_PUBLISHED", result.get("publishStatus").asText());
    }

    @Test void overlapDespitePythonPass() throws Exception {
        move(1, 100, 205);
        reject("VISIT_OVERLAP");
    }

    @Test void duplicateAssignment() throws Exception {
        array(result, "/assignments").add(assignment(0).deepCopy());
        reject("DUPLICATE_ID");
    }

    @Test void missingAssignment() throws Exception {
        array(result, "/assignments").remove(0);
        reject("ASSIGNMENT_COVERAGE");
    }

    @Test void wrongCandidate() throws Exception {
        assignment(0).put("candidateId", "103");
        reject("RESULT_BINDING_MISMATCH");
    }

    @Test void shortDuration() throws Exception {
        move(0, 0, 104);
        reject("ASSIGNMENT_WINDOW");
    }

    @Test void exceedsEffectiveWindowAndHorizon() throws Exception {
        move(1, 3500, 3605);
        reject("ASSIGNMENT_WINDOW");
    }

    @Test void initialTravel() throws Exception {
        candidate(0, "101");
        reject("INITIAL_TRAVEL_INSUFFICIENT");
    }

    @Test void adjacentTravel() throws Exception {
        move(1, 149, 254);
        reject("ADJACENT_TRAVEL_INSUFFICIENT");
    }

    @Test void reverseTravelUses75InsteadOf45() throws Exception {
        candidate(0, "101");
        candidate(1, "102");
        move(0, 45, 150);
        move(1, 210, 315);
        reject("ADJACENT_TRAVEL_INSUFFICIENT");
        move(1, 225, 330);
        objective(330);
        assertTrue(verdict().accepted());
    }

    @Test void capacityAcrossVisits() throws Exception {
        separateVisits();
        reject("STATION_CAPACITY_EXCEEDED");
    }

    @Test void capacityChangesInsideAssignment() throws Exception {
        separateVisits();
        var windows = array(input, "/payload/capacityWindows");
        var first = (ObjectNode) windows.get(0);
        var later = first.deepCopy().put("cpWindowId", "62").put("startSec", 100);
        first.put("capacity", 2).put("endSec", 100);
        windows.add(later);
        array(input, "/payload/effectiveOfferWindows/0/sourceWindowRefs").add("62");
        reject("STATION_CAPACITY_EXCEEDED");
        move(1, 105, 210);
        objective(210);
        assertTrue(verdict().accepted());
    }

    @Test void minPrecedence() throws Exception {
        obj(input, "/payload/constraints/0").put("minLagSec", 56);
        reject("HARD_PRECEDENCE");
    }

    @Test void maxPrecedence() throws Exception {
        obj(input, "/payload/constraints/0").put("maxLagSec", 54);
        reject("HARD_PRECEDENCE");
    }

    @Test void firstRoleRequiresExpandedPrecedence() throws Exception {
        obj(input, "/payload/exams/0").put("flowRole", "FIRST");
        array(input, "/payload/constraints").removeAll();
        reject("FIRST_LAST_UNEXPANDED");
    }

    @Test void snapshotMismatch() throws Exception {
        result.put("snapshotHash", "0".repeat(64));
        rejectWithoutRebinding("RESULT_BINDING_MISMATCH");
    }

    @Test void revisionMismatch() throws Exception {
        obj(result, "/run").put("baseRevisionHash", "0".repeat(64));
        rejectWithoutRebinding("BASE_REVISION_HASH_MISMATCH");
    }

    @Test void checkerFailed() throws Exception {
        obj(result, "/pythonCheck").put("status", "FAILED");
        reject("PYTHON_CHECK_FAILED");
    }

    @Test void unknownWithAssignments() throws Exception {
        result.put("resultStatus", "UNKNOWN");
        obj(result, "/solver").put("solveStatus", "UNKNOWN");
        reject("RESULT_NOT_ACCEPTED");
    }

    @Test void mismatchedSolverStatus() throws Exception {
        obj(result, "/solver").put("solveStatus", "OPTIMAL");
        reject("RESULT_NOT_ACCEPTED");
    }

    @Test void objectiveComponentTampered() throws Exception {
        obj(result, "/solver/components/1").put("weightedValue", "169");
        reject("OBJECTIVE_MISMATCH");
    }

    @Test void preAcceptedResultRejected() throws Exception {
        obj(result, "/javaValidation").put("status", "PASSED");
        reject("RESULT_NOT_ACCEPTED");
    }

    @Test void missingOmission() throws Exception {
        array(result, "/omissions").removeAll();
        reject("OMISSION_MISMATCH");
    }

    @Test void incompleteCandidateSet() throws Exception {
        array(input, "/payload/candidates").remove(0);
        reject("CANDIDATE_MISSING");
    }

    @Test void hardConstraintReferencesUnselectedTask() throws Exception {
        obj(input, "/payload/constraints/0").put("toTaskId", "42");
        reject("CONSTRAINT_ON_UNSELECTED_TASK");
    }

    @Test void checkedInStillParsesButCannotPassResultAcceptance() throws Exception {
        obj(input, "/payload/visits/0").put("status", "CHECKED_IN");
        reject("UNSUPPORTED_CAPABILITY");
        assertNotNull(new StrictSchedulerJsonReader().readInput(mapper.writeValueAsBytes(input)));
    }

    @Test void fastingWithoutObservationsRejected() throws Exception {
        obj(input, "/payload/exams/0").put("fastingMode", "REQUIRED").put("minFastSec", 60);
        reject("UNSUPPORTED_CAPABILITY");
    }

    @Test void onlyActualNeighborsRequireTravel() throws Exception {
        obj(input, "/payload/tasks/2").put("required", true).put("selectionDecision", "SELECTED");
        for (int i = 0; i < 2; i++) {
            array(input, "/payload/candidates").add(obj(input, "/payload/candidates/" + i).deepCopy()
                    .put("taskId", "42").put("candidateId", Integer.toString(104 + i)));
        }
        for (var edge : input.at("/payload/travelEdges")) {
            if (edge.get("fromLocationId").asText().equals("10") && edge.get("toLocationId").asText().equals("10")) {
                ((ObjectNode) edge).put("selectedSec", 1000).put("minSec", 1000).put("maxSec", 1000);
            }
        }
        move(0, 1000, 1105);
        move(1, 1150, 1255);
        array(result, "/assignments").add(assignment(0).deepCopy()
                .put("taskId", "42").put("candidateId", "104").put("orderNo", "3"));
        move(2, 1330, 1435);
        array(result, "/omissions").removeAll();
        objective(1435, 1255);
        assertTrue(verdict().accepted());
    }

    @Test void extraUnselectedAssignmentRejected() throws Exception {
        assignment(1).put("taskId", "42");
        reject("RESULT_BINDING_MISMATCH");
    }

    @Test void prepublishedResultRejected() throws Exception {
        result.put("publishStatus", "PUBLISHED");
        reject("RESULT_NOT_ACCEPTED");
    }

    private void separateVisits() {
        array(input, "/payload/visits").add(obj(input, "/payload/visits/0").deepCopy()
                .put("visitId", "4").put("subjectRef", "SYN-SUBJECT-2"));
        obj(input, "/payload/tasks/1").put("visitId", "4");
        for (var c : input.at("/payload/candidates")) {
            if (c.get("taskId").asText().equals("41")) ((ObjectNode) c).put("visitId", "4");
        }
        array(input, "/payload/constraints").removeAll();
        candidate(1, "102");
        move(1, 0, 105);
        assignment(1).put("orderNo", "1");
    }

    private void objective(long finish) {
        objective(finish, finish);
    }

    private void objective(long finish, long preferredTaskEnd) {
        long deviation = Math.max(0, preferredTaskEnd - 180);
        obj(result, "/solver").put("objectiveValue", Long.toString(finish + 2 * deviation));
        obj(result, "/solver/components/0").put("value", Long.toString(finish))
                .put("weightedValue", Long.toString(finish));
        obj(result, "/solver/components/1").put("value", Long.toString(deviation))
                .put("weightedValue", Long.toString(2 * deviation));
    }

    private void move(int i, long start, long end) {
        assignment(i).put("startSec", start).put("endSec", end);
    }

    private void candidate(int i, String id) {
        for (var c : input.at("/payload/candidates")) {
            if (c.get("candidateId").asText().equals(id)) {
                for (String key : List.of("candidateId", "visitId", "offeringId", "checkpointId", "locationId")) {
                    assignment(i).set(key, c.get(key));
                }
                return;
            }
        }
        fail("Missing test candidate " + id);
    }

    private void reject(String code) throws Exception {
        var verdict = verdict();
        assertFalse(verdict.accepted());
        assertEquals(code, verdict.code());
    }

    private void rejectWithoutRebinding(String code) throws Exception {
        var verdict = validator.validate(mapper.writeValueAsBytes(input), mapper.writeValueAsBytes(result));
        assertFalse(verdict.accepted());
        assertEquals(code, verdict.code());
    }

    private SchedulerIndependentResultValidator.Verdict verdict() throws Exception {
        input.put("snapshotHash", SchedulerContractHashes.snapshotHash(input.get("payload")));
        input.put("inputHash", SchedulerContractHashes.inputHash(input));
        result.set("snapshotHash", input.get("snapshotHash"));
        result.set("inputHash", input.get("inputHash"));
        return validator.validate(mapper.writeValueAsBytes(input), mapper.writeValueAsBytes(result));
    }

    private ObjectNode assignment(int index) {
        return obj(result, "/assignments/" + index);
    }

    private static ObjectNode obj(JsonNode node, String path) {
        return (ObjectNode) node.at(path);
    }

    private static ArrayNode array(JsonNode node, String path) {
        return (ArrayNode) node.at(path);
    }
}
