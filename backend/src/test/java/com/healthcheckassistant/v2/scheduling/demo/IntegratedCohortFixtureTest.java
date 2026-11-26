package com.healthcheckassistant.v2.scheduling.demo;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Solver-free checks of the bundled integrated cohorts and their explicit ceilings. */
class IntegratedCohortFixtureTest {
    @Test
    void hundredVisitCohortHasFiveToEightRequiredExamsAndOneDeclinedOptional() {
        var fixture = new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.SCALE_100);
        assertEquals(100, fixture.visits.size());
        assertEquals(100, fixture.visits.stream().map(IntegratedDemoFixture.Visit::patientId).distinct().count());
        assertEquals("SYNTHETIC", fixture.initial.input().at("/payload/dataClass").asText());
        var sizes = new HashSet<Integer>();
        for (var visit : fixture.visits) {
            int count = visit.exams().size();
            assertTrue(count >= 5 && count <= 8, visit.id());
            sizes.add(count);
            assertEquals(1, visit.declined().size(), visit.id());
            var exams = visit.exams().stream().map(IntegratedDemoFixture.ExamEntry::examId).collect(Collectors.toSet());
            assertEquals(count, exams.size(), "an exam appears once per visit");
            assertFalse(exams.contains(visit.declined().get(0).examId()));
            assertTrue(exams.containsAll(java.util.List.of("E001", "E002", "E003", "E004")), "core exams");
        }
        assertEquals(java.util.Set.of(5, 6, 7, 8), sizes, "different exam packages");
        assertEquals(fixture.visits.stream().mapToInt(visit -> visit.exams().size()).sum(), fixture.selectedCount);
        assertEquals(632, fixture.selectedCount);
        assertEquals(90, fixture.initialWallSec);
    }

    @Test
    void stationsAreSharedWithCapacitySmallerThanTheirDemand() {
        var fixture = new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.SCALE_100);
        var payload = fixture.initial.input().path("payload");
        var demand = new HashMap<String, Integer>();
        for (var task : payload.path("tasks")) {
            if ("SELECTED".equals(task.path("selectionDecision").asText())) {
                demand.merge(task.path("examDefId").asText(), 1, Integer::sum);
            }
        }
        var capacity = new HashMap<String, Integer>();
        for (int i = 0; i < payload.path("offerings").size(); i++) {
            var offer = payload.path("offerings").path(i);
            var window = payload.path("capacityWindows").path(i);
            assertEquals(offer.path("checkpointId"), window.path("checkpointId"));
            capacity.merge(offer.path("examDefId").asText(), window.path("capacity").asInt(), Integer::sum);
        }
        assertEquals(12, fixture.stations().size());
        for (Map.Entry<String, Integer> entry : demand.entrySet()) {
            assertTrue(capacity.get(entry.getKey()) * 10 < entry.getValue(), "shared exam " + entry.getKey());
        }
        assertEquals(3, fixture.stations().stream().filter(station -> station.name().startsWith("合成抽血站")).count());
    }

    @Test
    void everyScaleLoadsAndTheOriginalCohortsAreUnchanged() {
        for (var size : IntegratedDemoFixture.Cohort.values()) {
            var fixture = new IntegratedDemoFixture(size);
            assertEquals(size.visits, fixture.visits.size(), size.name());
        }
        assertEquals(39, new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.COHORT_10).selectedCount);
        assertEquals(3, new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.SINGLE).selectedCount);
        assertEquals("合成抽血站", new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.COHORT_10).stations().get(0).name());
    }

    @Test
    void demoSizeIsAnExplicitChoice() {
        assertEquals(IntegratedDemoFixture.Cohort.SCALE_100, IntegratedDemoFixture.Cohort.forDemo(100));
        assertEquals(IntegratedDemoFixture.Cohort.COHORT_10, IntegratedDemoFixture.Cohort.forDemo(10));
        assertThrows(IllegalArgumentException.class, () -> IntegratedDemoFixture.Cohort.forDemo(101));
        assertThrows(IllegalArgumentException.class, () -> IntegratedDemoFixture.Cohort.forDemo(0));
    }

    @Test
    void analysisCatalogKeepsItsFiftyVisitCeiling() {
        assertThrows(IllegalStateException.class,
                () -> DemoScenarioCatalog.load("integrated-scale-100", "x", "x"));
        assertThrows(IllegalStateException.class,
                () -> DemoScenarioCatalog.load("integrated-scale-100", "x", "x",
                        new DemoScenarioCatalog.Limits(DemoScenarioCatalog.Limits.INTEGRATED.maxBytes(), 99, 800, 1_000, 90)));
        assertThrows(IllegalStateException.class,
                () -> DemoScenarioCatalog.load("integrated-scale-100", "x", "x",
                        new DemoScenarioCatalog.Limits(DemoScenarioCatalog.Limits.INTEGRATED.maxBytes(), 100, 800, 1_000, 89)));
        assertEquals(100, DemoScenarioCatalog.load("integrated-scale-100", "x", "x",
                DemoScenarioCatalog.Limits.INTEGRATED).visits().size());
    }

    @Test
    void solverBudgetsAreBoundedByTheFixtureAndAFixedMargin() {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = new IntegratedDemoService((raw, timeout) -> { throw new java.util.concurrent.TimeoutException(); },
                    new com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis(
                            (raw, timeout) -> { throw new java.util.concurrent.TimeoutException(); }),
                    worker, IntegratedDemoFixture.Cohort.SCALE_100);
            assertEquals(java.time.Duration.ofSeconds(105), demo.initialBudget());
            assertEquals(java.time.Duration.ofSeconds(25), demo.replanBudget());
            var view = demo.view();
            assertEquals(632, view.totalCount());
            assertEquals(100, view.patients().size());
            assertEquals("SYNTHETIC", view.dataClass());
            assertEquals("NOT_PUBLISHED", view.publicationStatus());
        }
    }
}
