package com.healthcheckassistant.v2.scheduling.persistence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reference {@link PlanStore}: same rules as the JDBC store, kept in memory. It survives a service being
 * recreated with the same store instance, not a JVM restart.
 */
public final class InMemoryPlanStore implements PlanStore {
    private static final class Scope {
        long revision;
        Plan active;
        long planRevision;
        final Map<String, Completion> byTask = new LinkedHashMap<>();
        final Map<String, Completion> byKey = new HashMap<>();
    }

    private final Map<String, Scope> scopes = new HashMap<>();

    @Override
    public synchronized State load(String scope) {
        var row = scopes.get(scope);
        if (row == null) return State.empty();
        return new State(row.revision, row.active, row.planRevision, new ArrayList<>(row.byTask.values()));
    }

    @Override
    public synchronized long activate(String scope, Plan plan, long expectedRevision) {
        var row = scopes.computeIfAbsent(scope, key -> new Scope());
        if (row.revision != expectedRevision) throw new Stale();
        String current = row.active == null ? null : row.active.version();
        if (!java.util.Objects.equals(current, plan.parentVersion())) throw new Stale();
        for (var slot : plan.slots()) {
            var done = row.byTask.get(slot.taskId());
            // A completed task may stay in the new plan only with the occupancy it was completed in.
            if (done != null && !done.slot().equals(slot)) throw new IllegalArgumentException("Plan moves a completed task");
        }
        row.active = plan;
        row.revision++;
        row.planRevision = row.revision;
        return row.revision;
    }

    @Override
    public synchronized CompletionResult complete(String scope, Completion completion, long expectedRevision) {
        var row = scopes.get(scope);
        if (row == null) return new CompletionResult(CompletionOutcome.STALE_PLAN, 0);
        var previous = row.byKey.get(completion.requestKey());
        if (previous != null) return new CompletionResult(previous.payloadHash().equals(completion.payloadHash())
                && previous.taskId().equals(completion.taskId()) ? CompletionOutcome.REPLAYED
                : CompletionOutcome.KEY_REUSED, row.revision);
        if (row.byTask.containsKey(completion.taskId()))
            return new CompletionResult(CompletionOutcome.ALREADY_COMPLETED, row.revision);
        if (row.revision != expectedRevision || row.active == null
                || !row.active.version().equals(completion.planVersion()))
            return new CompletionResult(CompletionOutcome.STALE_PLAN, row.revision);
        if (!row.active.slots().contains(completion.slot()))
            return new CompletionResult(CompletionOutcome.NOT_IN_PLAN, row.revision);
        row.byTask.put(completion.taskId(), completion);
        row.byKey.put(completion.requestKey(), completion);
        row.revision++;
        return new CompletionResult(CompletionOutcome.APPLIED, row.revision);
    }
}
