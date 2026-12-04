package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V2.1 F1: concurrent work in the synthetic demo is recorded on one monotonic simulated session clock, so completing
 * concurrent tasks in any order still gives the replan a consistent history (before F1, completing the later-ending
 * task first made the replan input invalid and the demo stopped at REPLAN_FAILED).
 *
 * <p>No solver runs here: {@link Capture} records the replan request the solver would get (it is only reached after
 * the Java-side input checks pass) and then reports the solver unavailable. Synthetic data only.
 */
class IntegratedDemoSimulatedClockTest {
    private static final String SCOPE = IntegratedDemoPlanStoreTest.SCOPE;
    private static final String HASH = "c".repeat(64);
    private static final IntegratedDemoFixture FIXTURE = IntegratedDemoPlanStoreTest.FIXTURE;
    private static final ObjectMapper JSON = new ObjectMapper();
    /** First-task start per visit: visits 0–2 overlap (concurrent work); visit 3 starts much later. */
    private static final int[] OFFSETS = {60, 90, 120, 1_000, 3_000, 3_500, 4_000, 4_500, 5_000, 5_500};

    /** Records each replan request the solver receives, then reports the solver unavailable. */
    static final class Capture implements SolverAdapter {
        final List<JsonNode> requests = new CopyOnWriteArrayList<>();

        @Override
        public byte[] solve(byte[] input, Duration budget) throws Unavailable, IOException {
            requests.add(JSON.readTree(input));
            throw new Unavailable();
        }
    }

    /** Each visit's tasks 300 s apart, 120 s long, at {@link #OFFSETS}; one valid offering per task. */
    static PlanStore.Plan plan() {
        var offerings = FIXTURE.initial.input().path("payload").path("offerings");
        var slots = new ArrayList<PlanStore.Slot>();
        for (int v = 0; v < FIXTURE.visits.size(); v++) {
            int at = OFFSETS[v];
            for (var exam : FIXTURE.visits.get(v).exams()) {
                String examDef = FIXTURE.initial.tasks().get(exam.taskId()).path("examDefId").asText();
                String offering = null;
                for (var row : offerings) if (examDef.equals(row.path("examDefId").asText())) offering = row.path("offeringId").asText();
                assertNotNull(offering, "fixture offering for " + examDef);
                slots.add(new PlanStore.Slot(exam.taskId(), offering, at, at + 120));
                at += 300;
            }
        }
        return new PlanStore.Plan("SYN-F1", null, "RUN-F1", "OPTIMAL", "PASSED", slots);
    }

    private record Demo(IntegratedDemoService service, IntegratedDemoPlanStore bridge, InMemoryPlanStore store,
                        PlanStore.Plan plan, Capture solver) {
        PlanStore.Slot slot(int visit, int index) {
            String id = FIXTURE.visits.get(visit).exams().get(index).taskId();
            return plan.slots().stream().filter(slot -> slot.taskId().equals(id)).findFirst().orElseThrow();
        }
        String session() { return bridge.sessionId(); }
        long revision() { return bridge.load(session()).revision(); }
        PlanStore.Result start(PlanStore.Slot slot, String key) {
            return bridge.start(session(), new PlanStore.Start(slot.taskId(), slot, slot.startSec(), plan.version(), key,
                    HASH, "test"), revision());
        }
        PlanStore.Result complete(PlanStore.Slot slot, String key) {
            return bridge.complete(session(), new PlanStore.Completion(slot.taskId(), slot, slot.endSec(), plan.version(),
                    key, HASH, "test"), revision());
        }
        PlanStore.Done done(PlanStore.Slot slot) {
            return bridge.load(session()).completed().stream().filter(row -> row.taskId().equals(slot.taskId()))
                    .findFirst().orElseThrow();
        }
        PlanStore.Start open(PlanStore.Slot slot) {
            return bridge.load(session()).inProgress().stream().filter(row -> row.taskId().equals(slot.taskId()))
                    .findFirst().orElseThrow();
        }
    }

    private static Demo demo(SchedulerDemoWorker worker) {
        return demo(worker, new InMemoryPlanStore(), true);
    }

    private static Demo demo(SchedulerDemoWorker worker, InMemoryPlanStore store, boolean activate) {
        var plan = plan();
        if (activate) store.activate(SCOPE, plan, 0);
        var solver = new Capture();
        var service = new IntegratedDemoService(solver, new DynamicRouteAnalysis(solver), worker,
                IntegratedDemoFixture.Cohort.COHORT_10, store);
        return new Demo(service, new IntegratedDemoPlanStore(() -> service), store, plan, solver);
    }

