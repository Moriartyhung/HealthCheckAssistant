package com.healthcheckassistant.v2.scheduling.persistence;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.CompletionOutcome;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Rules every {@link PlanStore} must follow. Session 1 owns tasks 101-103 in every implementation. */
abstract class PlanStoreContract {
    static final String SCOPE = "1";
    static final String HASH_A = "a".repeat(64);
    static final String HASH_B = "b".repeat(64);
    static final PlanStore.Slot S101 = new PlanStore.Slot("101", "11", 60, 180);
    static final PlanStore.Slot S102 = new PlanStore.Slot("102", "12", 240, 360);
    static final PlanStore.Slot S103 = new PlanStore.Slot("103", "11", 420, 540);
    static final PlanStore.Plan V1 = new PlanStore.Plan("SYN-V1", null, "RUN-1", "OPTIMAL", "PASSED", List.of(S101, S102, S103));

    /** A fresh store; {@link #reopen()} returns another instance over the same durable state. */
    abstract PlanStore store();

    abstract PlanStore reopen();

    static PlanStore.Completion completion(PlanStore.Slot slot, String key, String hash) {
        return new PlanStore.Completion(slot.taskId(), slot, slot.endSec(), "SYN-V1", key, hash, "staff-01");
    }

    @Test
    void anUnwrittenSessionHasNoPlan() {
        var state = store().load(SCOPE);
        assertEquals(0, state.revision());
        assertNull(state.active());
        assertTrue(state.completions().isEmpty());
        assertFalse(state.replanPending());
    }

    @Test
    void activatedPlanSurvivesReopening() {
        assertEquals(1, store().activate(SCOPE, V1, 0));
        var state = reopen().load(SCOPE);
        assertEquals(1, state.revision());
        assertEquals(1, state.planRevision());
        assertEquals(V1, state.active());
        assertFalse(state.replanPending());
    }

    @Test
    void activationRequiresTheCurrentRevisionAndParent() {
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
    void aCompletionIsWrittenOnceAndReplaysIdempotently() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        var first = completion(S101, "code-1", HASH_A);
        assertEquals(new PlanStore.CompletionResult(CompletionOutcome.APPLIED, 2), store.complete(SCOPE, first, 1));
        assertEquals(new PlanStore.CompletionResult(CompletionOutcome.REPLAYED, 2), store.complete(SCOPE, first, 1));
        assertEquals(CompletionOutcome.KEY_REUSED, store.complete(SCOPE, completion(S101, "code-1", HASH_B), 2).outcome());
        assertEquals(CompletionOutcome.KEY_REUSED, store.complete(SCOPE, completion(S102, "code-1", HASH_A), 2).outcome());
        assertEquals(CompletionOutcome.ALREADY_COMPLETED, store.complete(SCOPE, completion(S101, "code-2", HASH_B), 2).outcome());

        var state = reopen().load(SCOPE);
        assertEquals(2, state.revision());
        assertEquals(List.of(first), state.completions());
        assertTrue(state.replanPending(), "a completion after the plan means a replan is owed");
    }

    @Test
    void staleOrForeignCompletionsChangeNothing() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        assertEquals(CompletionOutcome.STALE_PLAN, store.complete(SCOPE, completion(S101, "k1", HASH_A), 0).outcome());
        var otherVersion = new PlanStore.Completion("101", S101, 180, "SYN-OLD", "k2", HASH_A, "staff-01");
        assertEquals(CompletionOutcome.STALE_PLAN, store.complete(SCOPE, otherVersion, 1).outcome());
        var moved = new PlanStore.Slot("101", "11", 61, 180);
        assertEquals(CompletionOutcome.NOT_IN_PLAN, store.complete(SCOPE, completion(moved, "k3", HASH_A), 1).outcome());
        var state = store.load(SCOPE);
        assertEquals(1, state.revision());
        assertTrue(state.completions().isEmpty());
    }

    @Test
    void aReplanKeepsCompletedOccupanciesAndClearsThePendingFlag() {
        var store = store();
        store.activate(SCOPE, V1, 0);
        store.complete(SCOPE, completion(S101, "code-1", HASH_A), 1);
        var later = new PlanStore.Slot("102", "12", 300, 420);
        var moving = new PlanStore.Plan("SYN-V2", "SYN-V1", "RUN-2", "FEASIBLE", "PASSED",
                List.of(new PlanStore.Slot("101", "12", 60, 180), later, S103));
        assertThrows(IllegalArgumentException.class, () -> store.activate(SCOPE, moving, 2));
        assertEquals(2, store.load(SCOPE).revision());

        var v2 = new PlanStore.Plan("SYN-V2", "SYN-V1", "RUN-2", "FEASIBLE", "PASSED", List.of(S101, later, S103));
        assertEquals(3, store.activate(SCOPE, v2, 2));
        var state = reopen().load(SCOPE);
        assertEquals(v2, state.active());
        assertEquals(3, state.planRevision());
        assertFalse(state.replanPending());
        assertEquals(1, state.completions().size());
        assertEquals(CompletionOutcome.STALE_PLAN, store.complete(SCOPE, completion(S102, "code-2", HASH_A), 3).outcome(),
                "completion against the superseded version");
        var next = new PlanStore.Completion("102", later, 420, "SYN-V2", "code-2", HASH_A, "staff-01");
        assertEquals(CompletionOutcome.APPLIED, store.complete(SCOPE, next, 3).outcome());
    }

    @Test
    void invalidRecordsAreRefusedBeforeReachingTheStore() {
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Plan("V", null, "R", "OPTIMAL", "FAILED", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Plan("V", null, "R", "OPTIMAL", "PASSED", List.of(S101, S101)));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Completion("101", S101, 10, "V", "k", HASH_A, "a"));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Completion("101", S101, 180, "V", "k", "xyz", "a"));
        assertThrows(IllegalArgumentException.class, () -> new PlanStore.Slot("101", "11", 50, 40));
    }
}
