package com.healthcheckassistant.v2.scheduling.persistence;

import java.util.List;

/**
 * Durable record of one session's applied plan and its execution history, so scheduler state can be rebuilt after a
 * restart. Every write is optimistic against {@link State#revision()}; a caller holding an older revision gets
 * {@link Stale} or {@link Outcome#STALE_PLAN} and must reload instead of overwriting newer state.
 *
 * <p>Execution follows the Stage 06 contract: a task is first <em>started</em> (actual start, its own event) and then
 * <em>completed</em> (actual end, its own event). The planned slot is kept separately and never stands in for an
 * actual time.
 *
 * <p>Implementations: {@link InMemoryPlanStore} (synthetic demo) and
 * {@code com.healthcheckassistant.v2.scheduling.oracle.OraclePlanStore} (test owner only, not wired to any bean).
 */
public interface PlanStore {

    /** One planned occupancy. Seconds are offsets from the session epoch, as in the solver contract. */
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

    /** The actual start of a planned task. {@code requestKey} + {@code payloadHash} make it idempotent. */
    record Start(String taskId, Slot slot, int startedSec, String planVersion, String requestKey, String payloadHash,
                 String actor) {
        public Start {
            check(taskId, slot, planVersion, requestKey, payloadHash, actor);
            if (startedSec < 0) throw new IllegalArgumentException("Start before the session epoch");
        }
    }

    /** The actual end of a started task. */
    record Completion(String taskId, Slot slot, int completedSec, String planVersion, String requestKey,
                      String payloadHash, String actor) {
        public Completion {
            check(taskId, slot, planVersion, requestKey, payloadHash, actor);
            if (completedSec < 0) throw new IllegalArgumentException("Completion before the session epoch");
        }
    }

    /** A completed task with both of its recorded events. */
    record Done(Start start, Completion completion) {
        public Done {
            if (!start.taskId().equals(completion.taskId()) || completion.completedSec() <= start.startedSec())
                throw new IllegalArgumentException("Completion does not follow its start");
        }
        public String taskId() { return completion.taskId(); }
    }

    /**
     * What a restart needs. {@code planBasis} is how many tasks were completed when the active plan was stored; more
     * completions than that ({@link #replanPending()}) mean a replan was owed when the process stopped.
     */
    record State(long revision, Plan active, int planBasis, List<Done> completed, List<Start> inProgress) {
        public State {
            completed = List.copyOf(completed);
            inProgress = List.copyOf(inProgress);
        }
        public static State empty() { return new State(0, null, 0, List.of(), List.of()); }
        public boolean replanPending() { return active != null && completed.size() > planBasis; }
    }

    enum Outcome {
        /** Written; the revision advanced by one. */
        APPLIED,
        /** The same request was already written; nothing changed. */
        REPLAYED,
        /** The request key was already used for a different request. */
        KEY_REUSED,
        /** Start: the task already has an open start. */
        ALREADY_STARTED,
        /** The task is already completed. */
        ALREADY_COMPLETED,
        /** Completion: the task has no recorded start. */
        NOT_STARTED,
        /** The caller's revision or plan version is no longer current. */
        STALE_PLAN,
        /** The task or slot is not in the active plan. */
        NOT_IN_PLAN,
        /** The actual time is in the future, before the session, or not after the start. */
        INVALID_TIME,
        /** A required predecessor has no accepted completion. */
        PREREQUISITES_NOT_MET,
        /** The session is not LIVE and OPEN (DRAFT, CLOSED or ARCHIVED); nothing is written. */
        SESSION_NOT_OPEN,
        /** Start/complete: the task's visit is not CHECKED_IN; nothing is written. */
        VISIT_NOT_ELIGIBLE
    }

    record Result(Outcome outcome, long revision) {}

    /** Optimistic-lock failure: the stored revision is not the one the caller read. */
    final class Stale extends RuntimeException {
        public Stale() { super("Plan state changed; reload before writing", null, false, false); }
    }

    /**
     * Stored data the store will not restore from, or (on {@link #activate}) a plan the stored facts do not allow, with a
     * Stage 06 status and issue code: {@code INPUT_INVALID / SESSION_NOT_OPEN}, {@code INPUT_INVALID /
     * OFFERING_INPUT_INVALID} (offering does not serve the task's exam definition) or {@code INPUT_INVALID /
     * VISIT_NOT_ELIGIBLE} (pending work for a visit that is not PLANNED or CHECKED_IN).
     */
    final class Refused extends RuntimeException {
        private final String status;
        private final String issue;
        public Refused(String status, String issue) {
            super(status + "/" + issue, null, false, false);
            this.status = status;
            this.issue = issue;
        }
        public String status() { return status; }
        public String issue() { return issue; }
    }

    State load(String scope);

    /** Store {@code plan} as the active plan. Its parent must be the currently active version. */
    long activate(String scope, Plan plan, long expectedRevision);

    Result start(String scope, Start start, long expectedRevision);

    Result complete(String scope, Completion completion, long expectedRevision);

    private static void check(String taskId, Slot slot, String planVersion, String requestKey, String payloadHash, String actor) {
        if (taskId == null || slot == null || !taskId.equals(slot.taskId()) || planVersion == null
                || requestKey == null || requestKey.isBlank() || requestKey.length() > 64 || actor == null)
            throw new IllegalArgumentException("Incomplete execution record");
        if (payloadHash == null || !payloadHash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Payload hash must be SHA-256 hex");
    }
}