    private static String settled(IntegratedDemoService service) throws InterruptedException {
        for (int i = 0; i < 200 && "REPLANNING".equals(service.view().status()); i++) Thread.sleep(50);
        return service.view().status();
    }

    private static void applied(PlanStore.Result result) {
        assertEquals(PlanStore.Outcome.APPLIED, result.outcome(), result::toString);
    }

    /** The replan request the solver received: its observations are all at or before the cutoff. */
    private static JsonNode assertConsistentReplanInput(Demo demo) {
        assertEquals(1, demo.solver().requests.size(), "the replan passed the Java input checks and reached the solver");
        var facts = demo.solver().requests.get(0).at("/payload/facts");
        assertTrue(facts.isObject(), "replan request carries facts");
        int cutoff = facts.path("replanAtSec").asInt();
        for (var row : facts.at("/observations/tasks")) {
            assertTrue(row.path("observedAtSec").asInt() <= cutoff, row::toString);
            assertTrue(row.path("actualEndSec").asInt() <= row.path("observedAtSec").asInt(), row::toString);
            assertTrue(row.path("actualStartSec").asInt() < row.path("actualEndSec").asInt(), row::toString);
            // The history is exactly what the store recorded, never the planned times.
            var done = demo.bridge().load(demo.session()).completed().stream()
                    .filter(event -> event.taskId().equals(row.path("taskId").asText())).findFirst().orElseThrow();
            assertEquals(done.start().startedSec(), row.path("actualStartSec").asInt());
            assertEquals(done.completion().completedSec(), row.path("actualEndSec").asInt());
        }
        for (var row : facts.at("/observations/visits")) {
            assertTrue(row.path("observedAtSec").asInt() <= cutoff, row::toString);
        }
        assertNotEquals("INPUT_INVALID", demo.service().view().errorCode());
        return facts;
    }

