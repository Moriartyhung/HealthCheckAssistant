package com.healthcheckassistant.v2.scheduling.persistence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Reference {@link PlanStore}: the same rules as the Oracle store, kept in memory. It survives a service being
 * recreated with the same store instance, not a JVM restart. Used only by the synthetic demo.
 */
public final class InMemoryPlanStore implements PlanStore {
    private record Key(String kind, String taskId, String payloadHash) {}

    private static final class Scope {
        long revision;
        Plan active;
        int basis;
        final Map<String, Start> started = new LinkedHashMap<>();
        final Map<String, Done> done = new LinkedHashMap<>();
        final Map<String, Key> keys = new HashMap<>();
    }

    private final Map<String, Scope> scopes = new HashMap<>();

    @Override
    public synchronized State load(String scope) {
        var row = scopes.get(scope);
        if (row == null) return State.empty();
        return new State(row.revision, row.active, row.basis, new ArrayList<>(row.done.values()),
                new ArrayList<>(row.started.values()));
    }

    @Override
    public synchronized long activate(String scope, Plan plan, long expectedRevision) {
        var row = scopes.computeIfAbsent(scope, key -> new Scope());
        if (row.revision != expectedRevision) throw new Stale();
        if (!Objects.equals(row.active == null ? null : row.active.version(), plan.parentVersion())) throw new Stale();
        for (var slot : plan.slots()) {
            var done = row.done.get(slot.taskId());
            var open = row.started.get(slot.taskId());
            // Executed work keeps its planned slot; a new plan cannot move it.
            if ((done != null && !done.completion().slot().equals(slot)) || (open != null && !open.slot().equals(slot)))
                throw new IllegalArgumentException("Plan moves an executed task");
        }
        row.active = plan;
        row.basis = row.done.size();
        return ++row.revision;
    }

    @Override
    public synchronized Result start(String scope, Start start, long expectedRevision) {
        var row = scopes.get(scope);
        if (row == null) return new Result(Outcome.STALE_PLAN, 0);
        var replay = replay(row, "START", start.taskId(), start.requestKey(), start.payloadHash());
        if (replay != null) return replay;
        if (row.done.containsKey(start.taskId())) return new Result(Outcome.ALREADY_COMPLETED, row.revision);
        if (row.started.containsKey(start.taskId())) return new Result(Outcome.ALREADY_STARTED, row.revision);
        if (row.revision != expectedRevision || row.active == null || !row.active.version().equals(start.planVersion()))
            return new Result(Outcome.STALE_PLAN, row.revision);
        if (!row.active.slots().contains(start.slot())) return new Result(Outcome.NOT_IN_PLAN, row.revision);
        row.started.put(start.taskId(), start);
        row.keys.put(start.requestKey(), new Key("START", start.taskId(), start.payloadHash()));
        return new Result(Outcome.APPLIED, ++row.revision);
    }

    @Override
    public synchronized Result complete(String scope, Completion completion, long expectedRevision) {
        var row = scopes.get(scope);
        if (row == null) return new Result(Outcome.STALE_PLAN, 0);
        var replay = replay(row, "COMPLETE", completion.taskId(), completion.requestKey(), completion.payloadHash());
        if (replay != null) return replay;
        if (row.done.containsKey(completion.taskId())) return new Result(Outcome.ALREADY_COMPLETED, row.revision);
        var start = row.started.get(completion.taskId());
        if (start == null) return new Result(Outcome.NOT_STARTED, row.revision);
        if (row.revision != expectedRevision || row.active == null || !row.active.version().equals(completion.planVersion()))
            return new Result(Outcome.STALE_PLAN, row.revision);
        if (!start.slot().equals(completion.slot()) || !row.active.slots().contains(completion.slot()))
            return new Result(Outcome.NOT_IN_PLAN, row.revision);
        if (completion.completedSec() <= start.startedSec()) return new Result(Outcome.INVALID_TIME, row.revision);
        row.started.remove(completion.taskId());
        row.done.put(completion.taskId(), new Done(start, completion));
        row.keys.put(completion.requestKey(), new Key("COMPLETE", completion.taskId(), completion.payloadHash()));
        return new Result(Outcome.APPLIED, ++row.revision);
    }

    private static Result replay(Scope row, String kind, String taskId, String requestKey, String payloadHash) {
        var previous = row.keys.get(requestKey);
        if (previous == null) return null;
        return new Result(previous.equals(new Key(kind, taskId, payloadHash)) ? Outcome.REPLAYED : Outcome.KEY_REUSED,
                row.revision);
    }
}
