package com.healthcheckassistant.v2.scheduling.persistence;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.Outcome;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Rules every {@link PlanStore} must follow. Session 1 owns tasks 101-103 in every implementation. */
public abstract class PlanStoreContract {
    protected static final String SCOPE = "1";
    protected static final String HASH_A = "a".repeat(64);
    protected static final String HASH_B = "b".repeat(64);
    protected static final PlanStore.Slot S101 = new PlanStore.Slot("101", "11", 60, 180);
    protected static final PlanStore.Slot S102 = new PlanStore.Slot("102", "12", 240, 360);
    protected static final PlanStore.Slot S103 = new PlanStore.Slot("103", "11", 420, 540);
    protected static final PlanStore.Plan V1 = new PlanStore.Plan("SYN-V1", null, "RUN-1", "OPTIMAL", "PASSED", List.of(S101, S102, S103));

    /** A fresh store; {@link #reopen()} returns another instance over the same durable state (a restart). */
    protected abstract PlanStore store();

    protected abstract PlanStore reopen();

    protected static PlanStore.Start start(PlanStore.Slot slot, int at, String key, String hash) {
        return new PlanStore.Start(slot.taskId(), slot, at, "SYN-V1", key, hash, "staff-01");
    }

    protected static PlanStore.Completion completion(PlanStore.Slot slot, int at, String key, String hash) {
        return new PlanStore.Completion(slot.taskId(), slot, at, "SYN-V1", key, hash, "staff-01");
    }

    @Test
    public void anUnwrittenSessionHasNoPlan() {
        var state = store().load(SCOPE);
        assertEquals(0, state.revision());
        assertNull(state.active());
        assertTrue(state.completed().isEmpty());
        assertTrue(state.inProgress().isEmpty());
        assertFalse(state.replanPending());
    }

    @Test
    public void activatedPlanSurvivesARestart() {
        assertEquals(1, store().activate(SCOPE, V1, 0));
        var state = reopen().load(SCOPE);
        assertEquals(1, state.revision());
        assertEquals(V1, state.active());
        assertFalse(state.replanPending());
    }

    @Test
    public void activationRequiresTheCurrentRevisionAndParent() {
        var store = store();
        assertThrows(PlanStore.Stale.class, () -> store.activate(SCOPE, V1, 3));
        store.activate(SCOPE, V1, 0);
        var orphan = new PlanStore.Plan("SYN-V2", "SYN-OTHER", "RUN-2", "FEASIBLE", "PASSED", List.of(S101));
        assertThrows(PlanStore.Stale.class, () -> store.activate(SCOPE, orphan, 1));
        var root = new PlanStore.Plan("SYN-V2", null, "RUN-2", "FEASIBLE", "PASSED", List.of(S101));
        assertThrows(PlanStore.Stale.class, () -> store.activate(SCOPE, root, 1), "second root plan");
        assertEquals(V1, store.load(SCOPE).active());
        assertEquals(1, store.load(SCOPE).revision());
    }

