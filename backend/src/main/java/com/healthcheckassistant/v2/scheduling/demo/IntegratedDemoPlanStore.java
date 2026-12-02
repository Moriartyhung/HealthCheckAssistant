package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;

/**
 * V2.1 A2: the integrated demo's state as the plan-store API (P1–P4) sees it, in the synthetic demo mode of
 * {@link com.healthcheckassistant.v2.security.PlanStoreApiMode}.
 *
 * <p>Reads come from the same store the demo writes. Commands go through the demo service, never straight into the
 * store, so P2/P3 and WS1/WS2 share one state: the same plan version, the same revision, the same completions and the
 * same automatic replan after a completion. The session id is the fixture's session; any other id is unknown.
 *
 * <p>Activation is not offered here: plans are still applied through the demo's own flow (P6 is A3).
 *
 * <p>The demo service is resolved on first use, so creating this bean never starts the demo.
 */
public final class IntegratedDemoPlanStore implements PlanStore {
    private final Supplier<IntegratedDemoService> service;

    IntegratedDemoPlanStore(Supplier<IntegratedDemoService> service) {
        this.service = Objects.requireNonNull(service);
    }

    private IntegratedDemoService demo() { return service.get(); }

    /** The fixture session served by the demo. */
    public String sessionId() { return demo().sessionId(); }

    /** The fixture epoch; actual times are simulated on this timeline (see {@link #simulatedActualSec}). */
    public OffsetDateTime startsAt() { return demo().epoch(); }

    public Optional<String> sessionOfTask(String taskId) {
        var demo = demo();
        return demo.ownsTask(taskId) ? Optional.of(demo.sessionId()) : Optional.empty();
    }

    /** The demo has no device clock: commands record the same simulated times as WS2. */
    public OptionalInt simulatedActualSec(String sessionId, PlanStore.Slot slot, boolean start) {
        var demo = demo();
        return demo.sessionId().equals(sessionId) ? OptionalInt.of(demo.simulatedSec(slot, start)) : OptionalInt.empty();
    }

    @Override
    public State load(String scope) {
        var demo = demo();
        return demo.sessionId().equals(scope) ? demo.storedState() : State.empty();
    }

    @Override
    public long activate(String scope, Plan plan, long expectedRevision) {
        throw new UnsupportedOperationException("Plans are applied through the integrated demo flow");
    }

    @Override
    public Result start(String scope, Start start, long expectedRevision) {
        var demo = demo();
        return demo.sessionId().equals(scope) ? demo.apiStart(start, expectedRevision)
                : new Result(Outcome.STALE_PLAN, 0);
    }

    @Override
    public Result complete(String scope, Completion completion, long expectedRevision) {
        var demo = demo();
        return demo.sessionId().equals(scope) ? demo.apiComplete(completion, expectedRevision)
                : new Result(Outcome.STALE_PLAN, 0);
    }
}
