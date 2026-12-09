package com.healthcheckassistant.v2.scheduling.contract;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
class DynamicReplanIntegrationTest {
    private static final Path DIRECTORY = Path.of("../scheduler-offline").toAbsolutePath().normalize();
    private static final Path PYTHON = Path.of(System.getProperty("scheduler.dynamic.python", "."));
    private static final Duration BUDGET = Duration.ofSeconds(12);
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path scratch;

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({
            "S01,CANDIDATE_READY", "S02,CANDIDATE_READY", "S03,CANDIDATE_READY",
            "S04,CANDIDATE_READY", "S04_FIXED_CONFLICT,FIXED_ASSIGNMENT_CONFLICT",
            "S05,CANDIDATE_READY", "S05_MISSING_LOCATION,DATA_INCOMPLETE",
            "S05_LOCK_CONFLICT,FIXED_ASSIGNMENT_CONFLICT",
            "S06,POLICY_UNRESOLVED", "S07,POLICY_UNRESOLVED", "S07_SKIPPED,POLICY_UNRESOLVED",
            "S08,DATA_INCOMPLETE", "S09,STALE_SNAPSHOT",
            "S10,INFEASIBLE", "S10_NATIVE,INFEASIBLE", "S11,CANDIDATE_READY"
    })
    void replaysPinnedSyntheticRequestThroughJavaAndPython(String scenario, String expected) throws Exception {
        byte[] request = fixture(scenario);
        JsonNode parsed = StrictSchedulerJsonReader.parse(request);
        // The catalog fixture is test-owned. No access, revision or digest is sourced from the subprocess response.
        var result = new DynamicReplanFlow(adapter()).solve(request, () -> evidence(parsed), BUDGET);
        assertEquals(expected, result.outcome());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals("CANDIDATE_READY".equals(expected), !result.assignments().isEmpty());
        if ("CANDIDATE_READY".equals(expected)) assertEquals("PASSED", result.javaValidation());
        if ("S04_FIXED_CONFLICT".equals(scenario)) {
            assertEquals(new DynamicReplanFlow.CapacityConflict("S1", 60, 70), result.capacityConflict());
        }
    }

    @ParameterizedTest(name = "{1}")
    @CsvSource({"S01,completion", "S11,occurrence", "S02,actual", "S03,manual", "S04,capacity",
            "S03,overlap", "S11,precedence", "S01,directed", "S05,release", "S01,cutoff",
            "S01,baseline", "S01,input_binding", "S01,missing_assignment", "S01,unknown_with_rows"})
    void rejectsForgedOptimalResults(String scenario, String mutation) throws Exception {
        byte[] request = fixture(scenario);
        var parsed = StrictSchedulerJsonReader.parse(request);
        byte[] good = adapter().solve(request, BUDGET);
        var reply = (ObjectNode) StrictSchedulerJsonReader.parse(good);
        assertEquals("OPTIMAL", reply.path("solverStatus").textValue());
        var rows = (ArrayNode) reply.path("assignments");
        switch (mutation) {
            case "completion" -> rows.add(rows.get(0).<ObjectNode>deepCopy().put("taskId", "A"));
            case "occurrence" -> task(rows, "B").put("occurrenceNo", 1);
            case "actual" -> task(rows, "A").put("endSec", 69);
            case "manual" -> task(rows, "B").put("startSec", 81).put("endSec", 101);
            case "capacity" -> task(rows, "B").put("offeringId", "O2").put("checkpointId", "S1")
                    .put("candidateId", "C-B-O2").put("startSec", 60).put("endSec", 80);
            case "overlap" -> task(rows, "A").put("offeringId", "O1").put("checkpointId", "S1")
                    .put("candidateId", "C-A-O1").put("startSec", 70).put("endSec", 90);
            case "precedence" -> task(rows, "B").put("offeringId", "O1").put("checkpointId", "S1")
                    .put("candidateId", "C-B-O1").put("startSec", 45).put("endSec", 65);
            case "directed" -> task(rows, "B").put("startSec", 50).put("endSec", 70);
            case "release" -> task(rows, "B").put("startSec", 79).put("endSec", 99);
            case "cutoff" -> task(rows, "B").put("startSec", 39).put("endSec", 59);
            case "baseline" -> reply.put("baselineRevision", "99");
            case "input_binding" -> reply.put("inputHash", "0".repeat(64));
            case "missing_assignment" -> rows.removeAll();
            case "unknown_with_rows" -> reply.put("solverStatus", "UNKNOWN").put("outcome", "UNKNOWN")
                    .put("terminationReason", "UNSPECIFIED");
            default -> fail("Unrecognized mutation");
        }
        var result = new DynamicReplanFlow((bytes, timeout) -> JSON.writeValueAsBytes(reply))
                .solve(request, () -> evidence(parsed), BUDGET);
        assertEquals("CHECK_FAILED", result.outcome());
        assertEquals("FAILED", result.javaValidation());
        assertTrue(result.assignments().isEmpty());
        assertNull(result.candidateRunId());
    }