    @Test
    public void actualStartAndEndAreRecordedApartFromThePlan() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        assertEquals(new PlanStore.Result(Outcome.APPLIED, 2), store.start(SCOPE, start(S101, 70, "s-1", HASH_A), 1));
        assertEquals(new PlanStore.Result(Outcome.APPLIED, 3), store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2));

        var state = reopen().load(SCOPE);
        assertEquals(3, state.revision());
        assertEquals(1, state.completed().size());
        var done = state.completed().get(0);
        assertEquals(70, done.start().startedSec(), "actual start, not the planned 60");
        assertEquals(200, done.completion().completedSec(), "actual end, not the planned 180");
        assertEquals(S101, done.completion().slot(), "planned slot kept separately");
        assertEquals("s-1", done.start().requestKey());
        assertEquals("c-1", done.completion().requestKey());
        assertTrue(state.inProgress().isEmpty());
        assertTrue(state.replanPending(), "a completion after the plan means a replan is owed");
    }

    @Test
    public void anOpenStartSurvivesARestart() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        store.start(SCOPE, start(S102, 250, "s-2", HASH_A), 1);
        var state = reopen().load(SCOPE);
        assertEquals(List.of(start(S102, 250, "s-2", HASH_A)), state.inProgress());
        assertTrue(state.completed().isEmpty());
        assertFalse(state.replanPending(), "a start alone does not owe a replan");
    }

    @Test
    public void duplicatesAreIdempotentAndKeysCannotBeReused() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        var begin = start(S101, 70, "s-1", HASH_A);
        assertEquals(Outcome.APPLIED, store.start(SCOPE, begin, 1).outcome());
        assertEquals(new PlanStore.Result(Outcome.REPLAYED, 2), store.start(SCOPE, begin, 1));
        assertEquals(Outcome.KEY_REUSED, store.start(SCOPE, start(S101, 70, "s-1", HASH_B), 2).outcome());
        assertEquals(Outcome.ALREADY_STARTED, store.start(SCOPE, start(S101, 71, "s-2", HASH_A), 2).outcome());
        var end = completion(S101, 200, "c-1", HASH_A);
        assertEquals(Outcome.KEY_REUSED, store.complete(SCOPE, completion(S101, 200, "s-1", HASH_A), 2).outcome(),
                "a start key cannot complete");
        assertEquals(Outcome.APPLIED, store.complete(SCOPE, end, 2).outcome());
        assertEquals(new PlanStore.Result(Outcome.REPLAYED, 3), store.complete(SCOPE, end, 2));
        assertEquals(Outcome.KEY_REUSED, store.complete(SCOPE, completion(S102, 300, "c-1", HASH_A), 3).outcome());
        assertEquals(Outcome.ALREADY_COMPLETED, store.complete(SCOPE, completion(S101, 210, "c-2", HASH_A), 3).outcome());
        assertEquals(Outcome.ALREADY_COMPLETED, store.start(SCOPE, start(S101, 220, "s-3", HASH_A), 3).outcome());
        var state = reopen().load(SCOPE);
        assertEquals(3, state.revision());
        assertEquals(1, state.completed().size());
    }

    @Test
    public void completionNeedsAStartAndATimeAfterIt() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        assertEquals(Outcome.NOT_STARTED, store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 1).outcome());
        store.start(SCOPE, start(S101, 70, "s-1", HASH_A), 1);
        assertEquals(Outcome.INVALID_TIME, store.complete(SCOPE, completion(S101, 70, "c-1", HASH_A), 2).outcome());
        assertEquals(Outcome.INVALID_TIME, store.complete(SCOPE, completion(S101, 69, "c-1", HASH_A), 2).outcome());
        assertEquals(2, store.load(SCOPE).revision());
        assertTrue(store.load(SCOPE).completed().isEmpty());
    }

    @Test
    public void staleOrForeignWritesChangeNothing() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        assertEquals(Outcome.STALE_PLAN, store.start(SCOPE, start(S101, 70, "k1", HASH_A), 0).outcome());
        var otherVersion = new PlanStore.Start("101", S101, 70, "SYN-OLD", "k2", HASH_A, "staff-01");
        assertEquals(Outcome.STALE_PLAN, store.start(SCOPE, otherVersion, 1).outcome());
        var moved = new PlanStore.Slot("101", "11", 61, 180);
        assertEquals(Outcome.NOT_IN_PLAN, store.start(SCOPE, start(moved, 70, "k3", HASH_A), 1).outcome());
        var state = store.load(SCOPE);
        assertEquals(1, state.revision());
        assertTrue(state.inProgress().isEmpty());
    }

    @Test
    public void aReplanKeepsExecutedSlotsAndClearsThePendingFlag() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        store.start(SCOPE, start(S101, 70, "s-1", HASH_A), 1);
        store.complete(SCOPE, completion(S101, 200, "c-1", HASH_A), 2);
        store.start(SCOPE, start(S102, 250, "s-2", HASH_A), 3);
        var later = new PlanStore.Slot("103", "11", 600, 720);
        var movesDone = new PlanStore.Plan("SYN-V2", "SYN-V1", "RUN-2", "FEASIBLE", "PASSED",
                List.of(new PlanStore.Slot("101", "12", 60, 180), S102, later));
        assertThrows(IllegalArgumentException.class, () -> store.activate(SCOPE, movesDone, 4));
        var movesOpen = new PlanStore.Plan("SYN-V2", "SYN-V1", "RUN-2", "FEASIBLE", "PASSED",
                List.of(S101, new PlanStore.Slot("102", "12", 300, 420), later));
        assertThrows(IllegalArgumentException.class, () -> store.activate(SCOPE, movesOpen, 4));
        assertEquals(4, store.load(SCOPE).revision());

        var v2 = new PlanStore.Plan("SYN-V2", "SYN-V1", "RUN-2", "FEASIBLE", "PASSED", List.of(S101, S102, later));
        assertEquals(5, store.activate(SCOPE, v2, 4));
        var state = reopen().load(SCOPE);
        assertEquals(v2, state.active());
        assertFalse(state.replanPending());
        var end = new PlanStore.Completion("102", S102, 380, "SYN-V2", "c-2", HASH_A, "staff-01");
        assertEquals(Outcome.STALE_PLAN, store.complete(SCOPE, completion(S102, 380, "c-2", HASH_A), 5).outcome(),
                "completion against the superseded version");
        assertEquals(Outcome.APPLIED, store.complete(SCOPE, end, 5).outcome());
        assertTrue(reopen().load(SCOPE).replanPending());
    }

    @Test
    public void invalidRecordsAreRefusedBeforeReachingTheStore() {
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Plan("V", null, "R", "OPTIMAL", "FAILED", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Plan("V", null, "R", "OPTIMAL", "PASSED", List.of(S101, S101)));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Start("101", S101, -1, "V", "k", HASH_A, "a"));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Completion("101", S101, 180, "V", "k", "xyz", "a"));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Completion("102", S101, 180, "V", "k", HASH_A, "a"));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Slot("101", "11", 50, 40));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Done(start(S101, 70, "s", HASH_A), completion(S101, 70, "c", HASH_A)));
    }
}
