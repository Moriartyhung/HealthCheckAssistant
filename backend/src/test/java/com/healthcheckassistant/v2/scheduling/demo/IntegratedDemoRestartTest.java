package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** A new service on the same {@link PlanStore} resumes the applied plan and completions (simulated restart). */
class IntegratedDemoRestartTest {
    private static final String SCOPE = "integrated-demo:SINGLE";
    private static final SolverAdapter NEVER = (raw, timeout) -> { throw new SolverAdapter.Unavailable(); };
    private static final String HASH = "a".repeat(64);

    private static IntegratedDemoService service(SchedulerDemoWorker worker, PlanStore store) {
        return new IntegratedDemoService(NEVER, new DynamicRouteAnalysis(NEVER), worker,
                IntegratedDemoFixture.Cohort.SINGLE, store);
    }

    /** A plan over every selected task of the single-visit fixture, one valid offering each. */
    private static PlanStore.Plan plan(String version, String parent) {
        var fixture = new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.SINGLE);
        var offerings = fixture.initial.input().path("payload").path("offerings");
        var slots = new ArrayList<PlanStore.Slot>();
        int at = 60;
        for (var exam : fixture.visits.get(0).exams()) {
            String examDef = fixture.initial.tasks().get(exam.taskId()).path("examDefId").asText();
            String offering = null;
            for (var row : offerings) if (examDef.equals(row.path("examDefId").asText())) offering = row.path("offeringId").asText();
            assertNotNull(offering, "fixture offering for " + examDef);
            slots.add(new PlanStore.Slot(exam.taskId(), offering, at, at + 120));
            at += 300;
        }
        return new PlanStore.Plan(version, parent, "RUN-" + version, "OPTIMAL", "PASSED", slots);
    }

    /** Records an actual start and completion of slot {@code index}; returns the new revision. */
    private static long execute(PlanStore store, PlanStore.Plan plan, int index, String key, long revision) {
        var slot = plan.slots().get(index);
        revision = store.start(SCOPE, new PlanStore.Start(slot.taskId(), slot, slot.startSec(), plan.version(), key + "#S",
                HASH, "test"), revision).revision();
        var result = store.complete(SCOPE, new PlanStore.Completion(slot.taskId(), slot, slot.endSec(), plan.version(), key,
                HASH, "test"), revision);
        assertEquals(PlanStore.Outcome.APPLIED, result.outcome());
        return result.revision();
    }

    @Test
    void emptyStoreStartsANewSession() {
        try (var worker = new SchedulerDemoWorker()) {
            var view = service(worker, new InMemoryPlanStore()).view();
            assertEquals("NEW", view.status());
            assertNull(view.planVersion());
            assertEquals(0, view.completedCount());
        }
    }

    @Test
    void restoresTheReplannedPlanAndItsCompletions() {
        var store = new InMemoryPlanStore();
        var first = plan("SYN-A", null);
        long revision = store.activate(SCOPE, first, 0);
        revision = execute(store, first, 0, "code-1", revision);
        var slots = new ArrayList<>(first.slots());
        var moved = slots.get(1);
        slots.set(1, new PlanStore.Slot(moved.taskId(), moved.offeringId(), moved.startSec() + 30, moved.endSec() + 30));
        var second = new PlanStore.Plan("SYN-B", "SYN-A", "RUN-B", "FEASIBLE", "PASSED", slots);
        store.activate(SCOPE, second, revision);

        try (var worker = new SchedulerDemoWorker()) {
            var view = service(worker, store).view();
            assertEquals("ACTIVE", view.status(), view.errorCode());
            assertEquals("SYN-B", view.planVersion());
            assertEquals("FEASIBLE", view.solverStatus());
            assertEquals(1, view.completedCount());
            assertEquals(first.slots().get(0).taskId(), view.completed().get(0).assignment().taskId());
            assertEquals(slots.size() - 1, view.assignments().size());
            assertTrue(view.assignments().stream().noneMatch(row -> row.taskId().equals(first.slots().get(0).taskId())));
            assertEquals(moved.startSec() + 30, view.assignments().get(0).startSec());
            assertEquals("SYNTHETIC", view.dataClass());
            assertEquals("NOT_PUBLISHED", view.publicationStatus());
        }
    }

    @Test
    void aCompletionWithoutItsReplanPausesGuidanceUntilRetried() {
        var store = new InMemoryPlanStore();
        var plan = plan("SYN-A", null);
        long revision = store.activate(SCOPE, plan, 0);
        execute(store, plan, 0, "code-1", revision);

        try (var worker = new SchedulerDemoWorker()) {
            var demo = service(worker, store);
            var view = demo.view();
            assertEquals("REPLAN_FAILED", view.status());
            assertEquals("REPLAN_INTERRUPTED", view.errorCode());
            assertEquals(1, view.completedCount());
            assertTrue(view.assignments().isEmpty(), "no stale guidance after an interrupted replan");
            var patient = demo.patient("P001");
            assertFalse(patient.guidanceAvailable());
            assertNull(patient.next());
            assertEquals("PLAN_NOT_ACTIVE", assertThrows(V2ApiException.class,
                    () -> demo.check("P001", "S001", "SYN-A")).code());
        }
    }

    private static IntegratedDemoService v23(SchedulerDemoWorker worker, PlanStore store) {
        return new IntegratedDemoService(NEVER, new DynamicRouteAnalysis(NEVER), worker, IntegratedDemoFixture.Cohort.SINGLE,
                store, NEVER, null, 1, SchedulerEngine.V23, 1);
    }

    @Test
    void v23OnTimeCompletionAfterThePlanDoesNotPauseGuidanceAfterARestart() {
        var store = new InMemoryPlanStore();
        var plan = plan("SYN-A", null);
        long revision = store.activate(SCOPE, plan, 0);
        execute(store, plan, 0, "code-1", revision);   // completed exactly at its planned end: V2.3 kept the plan

        try (var worker = new SchedulerDemoWorker()) {
            var demo = v23(worker, store);
            var view = demo.view();
            assertEquals("ACTIVE", view.status(), "an on-time completion owes no replan under V2.3");
            assertEquals("SYN-A", view.planVersion());
            assertFalse(demo.storedState().replanPending(), "the kept plan covers the on-time completion");
            assertEquals(1, demo.storedState().planBasis());
        }
    }

    @Test
    void v23LateCompletionAfterThePlanStillOwesTheReplanAfterARestart() {
        var store = new InMemoryPlanStore();
        var plan = plan("SYN-A", null);
        long revision = store.activate(SCOPE, plan, 0);
        var slot = plan.slots().get(0);
        revision = store.start(SCOPE, new PlanStore.Start(slot.taskId(), slot, slot.startSec(), plan.version(), "late#S",
                HASH, "test"), revision).revision();
        store.complete(SCOPE, new PlanStore.Completion(slot.taskId(), slot,
                slot.endSec() + IntegratedDemoService.V23_REPLAN_THRESHOLD_SEC, plan.version(), "late", HASH, "test"), revision);

        try (var worker = new SchedulerDemoWorker()) {
            var view = v23(worker, store).view();
            assertEquals("REPLAN_FAILED", view.status());
            assertEquals("REPLAN_INTERRUPTED", view.errorCode());
        }
    }

    @Test
    void anOpenStartStaysPendingAndKeepsGuidance() {
        var store = new InMemoryPlanStore();
        var plan = plan("SYN-A", null);
        long revision = store.activate(SCOPE, plan, 0);
        var slot = plan.slots().get(0);
        store.start(SCOPE, new PlanStore.Start(slot.taskId(), slot, slot.startSec(), plan.version(), "code-1#S", HASH, "test"), revision);
        try (var worker = new SchedulerDemoWorker()) {
            var view = service(worker, store).view();
            assertEquals("ACTIVE", view.status(), view.errorCode());
            assertEquals(0, view.completedCount());
            assertEquals(slot.taskId(), view.assignments().get(0).taskId());
        }
    }

    @Test
    void refusedHistoryStopsTheServiceFromStarting() {
        var broken = new PlanStore() {
            @Override public State load(String scope) { throw new PlanStore.Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING"); }
            @Override public long activate(String scope, Plan plan, long expectedRevision) { throw new UnsupportedOperationException(); }
            @Override public Result start(String scope, Start start, long expectedRevision) { throw new UnsupportedOperationException(); }
            @Override public Result complete(String scope, Completion completion, long expectedRevision) { throw new UnsupportedOperationException(); }
        };
        try (var worker = new SchedulerDemoWorker()) {
            assertEquals("EXECUTION_HISTORY_MISSING", assertThrows(PlanStore.Refused.class, () -> service(worker, broken)).issue());
        }
    }

    @Test
    void refusesAStoredPlanTheFixtureDoesNotContain() {
        var store = new InMemoryPlanStore();
        var plan = plan("SYN-A", null);
        var slots = new ArrayList<>(plan.slots());
        var last = slots.get(slots.size() - 1);
        slots.set(slots.size() - 1, new PlanStore.Slot("UNKNOWN-TASK", last.offeringId(), last.startSec(), last.endSec()));
        store.activate(SCOPE, new PlanStore.Plan("SYN-X", null, "RUN-X", "OPTIMAL", "PASSED", slots), 0);
        try (var worker = new SchedulerDemoWorker()) {
            assertThrows(IllegalStateException.class, () -> service(worker, store));
        }
        var other = new InMemoryPlanStore();
        var offering = new ArrayList<>(plan.slots());
        var first = offering.get(0);
        offering.set(0, new PlanStore.Slot(first.taskId(), "999999", first.startSec(), first.endSec()));
        other.activate(SCOPE, new PlanStore.Plan("SYN-Y", null, "RUN-Y", "OPTIMAL", "PASSED", offering), 0);
        try (var worker = new SchedulerDemoWorker()) {
            assertThrows(IllegalStateException.class, () -> service(worker, other));
        }
    }

    @Test
    void sessionsOfDifferentSizesDoNotShareState() {
        var store = new InMemoryPlanStore();
        store.activate(SCOPE, plan("SYN-A", null), 0);
        assertNull(store.load("integrated-demo:COHORT_10").active());
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void realSolveSurvivesARestartAndRejectsTheUsedCode() throws Exception {
        var store = new InMemoryPlanStore();
        String version;
        String code;
        String station;
        List<IntegratedDemoService.Assignment> remaining;
        try (var worker = new SchedulerDemoWorker()) {
            var demo = new IntegratedDemoService(adapter(SchedulerTestEngine.strategy()), new DynamicRouteAnalysis(adapter(SchedulerTestEngine.dynamicAnalysis())),
                    worker, IntegratedDemoFixture.Cohort.SINGLE, store);
            demo.initial();
            var candidate = await(demo, view -> !"INITIAL_RUNNING".equals(view.status()));
            assertEquals("INITIAL_READY", candidate.status(), candidate.errorCode());
            var plan = demo.apply(candidate.candidateVersion());
            var first = plan.assignments().get(0);
            station = first.stationId();
            code = demo.check("P001", station, plan.planVersion()).code1();
            demo.complete(code, "P001", station, plan.planVersion());
            var replanned = await(demo, view -> !"REPLANNING".equals(view.status()));
            assertEquals("ACTIVE", replanned.status(), replanned.errorCode());
            version = replanned.planVersion();
            remaining = replanned.assignments();
        }
        try (var worker = new SchedulerDemoWorker()) {
            var restarted = new IntegratedDemoService(NEVER, new DynamicRouteAnalysis(NEVER), worker,
                    IntegratedDemoFixture.Cohort.SINGLE, store);
            var view = restarted.view();
            assertEquals("ACTIVE", view.status());
            assertEquals(version, view.planVersion());
            assertEquals(1, view.completedCount());
            assertEquals(remaining, view.assignments());
            String used = code;
            String at = station;
            assertEquals("CODE_ALREADY_USED", assertThrows(V2ApiException.class,
                    () -> restarted.complete(used, "P001", at, version)).code());
        }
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

    private static SolverAdapter adapter(String script) {
        return SchedulerDemoConfiguration.adapter(script, System.getProperty("scheduler.dynamic.python"),
                java.nio.file.Path.of("../scheduler-offline").toAbsolutePath().normalize().toString(), null);
    }
}
