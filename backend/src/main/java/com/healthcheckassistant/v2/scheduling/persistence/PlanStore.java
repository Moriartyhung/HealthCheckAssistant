package com.healthcheckassistant.v2.scheduling.persistence;

import java.util.List;

/**
 * Durable record of one session's applied plan and completed tasks, so the scheduler state can be rebuilt after a
 * restart. Every write is optimistic against {@link State#revision()}: a caller that read an older revision gets
 * {@link Stale} (or {@link CompletionOutcome#STALE_PLAN}) and must reload instead of overwriting newer state.
 *
 * <p>Implementations: {@link InMemoryPlanStore} (reference semantics, used by the synthetic demo) and
 * {@link JdbcPlanStore} (formal V2 tables plus the proposed plan tables; not wired to any bean).
 */
public interface PlanStore {

    /** One planned occupancy. Seconds are relative to the plan's epoch, as in the solver contract. */
    record Slot(String taskId, String offeringId, int startSec, int endSec) {
        public Slot {
            if (taskId == null || offeringId == null || startSec < 0 || endSec < startSec)
                throw new IllegalArgumentException("Invalid plan slot");
        }
    }

    /** A plan that passed the Java verifier. Only verified plans may be activated. */
    record Plan(String version, String parentVersion, String runId, String solverStatus, String javaValidation,
                List<Slot> slots) {
        public Plan {
            if (version == null || runId == null || solverStatus == null) throw new IllegalArgumentException("Incomplete plan");
            if (!"PASSED".equals(javaValidation)) throw new IllegalArgumentException("Only Java-verified plans can be stored");
            slots = List.copyOf(slots);
            if (slots.stream().map(Slot::taskId).distinct().count() != slots.size())
                throw new IllegalArgumentException("A task appears twice in one plan");
        }
    }

    /**
     * One WS2 completion. {@code requestKey} makes the write idempotent (the WS1 confirmation code in the demo);
     * {@code payloadHash} detects a key reused for a different request.
     */
    record Completion(String taskId, Slot slot, int completedSec, String planVersion, String requestKey,
                      String payloadHash, String actor) {
        public Completion {
            if (taskId == null || slot == null || !taskId.equals(slot.taskId()) || planVersion == null
                    || requestKey == null || requestKey.isBlank() || payloadHash == null || actor == null)
                throw new IllegalArgumentException("Incomplete completion");
            if (!payloadHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Payload hash must be SHA-256 hex");
            if (completedSec < slot.startSec()) throw new IllegalArgumentException("Completion before planned start");
        }
    }

    /**
     * What a restart needs. {@code planRevision} is the revision at which the active plan was stored; completions
     * recorded after it ({@link #replanPending()}) mean a replan was owed when the process stopped.
     */
    record State(long revision, Plan active, long planRevision, List<Completion> completions) {
        public State { completions = List.copyOf(completions); }
        public static State empty() { return new State(0, null, 0, List.of()); }
        public boolean replanPending() { return active != null && revision > planRevision; }
    }

    enum CompletionOutcome {
        /** Written; the revision advanced by one. */
        APPLIED,
        /** The same request was already written; nothing changed. */
        REPLAYED,
        /** The same request key was already used with a different payload. */
        KEY_REUSED,
        /** The task already has a completion from another request. */
        ALREADY_COMPLETED,
        /** The caller's revision or plan version is no longer current. */
        STALE_PLAN,
        /** The task is not pending in the active plan. */
        NOT_IN_PLAN
    }

    record CompletionResult(CompletionOutcome outcome, long revision) {}

    /** Optimistic-lock failure: the stored revision is not the one the caller read. */
    final class Stale extends RuntimeException {
        public Stale() { super("Plan state changed; reload before writing", null, false, false); }
    }

    State load(String scope);

    /** Store {@code plan} as the active plan. Its parent must be the currently active version. */
    long activate(String scope, Plan plan, long expectedRevision);

    CompletionResult complete(String scope, Completion completion, long expectedRevision);
}
