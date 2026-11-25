
package com.healthcheckassistant.v2.scheduling.demo;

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
        var adapter = adapter("dynamic_analysis.py");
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
            demo.complete(code);
            assertEquals("CODE_ALREADY_USED", assertThrows(V2ApiException.class, () -> demo.complete(code)).code());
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
                demo.complete(demo.check("P001", next.stationId(), updated.planVersion()).code1());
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
        var real = adapter("dynamic_analysis.py");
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
            demo.complete(demo.check("P001", initial.assignments().get(0).stationId(), initial.planVersion()).code1());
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
        return new IntegratedDemoService(adapter("strategy.py"), new DynamicRouteAnalysis(dynamic), worker);
    }

    private static SolverAdapter adapter(String script) {
        return SchedulerDemoConfiguration.adapter(script, System.getProperty("scheduler.dynamic.python"),
                java.nio.file.Path.of("../scheduler-offline").toAbsolutePath().normalize().toString(), null);
    }
}
