package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;

import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Both demo modes share a single non-queued solving slot. */
final class SchedulerDemoWorker implements AutoCloseable {
    private final java.util.concurrent.ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "scheduler-demo");
        thread.setDaemon(true);
        return thread;
    });
    private boolean busy;

    synchronized void start(Runnable task) {
        if (busy) throw new V2ApiException(429, "SCHEDULER_BUSY", "目前已有排程求解工作");
        busy = true;
        try {
            executor.execute(task);
        } catch (RejectedExecutionException failure) {
            busy = false;
            throw new V2ApiException(503, "SOLVER_UNAVAILABLE", "本機排程求解暫不可用");
        }
    }

    /** Called once, under the owning service's lock, when its terminal result is stored. */
    synchronized void finish() { busy = false; }

    @Override public void close() { executor.shutdownNow(); }
}
