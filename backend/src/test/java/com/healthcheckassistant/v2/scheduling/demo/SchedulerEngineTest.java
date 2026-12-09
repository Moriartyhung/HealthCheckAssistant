package com.healthcheckassistant.v2.scheduling.demo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchedulerEngineTest {
    @Test
    void blankSelectsV23AndBothEnginesAreNamedExplicitly() {
        assertThat(SchedulerEngine.parse(null)).isEqualTo(SchedulerEngine.V23);
        assertThat(SchedulerEngine.parse(" ")).isEqualTo(SchedulerEngine.V23);
        assertThat(SchedulerEngine.parse("v2.2")).isEqualTo(SchedulerEngine.V22);
        assertThat(SchedulerEngine.parse("V23")).isEqualTo(SchedulerEngine.V23);
        assertThatThrownBy(() -> SchedulerEngine.parse("V24")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void v22KeepsItsContractScriptsAndOneReplanWorker() {
        assertThat(SchedulerEngine.V22.strategyScript).isEqualTo("strategy.py");
        assertThat(SchedulerEngine.V22.warmStartScript).isEqualTo("analytics_warm_start.py");
        assertThat(SchedulerEngine.V22.dynamicScript).isEqualTo("dynamic_analysis.py");
        assertThat(SchedulerEngine.V22.replanWorkers(4)).isEqualTo(1);
        assertThat(SchedulerEngine.V23.replanWorkers(4)).isEqualTo(4);
        assertThat(SchedulerEngine.V23.replanWorkers(99)).isEqualTo(8);
        assertThat(SchedulerEngine.V23.replanWorkers(0)).isEqualTo(1);
    }

    @Test
    void replanWorkersReachTheDynamicRequestWithoutTouchingTheInitialFacts() {
        var v22 = new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.SCALE_10, 4, 1);
        var v23 = new IntegratedDemoFixture(IntegratedDemoFixture.Cohort.SCALE_10, 4, 2);
        assertThat(v23.replanWorkers).isEqualTo(2);
        assertThat(v22.replanWorkers).isEqualTo(1);
        assertThat(v23.initial.input().path("snapshotHash")).isEqualTo(v22.initial.input().path("snapshotHash"));
    }
}
