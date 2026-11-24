package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class SchedulerDemoServiceTest {
    @Test void deduplicatesAndBoundsActiveWorkAndKeepsJobsPrivate() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var service = new SchedulerDemoService(new DemoScenarioCatalog(), (input, timeout) -> {
            started.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS));
            throw new TimeoutException();
        }, Duration.ofMinutes(1))) {
            var job = service.submit("demo", "three-visits", "MIN_MAKESPAN");
            assertTrue(started.await(3, TimeUnit.SECONDS));
            assertEquals(job.id(), service.submit("demo", "three-visits", "MIN_MAKESPAN").id());
            assertEquals(429, assertThrows(com.healthcheckassistant.v2.common.V2ApiException.class,
                    () -> service.submit("demo", "three-visits", "MIN_TOTAL_TARDINESS")).status());
            assertEquals(404, assertThrows(com.healthcheckassistant.v2.common.V2ApiException.class,
                    () -> service.get("other", job.id())).status());
            release.countDown();
            var reply = await(service, job.id()).results().get(0);
            assertEquals("TIMEOUT", reply.solverStatus());
            assertEquals("NOT_PUBLISHED", reply.publicationStatus());
            assertNull(reply.metrics());
            assertTrue(reply.byStation().isEmpty());
            assertTrue(reply.byVisit().isEmpty());
        }
    }

    @Test void malformedSolverResponseNeverBecomesAnAssignment() throws Exception {
        try (var service = new SchedulerDemoService(new DemoScenarioCatalog(),
                (input, timeout) -> "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                Duration.ofMinutes(1))) {
            var job = service.submit("demo", "three-visits", "MIN_MAKESPAN");
            var result = await(service, job.id()).results().get(0);
            assertEquals("CHECK_FAILED", result.solverStatus());
            assertEquals("REJECTED", result.javaValidation());
            assertTrue(result.byVisit().isEmpty());
        }
    }

    @Test void unavailableSubprocessIsReportedWithoutSchedule() throws Exception {
        try (var service = new SchedulerDemoService(new DemoScenarioCatalog(),
                (input, timeout) -> { throw new SolverAdapter.Unavailable(); }, Duration.ofMinutes(1))) {
            var result = await(service, service.submit("demo", "three-visits", "MIN_MAKESPAN").id()).results().get(0);
            assertEquals("SOLVER_ERROR", result.solverStatus());
            assertEquals("SOLVER_UNAVAILABLE", result.errorCode());
            assertNull(result.metrics());
            assertTrue(result.byStation().isEmpty());
        }
    }

    static SchedulerDemoService.Job await(SchedulerDemoService service, String jobId) throws Exception {
        long stop = System.nanoTime() + TimeUnit.SECONDS.toNanos(55);
        SchedulerDemoService.Job state;
        while ((state = service.get("demo", jobId)).status().equals("RUNNING") && System.nanoTime() < stop) {
            Thread.sleep(20);
        }
        assertEquals("COMPLETED", state.status());
        return state;
    }
}
