package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class V22InitialComparisonTest {
    @Test
    void comparesOnlyCurrentStrategiesWithTheDispatchBaseline() {
        assertThat(InitialPlanComparison.STRATEGIES).containsExactly("GENERAL_DISPATCH",
                "MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS");
    }

    @ParameterizedTest
    @EnumSource(value = IntegratedDemoFixture.Cohort.class, names = {"COHORT_10", "SCALE_100"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void validatesRealCandidatesThenAppliesOnlyTheSelectedVersion(IntegratedDemoFixture.Cohort size)
            throws Exception {
        var limits = SchedulerDemoConfiguration.INTEGRATED_LIMITS;
        String python = System.getProperty("scheduler.dynamic.python");
        String scripts = Path.of("../scheduler-offline").toAbsolutePath().normalize().toString();
        try (var worker = new SchedulerDemoWorker()) {
            var store = new InMemoryPlanStore();
            var service = new IntegratedDemoService(
                    SchedulerDemoConfiguration.adapter(SchedulerTestEngine.strategy(), python, scripts, null, limits),
                    new DynamicRouteAnalysis(SchedulerDemoConfiguration.adapter(SchedulerTestEngine.dynamicAnalysis(), python, scripts,
                            null, limits)), worker, size, store,
                    SchedulerDemoConfiguration.adapter("baseline_dispatch.py", python, scripts, null, limits),
                    SchedulerDemoConfiguration.adapter(SchedulerTestEngine.warmStart(), python, scripts, null, limits),
                    SchedulerDemoConfiguration.DEFAULT_INITIAL_WORKERS);
            var submitted = service.compareInitial();
            assertThat(submitted.progress().phase()).isEqualTo("SUBMITTED");
            assertThat(submitted.progress().totalStrategies()).isEqualTo(5);
            assertThat(service.storedState().active()).isNull();
            assertThatThrownBy(() -> service.apply("NOT-READY")).isInstanceOf(V2ApiException.class);

            var result = service.comparison();
            long deadline = System.nanoTime() + Duration.ofMinutes(10).toNanos();
            while ("RUNNING".equals(result.status()) && System.nanoTime() < deadline) {
                Thread.sleep(100);
                result = service.comparison();
            }
            assertThat(result.status()).as("%s candidates: %s", size,
                    result.candidates().stream().map(row -> row.result().strategy() + "=" + row.result().status()
                            + "/" + row.result().errorCode()).toList()).isEqualTo("READY");
            assertThat(result.progress().phase()).isEqualTo("DONE");
            assertThat(result.progress().completedStrategies()).isEqualTo(5);
            assertThat(result.candidates()).hasSize(5).allSatisfy(row ->
                    assertThat(row.result().inputHash()).isEqualTo(service.comparison().inputHash()));
            assertThat(service.storedState().active()).isNull();
            var baseline = result.candidates().get(0);
            assertThat(baseline.candidateVersion()).isNotBlank();
            assertThat(baseline.result().metrics().makespanSec()).isPositive();
            assertThat(baseline.result().warmStart()).isFalse();
            // Every strategy starts from the verified baseline and is verified again by Java; with the hint none may
            // report a solution worse than the baseline on its own objective, and none may be missing.
            for (var row : result.candidates().subList(1, result.candidates().size())) {
                var measured = row.result();
                assertThat(measured.warmStart()).as(measured.strategy()).isTrue();
                assertThat(measured.status()).as(measured.strategy()).isIn("FEASIBLE", "OPTIMAL");
                assertThat(measured.javaValidation()).as(measured.strategy()).isEqualTo("PASSED");
                assertThat(measured.baselineObjectiveValue()).isEqualTo(baseline.result().metrics().score(measured.strategy()));
                assertThat(measured.objectiveScore()).isEqualTo(measured.metrics().score(measured.strategy()));
                // The safeguard decides availability: offered plans never lose to the baseline on their objective.
                if (measured.objectiveScore() > measured.baselineObjectiveValue()) {
                    assertThat(measured.errorCode()).isEqualTo(InitialPlanComparison.WORSE_THAN_BASELINE);
                    assertThat(row.candidateVersion()).isNull();
                } else {
                    assertThat(row.candidateVersion()).as(measured.strategy()).isNotBlank();
                }
                assertThat(measured.inputHash()).isEqualTo(baseline.result().inputHash());
            }
            var optimized = result.candidates().stream().skip(1).filter(row -> row.candidateVersion() != null)
                    .findFirst().orElseThrow();
            assertThat(optimized.result().javaValidation()).isEqualTo("PASSED");
            assertThat(optimized.result().status()).isIn("FEASIBLE", "OPTIMAL");
            assertThat(optimized.result().makespanSavedSec()).isEqualTo(
                    baseline.result().metrics().makespanSec() - optimized.result().metrics().makespanSec());
            assertThat(optimized.result().improvementPercent()).containsKey("makespanSec");

            var view = service.apply(optimized.candidateVersion());
            assertThat(view.planVersion()).isEqualTo(optimized.candidateVersion());
            assertThat(view.assignments()).isEqualTo(optimized.assignments());
            assertThat(service.patient("P001").nextStationStatus()).isEqualTo("CURRENT_PLAN");
            assertThat(service.patient("P001").planVersion()).isEqualTo(view.planVersion());
            assertThat(service.station(view.assignments().get(0).stationId()).planVersion()).isEqualTo(view.planVersion());
            assertThatThrownBy(() -> service.apply(baseline.candidateVersion())).isInstanceOf(V2ApiException.class);
            assertThat(service.storedState().active().version()).isEqualTo(view.planVersion());
        }
    }
}
