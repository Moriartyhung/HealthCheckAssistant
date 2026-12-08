package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V2.1 U2: the progress shown during initial solves and replans is the job's real phase, with server times and a
 * server-computed elapsed time. Synthetic fixture; the solver is a stub that blocks or fails (no Python).
 */
class IntegratedDemoProgressTest {
    private static final String HASH = "d".repeat(64);

    /** A server clock the test moves by hand. */
    static final class TestClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-02T12:00:00Z"));
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
        void advance(Duration by) { now.updateAndGet(at -> at.plus(by)); }
    }

    private static IntegratedDemoService.ProgressView progress(IntegratedDemoService demo) { return demo.view().progress(); }

    private static void await(IntegratedDemoService demo, String phase) throws InterruptedException {
        for (int i = 0; i < 200 && (progress(demo) == null || !phase.equals(progress(demo).phase())); i++) Thread.sleep(20);
        assertEquals(phase, progress(demo).phase());
    }

    @Test
    void anInitialSolveShowsItsRealPhaseAndServerElapsedTimeThenItsFailure() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        SolverAdapter blocking = (raw, timeout) -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            throw new SolverAdapter.Unavailable();
        };
        var clock = new TestClock();
        try (var worker = new SchedulerDemoWorker()) {
            var demo = new IntegratedDemoService(blocking, new DynamicRouteAnalysis(blocking), worker,
                    IntegratedDemoFixture.Cohort.COHORT_10, new InMemoryPlanStore());
            demo.clock(clock);
            assertNull(progress(demo), "no job yet");

            var started = demo.initial();
            assertEquals("INITIAL", started.progress().kind());
            assertEquals("2026-12-02T12:00:00Z", started.progress().startedAt());
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            await(demo, "SOLVING");
            clock.advance(Duration.ofMillis(4_250));
            var running = progress(demo);
            assertEquals(4_250, running.elapsedMs(), "server now minus server start");
            assertEquals("2026-12-02T12:00:04.250Z", running.serverTime());
            assertNull(running.finishedAt());
            assertNull(running.javaValidation());
            assertEquals("INITIAL_RUNNING", demo.view().status());

            release.countDown();
            await(demo, "FAILED");
            var failed = progress(demo);
            assertEquals("2026-12-02T12:00:04.250Z", failed.finishedAt());
            assertEquals("SOLVER_ERROR", failed.outcome());
            assertEquals("INITIAL_FAILED", demo.view().status());
            clock.advance(Duration.ofMinutes(1));
            assertEquals(4_250, progress(demo).elapsedMs(), "a finished job keeps its elapsed time");
            assertEquals(progress(demo), demo.patient(IntegratedDemoPlanStoreTest.FIXTURE.visits.get(0).patientId()).progress(),
                    "Patient App and Web see the same job");
            assertEquals(progress(demo), demo.station(IntegratedDemoPlanStoreTest.FIXTURE.stations().get(0).id()).progress());
        }
    }

    @Test
    void anAutomaticReplanAndAP5CandidateEachReportTheirOwnJob() throws Exception {
        var clock = new TestClock();
        try (var worker = new SchedulerDemoWorker()) {
            var store = new InMemoryPlanStore();
            var plan = IntegratedDemoPlanStoreTest.plan();
            store.activate(IntegratedDemoPlanStoreTest.SCOPE, plan, 0);
            var demo = new IntegratedDemoService(IntegratedDemoPlanStoreTest.NEVER,
                    new DynamicRouteAnalysis(IntegratedDemoPlanStoreTest.NEVER), worker, IntegratedDemoFixture.Cohort.COHORT_10, store);
            demo.clock(clock);
            var bridge = new IntegratedDemoPlanStore(() -> demo);
            String session = bridge.sessionId();
            var slot = plan.slots().stream().filter(row -> row.taskId()
                    .equals(IntegratedDemoPlanStoreTest.FIXTURE.visits.get(0).exams().get(0).taskId())).findFirst().orElseThrow();
            long revision = bridge.start(session, new PlanStore.Start(slot.taskId(), slot, slot.startSec(), plan.version(), "s",
                    HASH, "test"), store.load(IntegratedDemoPlanStoreTest.SCOPE).revision()).revision();
            bridge.complete(session, new PlanStore.Completion(slot.taskId(), slot, slot.endSec(), plan.version(), "c", HASH, "test"), revision);

            await(demo, "FAILED");
            assertEquals("REPLAN", progress(demo).kind());
            assertNotNull(progress(demo).outcome());
            assertEquals("REPLAN_FAILED", demo.view().status());

            clock.advance(Duration.ofSeconds(30));
            assertThrows(com.healthcheckassistant.v2.common.V2ApiException.class,
                    () -> demo.proposeReplan(store.load(IntegratedDemoPlanStoreTest.SCOPE).revision()));
            var candidate = progress(demo);
            assertEquals("CANDIDATE", candidate.kind());
            assertEquals("FAILED", candidate.phase());
            assertEquals("2026-12-02T12:00:30Z", candidate.startedAt(), "a new job replaces the previous one");
        }
    }
}
