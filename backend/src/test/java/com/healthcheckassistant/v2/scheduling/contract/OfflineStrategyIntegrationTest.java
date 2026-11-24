package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.strategy.python", matches = ".+")
class OfflineStrategyIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");
    private ObjectNode base;
    private SolverAdapter python;

    @BeforeEach void load() throws Exception {
        try (var stream = getClass().getResourceAsStream("/scheduler-demo/strategy-input.json")) {
            assertNotNull(stream);
            base = (ObjectNode) JSON.readTree(stream);
        }
        var directory = Path.of("../scheduler-offline").toAbsolutePath().normalize();
        python = PythonSubprocessSolverAdapter.script(Path.of(System.getProperty("scheduler.strategy.python")),
                directory, Path.of("strategy.py"), new PythonSubprocessSolverAdapter.Limits(500_000, 500_000, 30_000));
    }

    @ParameterizedTest
    @CsvSource({
        "MIN_TOTAL_WAITING_TIME,120,41", "MIN_MAKESPAN,165,40",
        "MIN_MAX_WAITING_TIME,90,-", "MIN_TOTAL_TARDINESS,15,40"
    })
    void independentlyVerifiesKnownStrategyOptimum(String strategy, String optimum, String first) throws Exception {
        var request = request(strategy);
        var reply = solve(request);
        assertAccepted(request, reply, optimum);
        assertEquals(strategy, reply.at("/result/solver/components/0/componentId").asText());
        if (!first.equals("-")) {
            long earliest = Long.MAX_VALUE;
            String firstTask = null;
            for (var assignment : reply.at("/result/assignments")) {
                if (assignment.get("startSec").asLong() < earliest) {
                    earliest = assignment.get("startSec").asLong();
                    firstTask = assignment.get("taskId").asText();
                }
            }
            assertEquals(first, firstTask);
        }
    }

    @Test void removesBothDirectedTripsAndServiceFromWaiting() throws Exception {
        var original = (ObjectNode) JSON.readTree(Files.readAllBytes(
                SharedFixtureContractTest.ROOT.resolve("F01/normal.json")));
        base = SyntheticCpsatCohort.fromF01(original, 1);
        ((ObjectNode) base.at("/payload/visits/0/initialObservation")).put("locationId", "11");
        base.put("snapshotHash", SchedulerContractHashes.snapshotHash(base.get("payload")));
        base.put("inputHash", SchedulerContractHashes.inputHash(base));
        var request = request("MIN_TOTAL_WAITING_TIME");
        ((ObjectNode) request.at("/policy/visitDueSec")).removeAll();
        rehash(request);
        var reply = solve(request);
        assertAccepted(request, reply, "45");
        assertEquals(75, reply.at("/result/assignments/0/startSec").asLong());
        assertEquals(375, reply.at("/result/assignments/1/endSec").asLong());
    }

    @Test void t11ProducesSoftDeviationAndRejectsForgedScore() throws Exception {
        var request = request("MIN_MAKESPAN");
        var event = addFoodPolicy(request).putObject("3")
                .put("eventType", "FOOD_INTAKE").put("sourceRef", "SYN-FOOD-A").put("atSec", 90);
        rehash(request);
        var reply = solve(request);
        assertAccepted(request, reply, "165");
        assertEquals("0", reply.at("/result/solver/components/1/value").asText());

        event.put("atSec", 80);
        rehash(request);
        reply = solve(request);
        assertAccepted(request, reply, "185");
        var fasting = (ObjectNode) reply.at("/result/solver/components/1");
        assertEquals("10", fasting.get("value").asText());
        fasting.put("value", "0").put("weightedValue", "0");
        ((ObjectNode) reply.at("/result/solver")).put("objectiveValue", "165");
        assertEquals("OBJECTIVE_MISMATCH", verdict(request, reply).code());
    }

    @Test void rejectsUnapprovedHardAndMissingEvidenceOrDueDate() throws Exception {
        var request = request("MIN_MAKESPAN");
        addFoodPolicy(request);
        rehash(request);
        assertPolicyRejected(request, "FOOD_EVENT_MISSING");
        ((ObjectNode) request.at("/policy/fasting")).put("strength", "HARD");
        rehash(request);
        assertPolicyRejected(request, "UNSUPPORTED_FASTING_POLICY");
        request = request("MIN_TOTAL_TARDINESS");
        ((ObjectNode) request.at("/policy/visitDueSec")).remove("3");
        rehash(request);
        assertPolicyRejected(request, "VISIT_DUE_MISSING");
    }

    @Test void mriAbdomenNeedsFoodEvidenceWhileGeneralDoesNot() throws Exception {
        ((ObjectNode) base.at("/payload/tasks/1")).put("variantCode", "ABDOMEN");
        base.put("snapshotHash", SchedulerContractHashes.snapshotHash(base.get("payload")));
        base.put("inputHash", SchedulerContractHashes.inputHash(base));
        var request = request("MIN_MAKESPAN");
        var events = addFoodPolicy(request);
        events.putObject("3").put("eventType", "FOOD_INTAKE").put("sourceRef", "SYN-FOOD-A").put("atSec", 360);
        rehash(request);
        assertPolicyRejected(request, "FOOD_EVENT_MISSING");
        events.putObject("4").put("eventType", "FOOD_INTAKE").put("sourceRef", "SYN-FOOD-B").put("atSec", 360);
        rehash(request);
        assertAccepted(request, solve(request), "165");
    }

    @Test void rejectsPolicySubstitutionAndAnomalousResult() throws Exception {
        var request = request("MIN_MAKESPAN");
        var reply = solve(request);
        assertAccepted(request, reply, "165");
        var other = request("MIN_TOTAL_TARDINESS");
        assertEquals("RESULT_BINDING_MISMATCH", verdict(other, reply).code());
        var result = (ObjectNode) reply.get("result");
        result.put("resultStatus", "CHECK_FAILED").put("acceptanceStatus", "REJECTED");
        result.putArray("assignments");
        ((ObjectNode) result.get("pythonCheck")).put("status", "FAILED");
        assertEquals("PYTHON_CHECK_FAILED", verdict(request, reply).code());
    }

    @Test void rejectsChangedAttestationAndWrongPinnedHash() throws Exception {
        var request = request("MIN_MAKESPAN");
        var reply = solve(request);
        var first = evidence(NOW.plusSeconds(1));
        var replacement = evidence(NOW.plusSeconds(2));
        var reads = new AtomicInteger();
        var validator = new OfflineStrategyValidator(Clock.fixed(NOW, ZoneOffset.UTC),
                id -> Optional.of(new SyntheticSnapshotSource.Attestation(
                        reads.getAndIncrement() < 2 ? first : replacement, false)));
        byte[] requestJson = SchedulerContractHashes.canonical(request);
        byte[] replyJson = SchedulerContractHashes.canonical(reply);
        assertEquals("REQUEST_HASH_MISMATCH", validator.validate(requestJson, replyJson, "0".repeat(64)).code());
        var stale = validator.validate(requestJson, replyJson, request.get("requestHash").asText());
        assertEquals("SNAPSHOT_EVIDENCE_CHANGED", stale.code());
    }

    @Test void rejectsMalformedEmbeddedObjectiveEvenWithPinnedHash() throws Exception {
        var components = (ArrayNode) base.at("/payload/objective/components");
        components.add(components.get(0).deepCopy());
        base.put("inputHash", SchedulerContractHashes.inputHash(base));
        var request = request("MIN_MAKESPAN");
        var rejected = solve(request);
        assertEquals("BASE_INPUT_REJECTED", rejected.path("code").asText());
        assertEquals("BASE_OBJECTIVE_INVALID", verdict(request, rejected).code());

        components.removeAll();
        base.put("inputHash", SchedulerContractHashes.inputHash(base));
        request = request("MIN_MAKESPAN");
        assertEquals("INPUT_INVALID", solve(request).at("/result/resultStatus").asText());
        assertEquals("BASE_OBJECTIVE_INVALID", verdict(request, rejected).code());
    }

    private static ObjectNode addFoodPolicy(ObjectNode request) {
        return ((ObjectNode) request.get("policy")).putObject("fasting").put("strength", "SOFT")
                .put("weight", 2).putObject("events");
    }

    private ObjectNode request(String strategy) {
        var request = JSON.createObjectNode().put("contractVersion", OfflineStrategyValidator.VERSION);
        request.set("input", base);
        var policy = request.putObject("policy").put("strategy", strategy).putNull("fasting");
        policy.putObject("visitDueSec").put("3", 75).put("4", 450).put("5", 450);
        rehash(request);
        return request;
    }

    private static void rehash(ObjectNode request) {
        request.remove("requestHash");
        request.put("requestHash", SchedulerContractHashes.hash(request));
    }

    private ObjectNode solve(JsonNode request) throws Exception {
        return (ObjectNode) JSON.readTree(python.solve(SchedulerContractHashes.canonical(request), Duration.ofSeconds(20)));
    }

    private void assertAccepted(ObjectNode request, ObjectNode reply, String optimum) {
        var outcome = verdict(request, reply);
        assertTrue(outcome.accepted(), outcome::code);
        assertEquals("OPTIMAL", reply.at("/result/resultStatus").asText());
        assertEquals("NOT_PUBLISHED", reply.at("/result/publishStatus").asText());
        assertEquals(optimum, reply.at("/result/solver/objectiveValue").asText());
    }

    private void assertPolicyRejected(ObjectNode request, String code) throws Exception {
        var reply = solve(request);
        assertEquals(code, reply.path("code").asText());
        assertEquals(code, verdict(request, reply).code());
    }

    private SchedulerIndependentResultValidator.Verdict verdict(ObjectNode request, ObjectNode reply) {
        var evidence = evidence(NOW.plusSeconds(1));
        var validator = new OfflineStrategyValidator(Clock.fixed(NOW, ZoneOffset.UTC),
                id -> id.equals(evidence.snapshotId())
                        ? Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)) : Optional.empty());
        return validator.validate(SchedulerContractHashes.canonical(request), SchedulerContractHashes.canonical(reply),
                request.get("requestHash").asText());
    }

    private SyntheticSnapshotEvidence evidence(Instant expiresAt) {
        return new SyntheticSnapshotEvidence(base.get("snapshotId").asText(),
                base.get("snapshotHash").asText(), base.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(base.get("payload")), NOW.minusSeconds(1), expiresAt);
    }
}
