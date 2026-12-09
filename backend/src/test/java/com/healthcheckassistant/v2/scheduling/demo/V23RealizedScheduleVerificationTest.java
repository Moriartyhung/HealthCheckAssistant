package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * V2.3 §6: Java re-verification of every executed schedule of the dynamic experiment, written independently of the
 * Python simulator. It reads only the synthetic fixture, the disruption facts and the executed rows, and checks the
 * executed schedule against the realized facts: coverage (no-shows excluded), durations (nominal + delay), arrival,
 * walking time between consecutive services, END→START precedence lags, station capacity, no service started while
 * a station was paused; then it recomputes makespan, total waiting and tardiness and compares them with the record.
 */
class V23RealizedScheduleVerificationTest {
    private static final Path RECORDS = Path.of("../docs/v2.3-scheduler-experiments/dynamic.jsonl");
    private static final Path FIXTURES = Path.of("src/main/resources/scheduler-demo-fixtures");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void everyExecutedScheduleSatisfiesTheRealizedFacts() throws Exception {
        assumeTrue(Files.exists(RECORDS), "dynamic experiment records not present");
        int checked = 0;
        for (String line : Files.readAllLines(RECORDS)) {
            if (line.isBlank()) continue;
            JsonNode record = JSON.readTree(line);
            var problems = verify(record);
            assertThat(problems).as(record.path("key").asText()).isEmpty();
            checked++;
        }
        assertThat(checked).isPositive();
    }

    @Test
    void rejectsEarlyStartsOverlapsMissingTasksAndPausedStarts() throws Exception {
        assumeTrue(Files.exists(RECORDS), "dynamic experiment records not present");
        JsonNode record = JSON.readTree(Files.readAllLines(RECORDS).get(0));
        assertThat(verify(record)).isEmpty();

        var early = (ObjectNode) record.deepCopy();   // before the patient can be there
        var row = (ArrayNode) early.withArray("realized").get(0);
        int length = row.get(2).asInt() - row.get(1).asInt();
        row.set(1, JSON.getNodeFactory().numberNode(-100));
        row.set(2, JSON.getNodeFactory().numberNode(-100 + length));
        assertThat(verify(early)).anyMatch(p -> p.startsWith("TRAVEL"));

        var missing = (ObjectNode) record.deepCopy();
        missing.withArray("realized").remove(0);
        assertThat(verify(missing)).anyMatch(p -> p.startsWith("COVERAGE"));

        var longer = (ObjectNode) record.deepCopy();
        var first = (ArrayNode) longer.withArray("realized").get(0);
        first.set(2, JSON.getNodeFactory().numberNode(first.get(2).asInt() + 15));
        assertThat(verify(longer)).anyMatch(p -> p.startsWith("DURATION"));

        var paused = (ObjectNode) record.deepCopy();
        var any = (ArrayNode) paused.withArray("realized").get(5);
        var pause = JSON.createArrayNode().add(any.get(3).asText()).add(any.get(1).asInt()).add(any.get(1).asInt() + 1);
        ((ObjectNode) paused.get("scenarioFacts")).set("pauses", JSON.createArrayNode().add(pause));
        assertThat(verify(paused)).anyMatch(p -> p.startsWith("PAUSE"));

        var crowded = (ObjectNode) record.deepCopy();
        var rows = crowded.withArray("realized");
        var a = (ArrayNode) rows.get(0);
        for (var other : rows) {   // move another task of the same station onto the first one: capacity or patient clash
            var b = (ArrayNode) other;
            if (b != a && b.get(3).asText().equals(a.get(3).asText())) {
                int len = b.get(2).asInt() - b.get(1).asInt();
                b.set(1, a.get(1));
                b.set(2, JSON.getNodeFactory().numberNode(a.get(1).asInt() + len));
            }
        }
        assertThat(verify(crowded)).isNotEmpty();
    }

    // ------------------------------------------------------------------ independent checker

    record Cand(String checkpoint, String location, int duration) {}