    @Test
    void completionsInPlannedEndOrderKeepThePlannedTimes() throws InterruptedException {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var a = demo.slot(0, 0);
            var b = demo.slot(1, 0);
            applied(demo.start(a, "s-a"));
            applied(demo.start(b, "s-b"));
            applied(demo.complete(a, "c-a"));
            applied(demo.complete(b, "c-b"));
            assertEquals(a.startSec(), demo.done(a).start().startedSec());
            assertEquals(a.endSec(), demo.done(a).completion().completedSec());
            assertEquals(b.startSec(), demo.done(b).start().startedSec());
            assertEquals(b.endSec(), demo.done(b).completion().completedSec());
            assertEquals(b.endSec(), demo.service().simulatedNowSec());
            settled(demo.service());
            assertEquals(b.endSec(), assertConsistentReplanInput(demo).path("replanAtSec").asInt());
        }
    }

    @Test
    void reverseOrderCompletionsNeverMoveTheClockBackAndTheReplanInputStaysValid() throws InterruptedException {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var a = demo.slot(0, 0); // ends first in the plan
            var b = demo.slot(1, 0); // ends later in the plan
            assertTrue(a.endSec() < b.endSec());
            applied(demo.start(a, "s-a"));
            applied(demo.start(b, "s-b"));
            applied(demo.complete(b, "c-b"));
            // Before F1 the earlier-planned completion was recorded at its planned end, before b's completion.
            assertEquals("ACTIVE", demo.service().view().status());
            assertTrue(demo.service().replanWaiting(), "replan waits for the work still in progress");
            applied(demo.complete(a, "c-a"));
            int first = demo.done(b).completion().completedSec();
            int second = demo.done(a).completion().completedSec();
            assertEquals(b.endSec(), first);
            assertTrue(second >= first, "the session clock never moves back");
            assertEquals(a.startSec(), demo.done(a).start().startedSec(), "the recorded start is kept");
            settled(demo.service());
            assertEquals(second, assertConsistentReplanInput(demo).path("replanAtSec").asInt());
        }
    }

    @Test
    void threeVisitsCompletingInterleavedKeepOneOrderedTimeline() throws InterruptedException {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var a = demo.slot(0, 0);
            var b = demo.slot(1, 0);
            var c = demo.slot(2, 0);
            applied(demo.start(a, "s-a"));
            applied(demo.start(b, "s-b"));
            applied(demo.start(c, "s-c"));
            var order = List.of(b, c, a);
            int previous = 0;
            for (var slot : order) {
                applied(demo.complete(slot, "c-" + slot.taskId()));
                int at = demo.done(slot).completion().completedSec();
                assertTrue(at >= previous, "completion " + slot.taskId() + " at " + at + " after " + previous);
                assertTrue(at > demo.done(slot).start().startedSec());
                previous = at;
            }
            assertEquals(previous, demo.service().simulatedNowSec());
            assertEquals(3, demo.service().view().completedCount());
            settled(demo.service());
            assertConsistentReplanInput(demo);
        }
    }

    @Test
    void aStartAfterALaterEventIsRecordedAtTheSessionClockAndKeepsItsDuration() throws InterruptedException {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var a = demo.slot(0, 0);
            var b = demo.slot(1, 0);
            var c = demo.slot(2, 0); // planned to start before b's completion is recorded
            applied(demo.start(a, "s-a"));
            applied(demo.start(b, "s-b"));
            applied(demo.complete(b, "c-b"));
            int clock = demo.service().simulatedNowSec();
            assertTrue(c.startSec() < clock);
            applied(demo.start(c, "s-c"));
            assertEquals(clock, demo.open(c).startedSec(), "not recorded before the completion already recorded");
            applied(demo.complete(a, "c-a"));
            applied(demo.complete(c, "c-c"));
            var done = demo.done(c);
            assertEquals(done.start().startedSec() + (c.endSec() - c.startSec()), done.completion().completedSec(),
                    "a delayed start keeps the planned duration");
            settled(demo.service());
            assertConsistentReplanInput(demo);
        }
    }

    @Test
    void aSuccessorStartRespectsTheHardPrecedenceLagFromTheRecordedCompletion() {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var a = demo.slot(0, 0);
            var next = demo.slot(0, 1);
            var late = demo.slot(3, 0); // starts far later: moves the session clock forward
            int lag = 0;
            for (var rule : FIXTURE.initial.input().path("payload").path("constraints")) {
                if (rule.path("fromTaskId").asText().equals(a.taskId()) && rule.path("toTaskId").asText().equals(next.taskId()))
                    lag = rule.path("minLagSec").asInt();
            }
            assertTrue(lag > 0, "fixture has a precedence rule between the visit's first two tasks");
            applied(demo.start(a, "s-a"));
            applied(demo.start(late, "s-late")); // keeps the replan waiting, so guidance stays active
            applied(demo.complete(a, "c-a"));
            int end = demo.done(a).completion().completedSec();
            assertTrue(end + lag > next.startSec(), "the recorded completion is later than the plan assumed");
            applied(demo.start(next, "s-next"));
            assertEquals(end + lag, demo.open(next).startedSec());
        }
    }

    @Test
    void repeatedCompletionsAndOldRevisionsLeaveTheRecordedHistoryUnchanged() throws InterruptedException {
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker);
            var a = demo.slot(0, 0);
            var b = demo.slot(1, 0);
            applied(demo.start(a, "s-a"));
            applied(demo.start(b, "s-b"));
            long old = demo.revision();
            applied(demo.complete(b, "c-b"));
            var recorded = demo.done(b);
            // A replay answers REPLAYED; a new key ALREADY_COMPLETED; an old revision STALE_PLAN. Nothing is rewritten.
            assertEquals(PlanStore.Outcome.REPLAYED, demo.complete(b, "c-b").outcome());
            assertEquals(PlanStore.Outcome.ALREADY_COMPLETED, demo.complete(b, "c-b2").outcome());
            assertEquals(PlanStore.Outcome.STALE_PLAN, demo.bridge().complete(demo.session(), new PlanStore.Completion(
                    a.taskId(), a, a.endSec(), demo.plan().version(), "c-a-old", HASH, "test"), old).outcome());
            assertEquals(recorded, demo.done(b));
            applied(demo.complete(a, "c-a"));
            settled(demo.service());
            assertEquals(recorded, demo.done(b), "a later completion and the replan keep the recorded history");
        }
    }

    @Test
    void aRestartResumesTheSessionClockFromTheRecordedEvents() {
        var store = new InMemoryPlanStore();
        int clock;
        try (var worker = new SchedulerDemoWorker()) {
            var demo = demo(worker, store, true);
            applied(demo.start(demo.slot(0, 0), "s-a"));
            applied(demo.start(demo.slot(3, 0), "s-late"));
            clock = demo.service().simulatedNowSec();
            assertEquals(demo.slot(3, 0).startSec(), clock);
        }
        try (var worker = new SchedulerDemoWorker()) {
            var restarted = demo(worker, store, false);
            assertEquals(clock, restarted.service().simulatedNowSec());
            var early = restarted.slot(1, 0);
            assertTrue(early.startSec() < clock);
            assertEquals(clock, restarted.bridge().simulatedActualSec(restarted.session(), early, true).orElseThrow());
        }
    }
}
