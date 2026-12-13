
package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Duration;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
class IntegratedDemoTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void checkedInitialPlanAndRealReplanShareOneEventAndOneVersion() throws Exception {
        var rawInputs = new java.util.concurrent.CopyOnWriteArrayList<byte[]>();
        var adapter = adapter(SchedulerTestEngine.dynamicAnalysis());
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker, (raw, timeout) -> {
                rawInputs.add(raw);
                return adapter.solve(raw, timeout);
            });
            var initial = apply(demo);
            assertEquals(0, initial.completedCount());
            assertEquals(3, initial.assignments().size());
            var first = initial.assignments().get(0);
            assertFalse(demo.check("P001", "S999", initial.planVersion()).allowed());
            assertEquals("STALE_PLAN", assertThrows(V2ApiException.class,
                    () -> demo.check("P001", first.stationId(), "expired")).code());
            var code = demo.check("P001", first.stationId(), initial.planVersion()).code1();
            assertNotNull(code);
            demo.complete(code, "P001", first.stationId(), initial.planVersion());
            assertEquals("CODE_ALREADY_USED", assertThrows(V2ApiException.class, () -> demo.complete(code, "P001", first.stationId(), initial.planVersion())).code());
            var updated = await(demo, view -> !"REPLANNING".equals(view.status()));
            assertEquals("ACTIVE", updated.status(), updated.errorCode());
            assertEquals("NOT_PUBLISHED", updated.publicationStatus());
            assertEquals("SYNTHETIC", updated.dataClass());
            assertEquals(1, updated.completedCount());
            assertNotEquals(initial.planVersion(), updated.planVersion());
            assertEquals(2, updated.assignments().size());
            assertTrue(updated.assignments().stream().noneMatch(row -> row.taskId().equals(first.taskId())));
            assertTrue(updated.assignments().get(0).startSec() > initial.assignments().get(1).startSec());
            assertEquals(1, rawInputs.size());
            var input = JSON.readTree(rawInputs.get(0));
            assertEquals(first.taskId(), input.at("/payload/facts/observations/tasks/0/taskId").asText());
            assertEquals(first.endSec() + 15, input.at("/payload/facts/replanAtSec").asInt());
            assertEquals(first.offeringId(), input.at("/payload/baseline/assignments/0/offeringId").asText());

            while (!updated.assignments().isEmpty()) {
                var next = updated.assignments().get(0);
                demo.complete(demo.check("P001", next.stationId(), updated.planVersion()).code1(),
                        "P001", next.stationId(), updated.planVersion());
                updated = await(demo, view -> !"REPLANNING".equals(view.status()));
            }
            assertEquals("COMPLETE", updated.status());
            assertEquals(3, updated.completedCount());
            assertEquals(2, rawInputs.size());
            assertEquals(3, JSON.readTree(rawInputs.get(1)).at("/payload/baseline/assignments").size());
        }
    }

    @Test
    void rejectedAndUnavailableSolverPreserveCompletionAndHideStaleAssignments() throws Exception {
        var real = adapter(SchedulerTestEngine.dynamicAnalysis());
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker, (bytes, timeout) -> {
                int attempt = attempts.getAndIncrement();
                if (attempt == 0) {
                    var reply = JSON.readTree(real.solve(bytes, timeout));
                    ((ObjectNode) reply.at("/proposal/assignments/0")).put("startSec", 0);
                    return JSON.writeValueAsBytes(reply);
                }
                if (attempt == 1) throw new SolverAdapter.Unavailable();
                return real.solve(bytes, timeout);
            });
            var initial = apply(demo);
            String station = initial.assignments().get(0).stationId();
            demo.complete(demo.check("P001", station, initial.planVersion()).code1(),
                    "P001", station, initial.planVersion());
            var rejected = await(demo, view -> "REPLAN_FAILED".equals(view.status()));
            assertEquals("CHECK_FAILED", rejected.errorCode());
            assertEquals(1, rejected.completedCount());
            assertEquals(initial.planVersion(), rejected.planVersion());
            assertTrue(rejected.assignments().isEmpty());
            demo.retry();
            var unavailable = await(demo, view -> "REPLAN_FAILED".equals(view.status()));
            assertEquals("SOLVER_ERROR", unavailable.errorCode());
            assertEquals(1, unavailable.completedCount());
            assertTrue(unavailable.assignments().isEmpty());
            demo.retry();
            var recovered = await(demo, view -> !"REPLANNING".equals(view.status()));
            assertEquals("ACTIVE", recovered.status(), recovered.errorCode());
            assertEquals(1, recovered.completedCount());
            assertNotEquals(initial.planVersion(), recovered.planVersion());
            assertEquals(2, recovered.assignments().size());
        }
    }

    @Test
    void cohortFixtureContainsTenDistinctVisitsWithThreeToFiveSelectedTasks() {
        var scenario = DemoScenarioCatalog.load("integrated-cohort-10", "Synthetic", "Synthetic");
        assertEquals(10, scenario.visits().size());
        var byVisit = scenario.tasks().values().stream().collect(java.util.stream.Collectors.groupingBy(
                row -> row.path("visitId").asText(), java.util.stream.Collectors.counting()));
        assertEquals(scenario.visits().keySet(), byVisit.keySet());
        assertEquals(java.util.Set.of(3L, 4L, 5L), new java.util.HashSet<>(byVisit.values()));
    }

    @Test
    void cohortReplansTwiceWithoutMixingPatientsAndKeepsEventsOnTimeout() throws Exception {
        var requests = new java.util.concurrent.CopyOnWriteArrayList<byte[]>();
        var solver = adapter(SchedulerTestEngine.dynamicAnalysis());
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var worker = new SchedulerDemoWorker()) {
            var demo = new IntegratedDemoService(adapter(SchedulerTestEngine.strategy()), new DynamicRouteAnalysis((raw, timeout) -> {
                requests.add(raw);
                if (calls.incrementAndGet() == 2) throw new java.util.concurrent.TimeoutException();
                return solver.solve(raw, timeout);
            }), worker, true);
            long started = System.nanoTime();
            demo.initial();
            var candidate = await(demo, view -> !"INITIAL_RUNNING".equals(view.status()));
            assertEquals("INITIAL_READY", candidate.status(), candidate::toString);
            assertEquals(39, candidate.candidate().size());
            printRun("initial", candidate, started);
            var plan = demo.apply(candidate.candidateVersion());
            assertEquals(10, plan.patients().size());
            assertSharedCapacity(plan, 10);
            var a = plan.assignments().get(0);
            var b = plan.assignments().stream().filter(row -> !row.patientId().equals(a.patientId())).findFirst().orElseThrow();
            assertFalse(demo.check(a.patientId(), "S999", plan.planVersion()).allowed());
            var aCode = demo.check(a.patientId(), a.stationId(), plan.planVersion()).code1();
            var bCode = demo.check(b.patientId(), b.stationId(), plan.planVersion()).code1();
            assertNotNull(aCode);
            assertNotNull(bCode);
            assertNotEquals(aCode, bCode);
            assertEquals("CONFIRMATION_MISMATCH", assertThrows(V2ApiException.class,
                    () -> demo.complete(aCode, b.patientId(), b.stationId(), plan.planVersion())).code());
            assertEquals("CONFIRMATION_MISMATCH", assertThrows(V2ApiException.class,
                    () -> demo.complete(aCode, a.patientId(), "S999", plan.planVersion())).code());
            assertEquals(0, demo.view().completedCount());
            started = System.nanoTime();
            demo.complete(aCode, a.patientId(), a.stationId(), plan.planVersion());
            assertEquals("CODE_ALREADY_USED", assertThrows(V2ApiException.class,
                    () -> demo.complete(aCode, a.patientId(), a.stationId(), plan.planVersion())).code());
            var afterA = await(demo, view -> !"REPLANNING".equals(view.status()));
            assertEquals("ACTIVE", afterA.status(), afterA::toString);
            printRun("replan-A", afterA, started);
            assertNotEquals(plan.planVersion(), afterA.planVersion());
            assertEquals(0, afterA.patients().stream().filter(row -> row.patientId().equals(b.patientId()))
                    .findFirst().orElseThrow().completedCount());
            assertEquals(java.util.Set.of(a.patientId()), completedPatients(afterA));
            assertSharedCapacity(afterA, a.stationId().equals("S001") ? 9 : 10);
            var facts = JSON.readTree(requests.get(0)).at("/payload/facts");
            assertEquals(10, facts.path("visits").size());
            assertEquals(10, facts.at("/observations/visits").size());
            assertEquals(39, facts.path("tasks").size());
            assertEquals(a.taskId(), facts.at("/observations/tasks/0/taskId").asText());
            assertEquals("STALE_PLAN", assertThrows(V2ApiException.class,
                    () -> demo.complete(bCode, b.patientId(), b.stationId(), plan.planVersion())).code());
            var nextB = afterA.assignments().stream().filter(row -> row.patientId().equals(b.patientId())).findFirst().orElseThrow();
            var freshB = demo.check(nextB.patientId(), nextB.stationId(), afterA.planVersion()).code1();
            assertNotNull(freshB);
            demo.complete(freshB, nextB.patientId(), nextB.stationId(), afterA.planVersion());
            var failed = await(demo, view -> !"REPLANNING".equals(view.status()));
            assertEquals("REPLAN_FAILED", failed.status(), failed::toString);
            assertEquals("SOLVER_TIMEOUT", failed.errorCode());
            assertEquals(afterA.planVersion(), failed.planVersion());
            assertEquals(java.util.Set.of(a.patientId(), b.patientId()), completedPatients(failed));
            assertEquals(2, failed.completedCount());
            assertTrue(failed.assignments().isEmpty());
            started = System.nanoTime();
            demo.retry();
            var afterB = await(demo, view -> !"REPLANNING".equals(view.status()));
            assertEquals("ACTIVE", afterB.status(), afterB::toString);
            printRun("replan-B-retry", afterB, started);
            assertEquals(failed.completed(), afterB.completed());
            assertNotEquals(afterA.planVersion(), afterB.planVersion());
            assertEquals(37, afterB.assignments().size());
            assertEquals(2, JSON.readTree(requests.get(2)).at("/payload/facts/observations/tasks").size());
            assertSharedCapacity(afterB, 10 - (a.stationId().equals("S001") ? 1 : 0)
                    - (nextB.stationId().equals("S001") ? 1 : 0));
        }
    }

    private static void assertSharedCapacity(IntegratedDemoService.View view, int count) {
        var slots = view.assignments().stream().filter(row -> row.stationId().equals("S001")).toList();
        assertEquals(count, slots.size());
        for (int i = 1; i < slots.size(); i++) assertTrue(slots.get(i - 1).endSec() <= slots.get(i).startSec());
        assertEquals("PASSED", view.javaValidation());
    }

    private static java.util.Set<String> completedPatients(IntegratedDemoService.View view) {
        return view.completed().stream().map(row -> row.assignment().patientId())
                .collect(java.util.stream.Collectors.toSet());
    }

    private static void printRun(String step, IntegratedDemoService.View view, long started) {
        System.out.printf(java.util.Locale.ROOT, "Cohort %s: %s, Java %s, %.3f s end-to-end%n", step,
                view.solverStatus(), view.javaValidation(), (System.nanoTime() - started) / 1_000_000_000.0);
    }

    private static IntegratedDemoService.View apply(IntegratedDemoService demo) throws Exception {
        demo.initial();
        var candidate = await(demo, view -> !"INITIAL_RUNNING".equals(view.status()));
        assertEquals("INITIAL_READY", candidate.status(), candidate.errorCode());
        assertEquals(3, candidate.candidate().size());
        assertTrue(candidate.assignments().isEmpty());
        assertEquals("STALE_PLAN", assertThrows(V2ApiException.class, () -> demo.apply("expired")).code());
        demo.apply(candidate.candidateVersion());
        return demo.view();
    }

    private static IntegratedDemoService.View await(IntegratedDemoService demo,
                                                     Predicate<IntegratedDemoService.View> ready) throws Exception {
        long limit = System.nanoTime() + Duration.ofSeconds(18).toNanos();
        var view = demo.view();
        while (!ready.test(view) && System.nanoTime() < limit) {
            Thread.sleep(20);
            view = demo.view();
        }
        assertTrue(ready.test(view), view::toString);
        return view;
    }

    private static IntegratedDemoService demo(SchedulerDemoWorker worker, SolverAdapter dynamic) {
        return new IntegratedDemoService(adapter(SchedulerTestEngine.strategy()), new DynamicRouteAnalysis(dynamic), worker);
    }

    private static SolverAdapter adapter(String script) {
        return SchedulerDemoConfiguration.adapter(script, System.getProperty("scheduler.dynamic.python"),
                java.nio.file.Path.of("../scheduler-offline").toAbsolutePath().normalize().toString(), null);
    }
}