    @ParameterizedTest
    @CsvSource({"S03,omit_alternative", "S03,omit_reverse", "S07_NO_DEPENDENCY,disregard_attempt"})
    void rejectsBoundSuccessOnInvalidFacts(String scenario, String mutation) throws Exception {
        byte[] original = fixture(scenario);
        var request = (ObjectNode) StrictSchedulerJsonReader.parse(original);
        var reply = (ObjectNode) StrictSchedulerJsonReader.parse(adapter().solve(original, BUDGET));
        switch (mutation) {
            case "omit_alternative" -> {
                var rows = (ArrayNode) request.at("/payload/candidates");
                String selected = task((ArrayNode) reply.path("assignments"), "A").path("candidateId").asText();
                for (int i = 0; i < rows.size(); i++) {
                    if (!selected.equals(rows.get(i).path("candidateId").asText())) {
                        rows.remove(i);
                        break;
                    }
                }
            }
            case "omit_reverse" -> {
                var rows = (ArrayNode) request.at("/payload/facts/travelEdges");
                for (int i = 0; i < rows.size(); i++) {
                    if ("L2".equals(rows.get(i).path("fromLocationId").asText())
                            && "L1".equals(rows.get(i).path("toLocationId").asText())) {
                        rows.remove(i);
                        break;
                    }
                }
            }
            case "disregard_attempt" -> ((ObjectNode) request.at("/payload/facts/observations/tasks/0"))
                    .put("actualStartSec", 30).put("expectedEndSec", 65);
            default -> fail("Unrecognized mutation");
        }
        rebind(request, reply);
        var result = new DynamicReplanFlow((bytes, budget) -> JSON.writeValueAsBytes(reply))
                .solve(JSON.writeValueAsBytes(request), () -> evidence(request), BUDGET);
        assertEquals("CHECK_FAILED", result.outcome());
        assertTrue(result.assignments().isEmpty());
    }

    @ParameterizedTest(name = "{1}")
    @CsvSource({
            "S01,POLICY_SOURCE_MISSING,DATA_INCOMPLETE",
            "S01,POLICY_VERSION_MISSING,INPUT_INVALID",
            "S03,LOCK_SET_INCOMPLETE,DATA_INCOMPLETE",
            "S01,OBSERVATION_EXPIRED,STALE_SNAPSHOT",
            "S01,OPTIONAL_SELECTION_MISSING,DATA_INCOMPLETE",
            "S01,DIRECTED_EDGE_MISSING,DATA_INCOMPLETE",
            "S04,CAPACITY_COVERAGE_MISSING,DATA_INCOMPLETE",
            "S01,UNAPPROVED_DATA_CLASS,ACCESS_DENIED",
            "S01,CROSS_SESSION_SOURCE,ACCESS_DENIED",
            "S02,ACTUAL_OCCUPANCY_CONFLICT,FIXED_ASSIGNMENT_CONFLICT"
    })
    void refusesIncompleteOrUntrustedSnapshot(String scenario, String reason, String expected) throws Exception {
        var request = (ObjectNode) StrictSchedulerJsonReader.parse(fixture(scenario));
        var facts = (ObjectNode) request.at("/payload/facts");
        var sources = (ArrayNode) facts.path("sources");
        switch (reason) {
            case "POLICY_SOURCE_MISSING" -> {
                for (int index = 0; index < sources.size(); index++) {
                    if ("policy".equals(sources.get(index).path("kind").textValue())) {
                        sources.remove(index);
                        break;
                    }
                }
            }
            case "POLICY_VERSION_MISSING" -> ((ObjectNode) facts.path("revisionVector")).remove("policy");
            case "LOCK_SET_INCOMPLETE" -> {
                facts.putArray("locks");
                source(sources, "locks").put("complete", false);
            }
            case "OBSERVATION_EXPIRED" -> source(sources, "observations").put("validUntilSec", 40);
            case "OPTIONAL_SELECTION_MISSING" -> {
                var optional = ((ObjectNode) facts.at("/tasks/1")).put("required", false);
                optional.remove("selectionDecision");
            }
            case "DIRECTED_EDGE_MISSING" -> {
                var edges = (ArrayNode) facts.path("travelEdges");
                for (int index = 0; index < edges.size(); index++) {
                    var edge = edges.get(index);
                    if ("L1".equals(edge.path("fromLocationId").textValue())
                            && "L2".equals(edge.path("toLocationId").textValue())) {
                        edges.remove(index);
                        break;
                    }
                }
            }
            case "CAPACITY_COVERAGE_MISSING" -> {
                var capacity = (ArrayNode) facts.path("capacityWindows");
                for (int index = capacity.size() - 1; index >= 0; index--) {
                    if ("S2".equals(capacity.get(index).path("checkpointId").textValue())) capacity.remove(index);
                }
            }
            case "UNAPPROVED_DATA_CLASS" -> facts.put("dataClass", "FORMAL");
            case "CROSS_SESSION_SOURCE" -> source(sources, "policy").put("sessionId", "SYN-OTHER-SESSION");
            case "ACTUAL_OCCUPANCY_CONFLICT" -> ((ObjectNode) facts.at("/fixedOccupancies/0")).put("endSec", 69);
            default -> fail("Unrecognized mutation");
        }
        rehash(request);
        boolean reachesAdapter = switch (reason) {
            case "OPTIONAL_SELECTION_MISSING", "DIRECTED_EDGE_MISSING", "CAPACITY_COVERAGE_MISSING",
                    "ACTUAL_OCCUPANCY_CONFLICT" -> true;
            default -> false;
        };
        SolverAdapter subprocess = reachesAdapter ? adapter()
                : (bytes, budget) -> fail("Rejected snapshot reached the adapter: " + reason);
        var result = new DynamicReplanFlow(subprocess).solve(JSON.writeValueAsBytes(request),
                () -> evidence(request), BUDGET);
        assertEquals(expected, result.outcome());
        assertNoCandidate(result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"demands", "observations", "locks", "policy"})
    void discardsCandidateWhenAnIndividualSourceVersionChanges(String kind) throws Exception {
        byte[] request = fixture("S01");
        var parsed = StrictSchedulerJsonReader.parse(request);
        var live = evidence(parsed);
        var changed = ((ObjectNode) parsed.at("/payload/facts/revisionVector").deepCopy()).put(kind, "2");
        var reread = new DynamicReplanFlow.SnapshotEvidence(live.inputHash(),
                SchedulerContractHashes.hash(changed), live.currentSec(), true);
        var reads = new java.util.concurrent.atomic.AtomicInteger();

        var result = new DynamicReplanFlow(adapter()).solve(request,
                () -> reads.getAndIncrement() == 0 ? live : reread, BUDGET);

        assertEquals(2, reads.get());
        assertEquals("STALE_SNAPSHOT", result.outcome());
        assertNoCandidate(result);
    }

