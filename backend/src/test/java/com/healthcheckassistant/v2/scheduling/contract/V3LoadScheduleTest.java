package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.function.Executable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in replay of complete synthetic V3 load exchanges. No server or database needed. */
class V3LoadScheduleTest {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Map<String, Integer> CASES = Map.of(
            "balanced-632", 632, "balanced-650", 650, "balanced-700", 700,
            "balanced-833", 833, "blood-632", 632);

    private static byte[] arrayWithTokens(int count) {
        return ("[" + "true,".repeat(count - 3) + "true]").getBytes(StandardCharsets.UTF_8);
    }

    private static void assertLimited(Executable parse) {
        assertEquals("RESOURCE_LIMIT", assertThrows(SchedulerContractException.class, parse).code());
    }

    @Test void onlyLargeSyntheticInputsCanExceedTheDefaultTokenLimit() {
        var standard = new StrictSchedulerJsonReader();
        var load = StrictSchedulerJsonReader.forV3Load();
        assertEquals(99_998, standard.parseInput(arrayWithTokens(100_000)).size());
        assertLimited(() -> standard.readInput(arrayWithTokens(100_001)));
        assertLimited(() -> load.readResult(arrayWithTokens(100_001)));
        assertEquals(179_998, load.parseInput(arrayWithTokens(180_000)).size());
        assertLimited(() -> load.readInput(arrayWithTokens(180_001)));
        assertLimited(() -> load.readInput(new byte[2_000_001]));
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.v3.load", matches = ".+")
    void verifyEveryLoadCase() throws Exception {
        var seen = new HashSet<String>();
        try (var lines = Files.newBufferedReader(Path.of(System.getProperty("scheduler.v3.load")))) {
            for (String line; (line = lines.readLine()) != null;) {
                var record = JSON.readTree(line);
                String name = record.get("case").asText();
                assertTrue(CASES.containsKey(name) && seen.add(name), "unexpected or duplicate case " + name);
                assertDoesNotThrow(() -> replay(name, record), name);
            }
        }
        assertEquals(CASES.keySet(), seen);
    }

    private static void replay(String name, JsonNode record) throws Exception {
        var request = record.get("request");
        var verifier = V3CatalogScheduleTest.prepare(request, StrictSchedulerJsonReader.forV3Load());
        checkDemand(name, request.at("/input/payload"));
        var response = record.get("response");
        var bytes = JSON.writeValueAsBytes(response);
        String status = verifier.boundStatus(bytes).status();
        if (Set.of("blood-632", "balanced-833").contains(name)) {
            assertEquals("INFEASIBLE", status, name);
            assertTrue(response.at("/result/assignments").isEmpty());
            return;
        }
        assertTrue(Set.of("OPTIMAL", "FEASIBLE").contains(status), name + " returned " + status);
        var result = verifier.verify(bytes).result();
        var rows = result.get("assignments");
        assertEquals(CASES.get(name).intValue(), rows.size());
        assertEquals(100, result.get("omissions").size());
        var used = new HashSet<String>();
        for (var row : rows) used.add(row.get("checkpointId").asText());
        assertEquals(43, used.size());
    }

    private static void checkDemand(String name, JsonNode payload) {
        assertEquals(14_400, payload.at("/time/horizonSec").asInt());
        assertEquals(100, payload.get("visits").size());
        assertEquals(43, payload.get("stations").size());
        var exams = SchedulerCandidateValidator.index(payload.get("exams"), "examDefId");
        assertEquals(28, exams.size());
        var byVisit = new HashMap<String, Set<String>>();
        var excluded = new HashSet<String>();
        var codes = new HashSet<String>();
        int examinations = 0;
        for (var task : payload.get("tasks")) {
            String visit = task.get("visitId").asText();
            if (task.get("selectionDecision").asText().equals("EXCLUDED")) {
                assertTrue(excluded.add(visit), visit);
                continue;
            }
            assertEquals("SELECTED", task.get("selectionDecision").asText());
            var exam = exams.get(task.get("examDefId").asText());
            String code = exam.get("examCode").asText();
            if (exam.get("kind").asText().equals("EXAM")) examinations++;
            if (code.equals("REGISTRATION")) assertEquals("FIRST", exam.get("flowRole").asText());
            if (code.equals("CHECKOUT")) assertEquals("LAST", exam.get("flowRole").asText());
            codes.add(code);
            assertTrue(byVisit.computeIfAbsent(visit, key -> new HashSet<>()).add(code), visit);
        }
        assertEquals(28, codes.size());
        assertEquals(CASES.get(name) - 201, examinations);
        assertEquals(100, byVisit.size());
        assertEquals(byVisit.keySet(), excluded);
        assertEquals(CASES.get(name) + 100, payload.get("tasks").size());
        for (var selected : byVisit.values()) {
            assertTrue(selected.containsAll(Set.of("REGISTRATION", "CHECKOUT")));
            if (name.equals("blood-632")) assertTrue(selected.contains("BLOOD_DRAW"));
        }
    }
}