    static List<String> verify(JsonNode record) throws Exception {
        JsonNode fixture = JSON.readTree(FIXTURES.resolve("integrated-scale-" + record.path("size").asText() + ".json")
                .toFile());
        JsonNode payload = fixture.at("/input/payload");
        JsonNode facts = record.path("scenarioFacts");
        var problems = new ArrayList<String>();

        Map<String, JsonNode> visits = new HashMap<>();
        payload.path("visits").forEach(v -> visits.put(v.path("visitId").asText(), v));
        Map<String, String> owner = new HashMap<>();
        payload.path("tasks").forEach(t -> {
            if ("SELECTED".equals(t.path("selectionDecision").asText()))
                owner.put(t.path("taskId").asText(), t.path("visitId").asText());
        });
        Map<String, List<Cand>> candidates = new HashMap<>();
        payload.path("candidates").forEach(c -> candidates.computeIfAbsent(c.path("taskId").asText(), k -> new ArrayList<>())
                .add(new Cand(c.path("checkpointId").asText(), c.path("locationId").asText(), c.path("durationSec").asInt())));
        Map<String, Integer> travel = new HashMap<>();
        payload.path("travelEdges").forEach(e -> travel.put(e.path("fromLocationId").asText() + ">" + e.path("toLocationId").asText()
                + ">" + e.path("mobilityProfile").asText(), e.path("selectedSec").asInt()));
        Map<String, List<int[]>> capacity = new HashMap<>();
        payload.path("capacityWindows").forEach(w -> capacity.computeIfAbsent(w.path("checkpointId").asText(), k -> new ArrayList<>())
                .add(new int[]{w.path("startSec").asInt(), w.path("endSec").asInt(), w.path("capacity").asInt()}));
        Set<String> noShow = new HashSet<>();
        facts.path("noshow").forEach(v -> noShow.add(v.asText()));
        Map<String, Integer> delay = new HashMap<>();
        facts.path("delays").fields().forEachRemaining(e -> delay.put(e.getKey(), e.getValue().asInt()));
        Map<String, Integer> late = new HashMap<>();
        facts.path("late").fields().forEachRemaining(e -> late.put(e.getKey(), e.getValue().asInt()));

        // rows: [taskId, start, end, checkpoint]
        Map<String, int[]> times = new HashMap<>();
        Map<String, String> station = new HashMap<>();
        for (JsonNode row : record.path("realized")) {
            String task = row.get(0).asText();
            if (times.put(task, new int[]{row.get(1).asInt(), row.get(2).asInt()}) != null) problems.add("DUPLICATE " + task);
            station.put(task, row.get(3).asText());
        }
        Set<String> expected = new HashSet<>();
        owner.forEach((task, visit) -> { if (!noShow.contains(visit)) expected.add(task); });
        if (!expected.equals(times.keySet())) problems.add("COVERAGE");
        Map<String, String> location = new HashMap<>();
        for (var e : times.entrySet()) {
            String task = e.getKey();
            var cand = candidates.getOrDefault(task, List.of()).stream()
                    .filter(c -> c.checkpoint().equals(station.get(task))).findFirst().orElse(null);
            if (cand == null) { problems.add("STATION " + task); continue; }
            location.put(task, cand.location());
            int[] t = e.getValue();
            if (t[1] - t[0] != cand.duration() + delay.getOrDefault(task, 0)) problems.add("DURATION " + task);
        }
        // routes: arrival, travel between consecutive services, no overlap
        Map<String, List<String>> routes = new TreeMap<>();
        times.keySet().forEach(task -> routes.computeIfAbsent(owner.get(task), k -> new ArrayList<>()).add(task));
        long totalWait = 0;
        long tardiness = 0;
        int makespan = 0;
        Map<String, Integer> due = new HashMap<>();
        fixture.path("visitDueSec").fields().forEachRemaining(e -> due.put(e.getKey(), e.getValue().asInt()));
        for (var route : routes.entrySet()) {
            JsonNode visit = visits.get(route.getKey());
            String mobility = visit.path("mobilityProfile").asText();
            int end = visit.at("/initialObservation/atSec").asInt() + late.getOrDefault(route.getKey(), 0);
            String at = visit.at("/initialObservation/locationId").asText();
            var tasks = route.getValue();
            tasks.sort(Comparator.comparingInt(task -> times.get(task)[0]));
            for (String task : tasks) {
                if (!location.containsKey(task)) continue;
                Integer walk = travel.get(at + ">" + location.get(task) + ">" + mobility);
                int[] t = times.get(task);
                if (walk == null || t[0] < end + walk) problems.add("TRAVEL " + task);
                else totalWait += t[0] - end - walk;
                end = t[1];
                at = location.get(task);
                makespan = Math.max(makespan, t[1]);
            }
            tardiness += Math.max(0, end - due.get(route.getKey()));
        }
        // END->START precedence with lag
        for (JsonNode c : payload.path("constraints")) {
            int[] from = times.get(c.path("fromTaskId").asText());
            int[] to = times.get(c.path("toTaskId").asText());
            if (from == null || to == null) continue;
            int a = "START".equals(c.path("fromAnchor").asText()) ? from[0] : from[1];
            int b = "START".equals(c.path("toAnchor").asText()) ? to[0] : to[1];
            if (b - a < c.path("minLagSec").asInt()) problems.add("PRECEDENCE " + c.path("toTaskId").asText());
        }
        // station capacity (half-open intervals) and paused stations
        Map<String, TreeMap<Integer, Integer>> load = new HashMap<>();
        for (var e : times.entrySet()) {
            var events = load.computeIfAbsent(station.get(e.getKey()), k -> new TreeMap<>());
            events.merge(e.getValue()[0], 1, Integer::sum);
            events.merge(e.getValue()[1], -1, Integer::sum);
            for (JsonNode p : facts.path("pauses")) {
                if (p.get(0).asText().equals(station.get(e.getKey())) && p.get(1).asInt() <= e.getValue()[0]
                        && e.getValue()[0] < p.get(2).asInt()) problems.add("PAUSE " + e.getKey());
            }
        }
        for (var e : load.entrySet()) {
            int current = 0;
            for (var point : e.getValue().entrySet()) {
                current += point.getValue();
                int time = point.getKey();
                int cap = capacity.getOrDefault(e.getKey(), List.of()).stream()
                        .filter(w -> w[0] <= time && time < w[1]).mapToInt(w -> w[2]).max().orElse(0);
                if (current > cap) { problems.add("CAPACITY " + e.getKey() + "@" + time); break; }
            }
        }
        // the recorded metrics must be the ones of the executed schedule
        JsonNode metrics = record.path("metrics");
        if (problems.isEmpty() && (metrics.path("makespanSec").asInt() != makespan
                || metrics.path("totalWaitingSec").asLong() != totalWait
                || metrics.path("totalTardinessSec").asLong() != tardiness)) problems.add("METRICS");
        return problems;
    }
}
