package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V2.1 A3: P5/P6 preconditions and refusals on the integrated demo, seeded plan, no solver. The successful candidate
 * and activation run with the real solver in {@code IntegratedDemoReplanRealFlowTest}.
 */
class IntegratedDemoReplanTest {
    private static final String HASH = "c".repeat(64);

    private record Demo(IntegratedDemoService service, IntegratedDemoPlanStore bridge, PlanStore.Plan plan) {
        PlanStore.Slot first(int visit) {
            var id = IntegratedDemoPlanStoreTest.FIXTURE.visits.get(visit).exams().get(0).taskId();
            return plan.slots().stream().filter(slot -> slot.taskId().equals(id)).findFirst().orElseThrow();
        }
        long revision() { return bridge.load(bridge.sessionId()).revision(); }
        long start(PlanStore.Slot slot, String key) {
            return bridge.start(bridge.sessionId(), new PlanStore.Start(slot.taskId(), slot, slot.startSec(), plan.version(),
                    key, HASH, "test"), revision()).revision();
        }
        void complete(PlanStore.Slot slot, String key) {
            assertEquals(PlanStore.Outcome.APPLIED, bridge.complete(bridge.sessionId(), new PlanStore.Completion(slot.taskId(),
                    slot, slot.endSec(), plan.version(), key, HASH, "test"), revision()).outcome());
        }
    }

    private static Demo demo(SchedulerDemoWorker worker) {
        var store = new InMemoryPlanStore();
        var plan = IntegratedDemoPlanStoreTest.plan();
        store.activate(IntegratedDemoPlanStoreTest.SCOPE, plan, 0);
        var service = new IntegratedDemoService(IntegratedDemoPlanStoreTest.NEVER,
                new DynamicRouteAnalysis(IntegratedDemoPlanStoreTest.NEVER), worker, IntegratedDemoFixture.Cohort.COHORT_10, store);
        return new Demo(service, new IntegratedDemoPlanStore(() -> service), plan);
    }

    private static String code(Runnable call) {
        return assertThrows(V2ApiException.class, call::run).code();
    }

    private static String settled(IntegratedDemoService service) throws InterruptedException {
        for (int i = 0; i < 100 && "REPLANNING".equals(service.view().status()); i++) Thread.sleep(50);
        return service.view().status();
    }

    @Test
    void p5NeedsTheCurrentRevisionACompletionAndNoWorkInProgress() throws Exception {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            long revision = demo.revision();
            assertEquals("NOTHING_TO_REPLAN", code(() -> propose(demo, revision)));
            assertEquals("STALE_PLAN", code(() -> propose(demo, revision + 1)));
            demo.start(demo.first(0), "s-a");
            demo.start(demo.first(1), "s-b");
            demo.complete(demo.first(0), "c-a");
            // The automatic replan waits for b; P5 refuses for the same reason.
            assertEquals("ACTIVE", demo.service().view().status());
            assertEquals("WORK_IN_PROGRESS", code(() -> propose(demo, demo.revision())));
        }
    }

    @Test
    void aFailedSolveLeavesNoCandidateAndResumesTheOwedReplanState() throws Exception {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            demo.start(demo.first(0), "s-a");
            demo.complete(demo.first(0), "c-a");
            assertEquals("REPLAN_FAILED", settled(demo.service()));
            var failure = assertThrows(V2ApiException.class, () -> demo.service().proposeReplan(demo.revision()));
            assertEquals(422, failure.status());
            assertEquals("REPLAN_FAILED", demo.service().view().status(), "P5 never changes guidance");
            assertEquals("CANDIDATE_NOT_FOUND", code(() -> demo.service().activateCandidate("SYN-none", demo.revision())));
            assertEquals("SYN-A", demo.bridge().load(demo.bridge().sessionId()).active().version());
        }
    }

    @Test
    void p6WithoutACandidateIsNotFoundAndChangesNothing() {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            long revision = demo.revision();
            assertEquals("CANDIDATE_NOT_FOUND", code(() -> demo.service().activateCandidate("SYN-A", revision)));
            assertEquals(revision, demo.revision());
        }
    }

    private static void propose(Demo demo, long revision) {
        try {
            demo.service().proposeReplan(revision);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
