package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.AnalyticsBaselineVerifier;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class SchedulingAnalyticsTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void commonMetricsUseArrivalTravelDemandAndCapacityWindows() throws Exception {
        var payload = JSON.readTree("""
                {"visits":[{"visitId":"v","mobilityProfile":"WALK","initialObservation":{"atSec":3,"locationId":"entry"}}],
                 "travelEdges":[{"fromLocationId":"entry","toLocationId":"room","mobilityProfile":"WALK","selectedSec":2},
                                {"fromLocationId":"room","toLocationId":"room","mobilityProfile":"WALK","selectedSec":0}],
                 "stations":[{"checkpointId":"closed"}],
                 "candidates":[{"candidateId":"a","resourceDemand":2},{"candidateId":"b","resourceDemand":1}],
                 "capacityWindows":[{"checkpointId":"s","capacity":2,"startSec":0,"endSec":10},
                                    {"checkpointId":"s","capacity":1,"startSec":10,"endSec":20},
                                    {"checkpointId":"idle","capacity":1,"startSec":0,"endSec":10}]}
                """);
        var assignments = JSON.readTree("""
                [{"visitId":"v","candidateId":"b","locationId":"room","checkpointId":"s","startSec":13,"endSec":18},
                 {"visitId":"v","candidateId":"a","locationId":"room","checkpointId":"s","startSec":6,"endSec":10}]
                """);
        var metrics = SchedulingAnalyticsMetrics.calculate(payload, JSON.readTree("{\"v\":15}"), assignments);
        assertEquals(4, metrics.totalWaitingSec());
        assertEquals(new BigDecimal("4.000"), metrics.averageWaitingSec());
        assertEquals(4, metrics.maxWaitingSec());
        assertEquals(18, metrics.makespanSec());
        assertEquals(new BigDecimal("15.000"), metrics.averageVisitDurationSec());
        assertEquals(2, metrics.totalTravelSec());
        assertEquals(new BigDecimal("2.000"), metrics.averageTravelSec());
        assertEquals(3, metrics.totalTardinessSec());
        assertEquals(1, metrics.tardyVisits());
        assertEquals(new BigDecimal("43.333"), metrics.stationUtilizationPercent().get("s"));
        assertEquals(new BigDecimal("0.000"), metrics.stationUtilizationPercent().get("idle"));
        assertTrue(metrics.stationUtilizationPercent().containsKey("closed"));
        assertNull(metrics.stationUtilizationPercent().get("closed"));
        ((ArrayNode) payload.get("capacityWindows")).remove(1);
        ((ObjectNode) payload.at("/capacityWindows/0"))
                .put("capacity", 9_007_199_254_740_991L).put("endSec", 10_000);
        ((ObjectNode) payload.at("/candidates/0"))
                .put("resourceDemand", 9_007_199_254_740_991L);
        var largeCapacity = SchedulingAnalyticsMetrics.calculate(payload, JSON.readTree("{\"v\":15}"), assignments);
        assertEquals(new BigDecimal("0.040"), largeCapacity.stationUtilizationPercent().get("s"));
        assertEquals(new BigDecimal("-25.000"), SchedulingAnalyticsMetrics.improvementPercent(
                BigDecimal.valueOf(4), BigDecimal.valueOf(5)));
        assertNull(SchedulingAnalyticsMetrics.improvementPercent(BigDecimal.ZERO, BigDecimal.ZERO));
    }

    @Test void baselineMissingSelectedTasksIsRejectedByTheJavaCore() throws Exception {
        var scenario = DemoScenarioCatalog.load("integrated-scale-010", "10", "test");
        var proposal = JSON.createObjectNode().put("status", "COMPLETE")
                .put("inputHash", scenario.evidence().inputHash());
        proposal.putArray("assignments");
        proposal.putArray("unassignedTaskIds");
        var omissions = proposal.putArray("omissions");
        for (var task : scenario.input().at("/payload/tasks")) {
            String decision = task.path("selectionDecision").asText();
            if (!"SELECTED".equals(decision)) {
                omissions.addObject().put("taskId", task.path("taskId").asText())
                        .put("reason", "OPTIONAL_" + decision);
            }
        }
        assertEquals("ASSIGNMENT_COVERAGE",
                AnalyticsBaselineVerifier.validate(scenario.input(), proposal).code());
    }

    @Test void baselineOmissionMustContainTaskAndReason() {
        var scenario = DemoScenarioCatalog.load("integrated-scale-010", "10", "test");
        var proposal = JSON.createObjectNode().put("status", "COMPLETE")
                .put("inputHash", scenario.evidence().inputHash());
        proposal.putArray("assignments");
        proposal.putArray("unassignedTaskIds");
        proposal.putArray("omissions").addObject();
        assertEquals("INVALID_BASELINE", AnalyticsBaselineVerifier.validate(scenario.input(), proposal).code());
    }
}