    private static ObjectNode source(ArrayNode sources, String kind) {
        for (var row : sources) {
            if (kind.equals(row.path("kind").textValue())) return (ObjectNode) row;
        }
        return fail("Missing source " + kind);
    }

    private static void assertNoCandidate(DynamicReplanFlow.Result result) {
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertNull(result.candidateRunId());
        assertTrue(result.assignments().isEmpty());
    }

    private static void rebind(ObjectNode request, ObjectNode reply) {
        rehash(request);
        reply.set("snapshotHash", request.path("snapshotHash"));
        reply.set("inputHash", request.path("inputHash"));
    }

    private static void rehash(ObjectNode request) {
        var projection = JSON.createObjectNode().put("snapshotProfile", "hc-scheduler-dynamic-facts/0.1");
        projection.set("baseline", request.at("/payload/baseline"));
        projection.set("facts", request.at("/payload/facts"));
        request.put("snapshotHash", SchedulerContractHashes.hash(projection));
        request.put("inputHash", SchedulerContractHashes.inputHash(request));
    }

    @Test
    void discardsRealCandidateWhenTrustedVersionsChangeInFlight() throws Exception {
        byte[] request = fixture("S01");
        var current = evidence(StrictSchedulerJsonReader.parse(request));
        var changed = new AtomicBoolean();
        var flow = new DynamicReplanFlow((bytes, budget) -> {
            byte[] reply = adapter().solve(bytes, budget);
            changed.set(true);
            return reply;
        });
        var result = flow.solve(request, () -> changed.get()
                ? new DynamicReplanFlow.SnapshotEvidence(current.inputHash(), "0".repeat(64), current.currentSec(), true)
                : current, BUDGET);
        assertTrue(changed.get());
        assertEquals("STALE_SNAPSHOT", result.outcome());
        assertTrue(result.assignments().isEmpty());
    }

