package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Replay synthetic batches and recompute waiting from each visitor's actual arrival. */
@EnabledIfSystemProperty(named = "scheduler.v3.batch", matches = ".+")
class V3BatchScheduleTest {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    @Test void verifyBatchSchedules() throws Exception {
        var names = new HashSet<String>();
        try (var lines = Files.newBufferedReader(Path.of(System.getProperty("scheduler.v3.batch")))) {
            for (String line; (line = lines.readLine()) != null;) {
                var record = JSON.readTree(line);
                String name = record.path("case").asText("");
                assertFalse(name.isBlank());
                assertTrue(names.add(name), "duplicate case " + name);
                assertDoesNotThrow(() -> replay(record), name);
            }
        }
        assertFalse(names.isEmpty(), "no batch cases to verify");
    }

    private static void compare(JsonNode metrics, String field, long expected) {
        var value = metrics.path(field);
        assertTrue(value.isIntegralNumber() && value.canConvertToLong(), field);
        assertEquals(expected, value.longValue(), field);
    }

    private static void replay(JsonNode record) throws Exception {
        var request = record.get("request");
        var verifier = V3CatalogScheduleTest.prepare(request, StrictSchedulerJsonReader.forV3Load());
        var payload = request.at("/input/payload");
        var metrics = record.get("metrics");
        assertEquals(14_400, payload.at("/time/horizonSec").asLong());
        var visits = SchedulerCandidateValidator.index(payload.get("visits"), "visitId");
        var exams = SchedulerCandidateValidator.index(payload.get("exams"), "examDefId");
        compare(metrics, "visits", visits.size());

        var selected = new HashMap<String, String>();
        var registered = new HashSet<String>();
        var checkedOut = new HashSet<String>();
        int examinations = 0;
        int services = 0;
        for (var task : payload.get("tasks")) {
            if (task.get("selectionDecision").asText().equals("EXCLUDED")) continue;
            assertEquals("SELECTED", task.get("selectionDecision").asText());
            var exam = exams.get(task.get("examDefId").asText());
            String code = exam.get("examCode").asText();
            selected.put(task.get("taskId").asText(), code);
            if (exam.get("kind").asText().equals("EXAM")) {
                examinations++;
            } else {
                assertEquals("SERVICE", exam.get("kind").asText());
                services++;
                String id = task.get("visitId").asText();
                if (code.equals("REGISTRATION")) assertTrue(registered.add(id), id);
                if (code.equals("CHECKOUT")) assertTrue(checkedOut.add(id), id);
            }
        }
        assertEquals(visits.keySet(), registered);
        assertEquals(visits.keySet(), checkedOut);
        compare(metrics, "exams", examinations);
        compare(metrics, "selected", selected.size());
        compare(metrics, "candidates", payload.get("candidates").size());
        long capacity = 0;
        for (var window : payload.get("capacityWindows")) capacity += window.get("capacity").asLong();
        compare(metrics, "slots", capacity);

        var bytes = JSON.writeValueAsBytes(record.get("response"));
        String status = verifier.boundStatus(bytes).status();
        if (Set.of("UNKNOWN", "INFEASIBLE").contains(status)) {
            assertTrue(record.at("/response/result/assignments").isEmpty());
            return;
        }
        var verified = verifier.verify(bytes);
        var routes = new HashMap<String, List<JsonNode>>();
        var stations = new HashSet<String>();
        var rows = verified.result().get("assignments");
        assertEquals(examinations + services, rows.size());
        for (var row : rows) {
            String taskId = row.get("taskId").asText();
            assertTrue(selected.containsKey(taskId), taskId);
            stations.add(row.get("checkpointId").asText());
            routes.computeIfAbsent(row.get("visitId").asText(), id -> new ArrayList<>()).add(row);
        }
        assertEquals(visits.keySet(), routes.keySet());
        compare(metrics, "usedStations", stations.size());
        checkWait(payload, routes, selected, metrics, verified.metrics());
    }

    private static void checkWait(JsonNode payload, Map<String, List<JsonNode>> routes, Map<String, String> codes,
                                  JsonNode metrics, OfflineStrategyValidator.Metrics verified) {
        var travel = new HashMap<List<String>, Long>();
        for (var edge : payload.get("travelEdges")) {
            travel.put(List.of(edge.get("fromLocationId").asText(), edge.get("toLocationId").asText(),
                    edge.get("mobilityProfile").asText()), edge.get("selectedSec").asLong());
        }
        long pre = 0;
        long post = 0;
        long totalTravel = 0, totalStay = 0, end = 0;
        var waits = new ArrayList<Long>();
        for (var visit : payload.get("visits")) {
            String id = visit.get("visitId").asText();
            var route = routes.get(id);
            route.sort(Comparator.comparingLong(row -> row.get("startSec").asLong()));
            assertEquals("REGISTRATION", codes.get(route.get(0).get("taskId").asText()), id);
            assertEquals("CHECKOUT", codes.get(route.get(route.size() - 1).get("taskId").asText()), id);
            var initial = visit.get("initialObservation");
            String from = initial.get("locationId").asText();
            long previousEnd = initial.get("atSec").asLong();
            long arrival = previousEnd;
            assertEquals(arrival, visit.get("releaseSec").asLong());
            long idle = 0;
            for (int i = 0; i < route.size(); i++) {
                var row = route.get(i);
                String to = row.get("locationId").asText();
                long move = travel.get(List.of(from, to, visit.get("mobilityProfile").asText()));
                long wait = row.get("startSec").asLong() - previousEnd - move;
                assertTrue(wait >= 0, id);
                idle += wait;
                totalTravel += move;
                if (i == 0) pre += wait;
                else post += wait;
                previousEnd = row.get("endSec").asLong();
                from = to;
            }
            assertTrue(previousEnd <= 14_400, id);
            end = Math.max(end, previousEnd);
            waits.add(idle);
            totalStay += previousEnd - arrival;
        }
        waits.sort(Long::compare);
        compare(metrics, "endSec", end);
        compare(metrics, "travelSec", totalTravel);
        compare(metrics, "staySec", totalStay);
        compare(metrics, "p95WaitSec", waits.get((waits.size() * 95 - 1) / 100));
        compare(metrics, "maxWaitSec", waits.get(waits.size() - 1));
        compare(metrics, "preWaitSec", pre);
        compare(metrics, "postWaitSec", post);
        assertEquals(verified.totalWaitingSec().longValueExact(), pre + post);
    }
}
