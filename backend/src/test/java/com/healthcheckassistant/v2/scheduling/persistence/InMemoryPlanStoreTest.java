package com.healthcheckassistant.v2.scheduling.persistence;

class InMemoryPlanStoreTest extends PlanStoreContract {
    private final InMemoryPlanStore store = new InMemoryPlanStore();

    @Override protected PlanStore store() { return store; }

    @Override protected PlanStore reopen() { return store; }
}
