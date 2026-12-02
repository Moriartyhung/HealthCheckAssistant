package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

record SchedulingAnalyticsMetrics(long totalWaitingSec, BigDecimal averageWaitingSec, long maxWaitingSec,
                                  long makespanSec, BigDecimal averageVisitDurationSec, long totalTravelSec,
                                  BigDecimal averageTravelSec, long totalTardinessSec, int tardyVisits,
                                  Map<String, BigDecimal> stationUtilizationPercent) {
    private record Edge(String from, String to, String mobility) {}

    /** Computes common measures only after the assignment set has passed Java verification. */
    static SchedulingAnalyticsMetrics calculate(JsonNode payload, JsonNode due, JsonNode assignments) {
        var visits = index(payload.get("visits"), "visitId");
        var candidates = index(payload.get("candidates"), "candidateId");
        var travel = new HashMap<Edge, Long>();
        for (var row : payload.get("travelEdges")) {
            travel.put(new Edge(text(row, "fromLocationId"), text(row, "toLocationId"),
                    text(row, "mobilityProfile")), sec(row, "selectedSec"));
        }
        var available = new TreeMap<String, BigInteger>();
        payload.path("stations").forEach(row -> available.put(text(row, "checkpointId"), BigInteger.ZERO));
        for (var row : payload.get("capacityWindows")) {
            var amount = BigInteger.valueOf(sec(row, "endSec") - sec(row, "startSec"))
                    .multiply(row.get("capacity").bigIntegerValue());
            available.merge(text(row, "checkpointId"), amount, BigInteger::add);
        }
        var occupied = new HashMap<String, BigInteger>();
        var routes = new HashMap<String, List<JsonNode>>();
        for (var row : assignments) {
            routes.computeIfAbsent(text(row, "visitId"), ignored -> new ArrayList<>()).add(row);
            long duration = sec(row, "endSec") - sec(row, "startSec");
            var demand = candidates.get(text(row, "candidateId")).get("resourceDemand").bigIntegerValue();
            occupied.merge(text(row, "checkpointId"), demand.multiply(BigInteger.valueOf(duration)), BigInteger::add);
        }

        long waiting = 0, longestWait = 0, finish = 0, visitDuration = 0, moving = 0, tardiness = 0;
        int tardy = 0;
        for (var entry : routes.entrySet()) {
            var visit = visits.get(entry.getKey());
            var observation = visit.get("initialObservation");
            var route = entry.getValue();
            route.sort(Comparator.comparingLong(row -> sec(row, "startSec")));
            long arrival = sec(observation, "atSec");
            long end = arrival;
            long visitWait = 0;
            String location = text(observation, "locationId");
            for (var row : route) {
                String next = text(row, "locationId");
                long move = travel.get(new Edge(location, next, text(visit, "mobilityProfile")));
                moving += move;
                visitWait += sec(row, "startSec") - end - move;
                end = sec(row, "endSec");
                location = next;
            }
            waiting += visitWait;
            longestWait = Math.max(longestWait, visitWait);
            finish = Math.max(finish, end);
            visitDuration += end - arrival;
            long late = Math.max(0, end - sec(due, entry.getKey()));
            tardiness += late;
            if (late > 0) tardy++;
        }

        var utilization = new TreeMap<String, BigDecimal>();
        available.forEach((station, capacity) -> {
            var load = new BigDecimal(occupied.getOrDefault(station, BigInteger.ZERO));
            utilization.put(station, capacity.signum() == 0 ? null
                    : load.movePointRight(2).divide(new BigDecimal(capacity), 3, RoundingMode.HALF_UP));
        });
        return new SchedulingAnalyticsMetrics(waiting, ratio(waiting, routes.size()), longestWait, finish,
                ratio(visitDuration, routes.size()), moving, ratio(moving, routes.size()), tardiness, tardy,
                java.util.Collections.unmodifiableMap(utilization));
    }

    long score(String strategy) {
        return switch (strategy) {
            case "MIN_TOTAL_WAITING_TIME" -> totalWaitingSec;
            case "MIN_MAKESPAN" -> makespanSec;
            case "MIN_MAX_WAITING_TIME" -> maxWaitingSec;
            case "MIN_TOTAL_TARDINESS" -> totalTardinessSec;
            default -> throw new IllegalArgumentException("Unsupported analytics strategy");
        };
    }

    static BigDecimal improvementPercent(BigDecimal baseline, BigDecimal candidate) {
        if (baseline.signum() == 0) return null;
        return baseline.subtract(candidate).movePointRight(2).divide(baseline, 3, RoundingMode.HALF_UP);
    }

    private static BigDecimal ratio(long numerator, long denominator) {
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 3, RoundingMode.HALF_UP);
    }

    private static Map<String, JsonNode> index(JsonNode rows, String key) {
        var values = new HashMap<String, JsonNode>();
        rows.forEach(row -> values.put(text(row, key), row));
        return values;
    }

    private static long sec(JsonNode row, String field) { return row.get(field).longValue(); }
    private static String text(JsonNode row, String field) { return row.get(field).textValue(); }
}