    @Test
    void distinguishesUnknownTimeoutAndAuthorizationFailure() throws Exception {
        byte[] request = fixture("S01");
        var current = evidence(StrictSchedulerJsonReader.parse(request));
        var reply = (ObjectNode) StrictSchedulerJsonReader.parse(adapter().solve(request, BUDGET));
        reply.put("outcome", "UNKNOWN").put("solverStatus", "UNKNOWN").put("terminationReason", "UNSPECIFIED");
        reply.putArray("assignments");
        var unknown = new DynamicReplanFlow((bytes, budget) -> JSON.writeValueAsBytes(reply))
                .solve(request, () -> current, BUDGET);
        assertEquals("UNKNOWN", unknown.outcome());
        assertTrue(unknown.assignments().isEmpty());

        var timeout = new DynamicReplanFlow((bytes, budget) -> { throw new TimeoutException(); })
                .solve(request, () -> current, BUDGET);
        assertEquals("SOLVER_TIMEOUT", timeout.outcome());
        assertNull(timeout.solverStatus());
        assertTrue(timeout.assignments().isEmpty());

        var denied = new DynamicReplanFlow((bytes, budget) -> fail("Unauthorized request reached the adapter"))
                .solve(request, () -> new DynamicReplanFlow.SnapshotEvidence(
                        current.inputHash(), current.revisionHash(), current.currentSec(), false), BUDGET);
        assertEquals("ACCESS_DENIED", denied.outcome());
        assertTrue(denied.assignments().isEmpty());
    }

    @Test
    void withholdsCandidateWhenAuthorizationIsRevokedInFlight() throws Exception {
        byte[] request = fixture("S01");
        var current = evidence(StrictSchedulerJsonReader.parse(request));
        var revoked = new AtomicBoolean();
        var flow = new DynamicReplanFlow((bytes, budget) -> {
            byte[] reply = adapter().solve(bytes, budget);
            revoked.set(true);
            return reply;
        });

        var result = flow.solve(request, () -> revoked.get()
                ? new DynamicReplanFlow.SnapshotEvidence(current.inputHash(), current.revisionHash(),
                        current.currentSec(), false)
                : current, BUDGET);

        assertTrue(revoked.get());
        assertEquals("ACCESS_DENIED", result.outcome());
        assertNoCandidate(result);
    }

    private static DynamicReplanFlow.SnapshotEvidence evidence(JsonNode request) {
        JsonNode facts = request.at("/payload/facts");
        return new DynamicReplanFlow.SnapshotEvidence(request.path("inputHash").textValue(),
                SchedulerContractHashes.hash(facts.path("revisionVector")), facts.path("replanAtSec").intValue(), true);
    }

    private static SolverAdapter adapter() {
        return PythonSubprocessSolverAdapter.isolatedScript(
                PYTHON, DIRECTORY, Path.of(SchedulerTestEngine.dynamicReplan()), null,
                new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
    }

    private static ObjectNode task(ArrayNode rows, String id) {
        for (var row : rows) if (id.equals(row.path("taskId").textValue())) return (ObjectNode) row;
        return fail("Missing test assignment " + id);
    }

    @Test
    void version02ParserDoesNotDowngradeDynamicRequest() throws Exception {
        var failure = assertThrows(SchedulerContractException.class,
                () -> new StrictSchedulerJsonReader().readInput(fixture("S01")));
        assertEquals("UNSUPPORTED_CONTRACT", failure.code());
    }

    @Test
    void javaBuildsCandidatesThatPythonAcceptsAcrossAdjacentCapacityWindows() throws Exception {
        var draft = (ObjectNode) StrictSchedulerJsonReader.parse(fixture("S04"));
        var payload = (ObjectNode) draft.path("payload");
        payload.remove("candidates");
        payload.remove("effectiveOfferWindows");
        byte[] request = DynamicReplanFlow.prepare(JSON.writeValueAsBytes(draft));
        assertArrayEquals(request, DynamicReplanFlow.prepare(request));
        var parsed = StrictSchedulerJsonReader.parse(request);
        assertTrue(parsed.at("/payload/effectiveOfferWindows").findValuesAsText("offeringId").contains("O2"));
        var result = new DynamicReplanFlow(adapter()).solve(request, () -> evidence(parsed), BUDGET);
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
    }

    private byte[] fixture(String scenario) throws Exception {
        Path output = scratch.resolve("request.json");
        Path error = scratch.resolve("fixture-error.txt");
        var command = new ProcessBuilder(PYTHON.toString(), "-B", DIRECTORY.resolve("test_dynamic_replan.py").toString(),
                "--emit", scenario).directory(DIRECTORY.toFile())
                .redirectOutput(output.toFile()).redirectError(error.toFile());
        command.environment().keySet().retainAll(java.util.Set.of("SystemRoot", "WINDIR", "TEMP", "TMP", "TMPDIR"));
        var process = command.start();
        try {
            assertTrue(process.waitFor(BUDGET.toMillis(), TimeUnit.MILLISECONDS), "Fixture generation timed out");
            assertEquals(0, process.exitValue(), () -> {
                try {
                    return Files.readString(error);
                } catch (java.io.IOException unreadable) {
                    return "Could not read fixture diagnostics";
                }
            });
            return Files.readAllBytes(output);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
