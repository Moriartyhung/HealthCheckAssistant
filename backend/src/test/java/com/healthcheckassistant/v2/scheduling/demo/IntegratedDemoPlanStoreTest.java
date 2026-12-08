package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V2.1 A2: the plan-store commands (P2/P3) go through the integrated demo, so they and WS1/WS2 share one state.
 * Seeded plan, no solver (a replan fails fast with the solver unavailable); synthetic data only.
 */
class IntegratedDemoPlanStoreTest {
    static final String SCOPE = "integrated-demo:COHORT_10";
    static final SolverAdapter NEVER = (raw, timeout) -> { throw new SolverAdapter.Unavailable(); };
    private static final String HASH = "b".repeat(64);
    static final IntegratedDemoFixture FIXTURE = new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.COHORT_10);

    /** One valid offering per selected task; each visit's tasks in order, visits far apart. */
    static PlanStore.Plan plan() {
        var offerings = FIXTURE.initial.input().path("payload").path("offerings");
        var slots = new ArrayList<PlanStore.Slot>();
        for (int v = 0; v < FIXTURE.visits.size(); v++) {
            int at = 60 + v * 2_000;
            for (var exam : FIXTURE.visits.get(v).exams()) {
                String examDef = FIXTURE.initial.tasks().get(exam.taskId()).path("examDefId").asText();
                String offering = null;
                for (var row : offerings) if (examDef.equals(row.path("examDefId").asText())) offering = row.path("offeringId").asText();
                assertNotNull(offering, "fixture offering for " + examDef);
                slots.add(new PlanStore.Slot(exam.taskId(), offering, at, at + 120));
                at += 300;
            }
        }
        return new PlanStore.Plan("SYN-A", null, "RUN-A", "OPTIMAL", "PASSED", slots);
    }

    private record Demo(IntegratedDemoService service, IntegratedDemoPlanStore bridge, PlanStore.Plan plan, long revision) {
        /** The visit's planned slots in order. */
        List<PlanStore.Slot> visit(int index) {
            var ids = FIXTURE.visits.get(index).exams().stream().map(IntegratedDemoFixture.ExamEntry::taskId).toList();
            return plan.slots().stream().filter(slot -> ids.contains(slot.taskId())).toList();
        }
        String session() { return bridge.sessionId(); }
        PlanStore.Result start(PlanStore.Slot slot, String key, long revision) {
            return bridge.start(session(), new PlanStore.Start(slot.taskId(), slot, slot.startSec(), plan.version(), key, HASH, "test"), revision);
        }
        PlanStore.Result complete(PlanStore.Slot slot, String key, long revision) {
            return bridge.complete(session(), new PlanStore.Completion(slot.taskId(), slot, slot.endSec(), plan.version(), key, HASH, "test"), revision);
        }
        long revisionNow() { return bridge.load(session()).revision(); }
    }

    private static Demo demo(SchedulerDemoWorker worker) {
        var store = new InMemoryPlanStore();
        var plan = plan();
        long revision = store.activate(SCOPE, plan, 0);
        var service = new IntegratedDemoService(NEVER, new DynamicRouteAnalysis(NEVER), worker,
                IntegratedDemoFixture.Cohort.COHORT_10, store);
        return new Demo(service, new IntegratedDemoPlanStore(() -> service), plan, revision);
    }

    private static String settled(IntegratedDemoService service) throws InterruptedException {
        for (int i = 0; i < 100 && "REPLANNING".equals(service.view().status()); i++) Thread.sleep(50);
        return service.view().status();
    }

    @Test
    void exposesTheDemoSessionTasksStateAndSimulatedTimes() {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var first = demo.visit(0).get(0);
            assertEquals(FIXTURE.sessionId, demo.session());
            assertEquals(FIXTURE.epoch, demo.bridge().startsAt());
            var state = demo.bridge().load(demo.session());
            assertEquals(demo.revision(), state.revision());
            assertEquals("SYN-A", state.active().version());
            assertEquals(PlanStore.State.empty(), demo.bridge().load("1"));
            assertEquals(demo.session(), demo.bridge().sessionOfTask(first.taskId()).orElseThrow());
            assertTrue(demo.bridge().sessionOfTask("1").isEmpty());
            // Same simulated timeline as WS2 (cohort): start at the planned start, completion at the planned end.
            assertEquals(OptionalInt.of(first.startSec()), demo.bridge().simulatedActualSec(demo.session(), first, true));
            assertEquals(OptionalInt.of(first.endSec()), demo.bridge().simulatedActualSec(demo.session(), first, false));
            assertTrue(demo.bridge().simulatedActualSec("1", first, true).isEmpty());
            assertThrows(UnsupportedOperationException.class, () -> demo.bridge().activate(demo.session(), demo.plan(), demo.revision()));
        }
    }

    @Test
    void startAndCompleteUpdateTheDemoLikeWs2AndReplayIdempotently() throws InterruptedException {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var first = demo.visit(0).get(0);
            var second = demo.visit(0).get(1);
            long revision = demo.revision();

            // Only the visit's next planned task may start; a stale revision is refused by the store.
            assertEquals(PlanStore.Outcome.STALE_PLAN, demo.start(second, "s-2", revision).outcome());
            assertEquals(PlanStore.Outcome.STALE_PLAN, demo.start(first, "s-1", revision - 1).outcome());
            var started = demo.start(first, "s-1", revision);
            assertEquals(PlanStore.Outcome.APPLIED, started.outcome());
            assertEquals(revision + 1, started.revision());
            assertEquals(PlanStore.Outcome.REPLAYED, demo.start(first, "s-1", revision).outcome());
            assertEquals(PlanStore.Outcome.KEY_REUSED, demo.start(second, "s-1", started.revision()).outcome());
            assertEquals(PlanStore.Outcome.KEY_REUSED, demo.complete(first, "s-1", started.revision()).outcome());
            assertEquals(PlanStore.Outcome.ALREADY_STARTED, demo.start(first, "s-1b", started.revision()).outcome());
            assertEquals(1, demo.bridge().load(demo.session()).inProgress().size());
            assertEquals("ACTIVE", demo.service().view().status());
            assertEquals(0, demo.service().view().completedCount());

            var done = demo.complete(first, "c-1", started.revision());
            assertEquals(PlanStore.Outcome.APPLIED, done.outcome());
            assertEquals(started.revision() + 1, demo.revisionNow());
            // The demo itself saw the completion: count, completed list and the automatic replan (no solver here).
            var view = demo.service().view();
            assertEquals(1, view.completedCount());
            assertEquals(first.taskId(), view.completed().get(0).assignment().taskId());
            assertEquals(first.endSec(), view.completed().get(0).completedSec());
            assertEquals("REPLAN_FAILED", settled(demo.service()));
            var patient = demo.service().patient("P001");
            assertEquals("FAILED_PLAN_RETAINED", patient.nextStationStatus());
            assertEquals(demo.plan().version(), patient.planVersion());
            assertFalse(patient.guidanceAvailable());
            // Replays still answer from the store; new work waits for active guidance.
            assertEquals(PlanStore.Outcome.REPLAYED, demo.complete(first, "c-1", started.revision()).outcome());
            assertEquals(PlanStore.Outcome.STALE_PLAN, demo.start(second, "s-2", demo.revisionNow()).outcome());
        }
    }

    @Test
    void aReplanWaitsWhileOtherWorkIsInProgress() throws InterruptedException {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var a = demo.visit(0).get(0);
            var b = demo.visit(1).get(0);
            long revision = demo.start(a, "s-a", demo.revision()).revision();
            revision = demo.start(b, "s-b", revision).revision();
            revision = demo.complete(a, "c-a", revision).revision();
            // b is still in progress: no replan yet, guidance stays on the verified plan.
            assertEquals("ACTIVE", demo.service().view().status());
            assertTrue(demo.service().replanWaiting());
            assertEquals("WAITING_FOR_REPLAN", demo.service().patient("P001").nextStationStatus());
            assertEquals(1, demo.service().view().completedCount());
            // Completing the last in-progress task starts the owed replan.
            assertEquals(PlanStore.Outcome.APPLIED, demo.complete(b, "c-b", revision).outcome());
            assertFalse(demo.service().replanWaiting());
            assertEquals(2, demo.service().view().completedCount());
            assertEquals("REPLAN_FAILED", settled(demo.service()));
        }
    }

    @Test
    void otherSessionsAreUnknown() {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var first = demo.visit(0).get(0);
            assertEquals(PlanStore.Outcome.STALE_PLAN, demo.bridge().start("1",
                    new PlanStore.Start(first.taskId(), first, first.startSec(), "SYN-A", "k", HASH, "test"), demo.revision()).outcome());
            assertEquals(0, demo.bridge().load(demo.session()).inProgress().size());
        }
    }
}
