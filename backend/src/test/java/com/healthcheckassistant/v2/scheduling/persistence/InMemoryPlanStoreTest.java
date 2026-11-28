package com.healthcheckassistant.v2.scheduling.persistence;

class InMemoryPlanStoreTest extends PlanStoreContract {
    private final InMemoryPlanStore store = new InMemoryPlanStore();

    @Override PlanStore store() { return store; }

    @Override PlanStore reopen() { return store; }
}
