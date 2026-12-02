package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.AnalyticsBaselineVerifier;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.strategy.python", matches = ".+")
class SchedulingAnalyticsCpsatTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void tenPersonComparisonUsesOnlyRealJavaVerifiedSchedules() throws Exception {
        var scenario = DemoScenarioCatalog.load("integrated-scale-010", "10 人", "合成測試");
        var analytics = new SchedulingAnalyticsComparison(adapter("baseline_dispatch.py"), adapter("strategy.py"));
        var report = analytics.run(scenario);
        var baseline = report.baseline();
        assertEquals("COMPLETE", baseline.status());
        assertEquals("PASSED", baseline.javaValidation());
        assertEquals("PASSED", baseline.hardConstraintValidation());
        assertEquals(67, baseline.assignments().size());
        assertEquals(10, baseline.omissions().size());
        assertEquals(scenario.evidence().inputHash(), report.inputHash());
        assertEquals(SchedulerDemoService.STRATEGIES,
                report.strategies().stream().map(SchedulingAnalyticsComparison.Strategy::strategy).toList());

        for (var row : report.strategies()) {
            assertEquals(report.inputHash(), row.inputHash());
            assertTrue(List.of("OPTIMAL", "FEASIBLE").contains(row.solverStatus()), row.toString());
            assertEquals("PASSED", row.javaValidation());
            assertEquals("PASSED", row.hardConstraintValidation());
            assertEquals(baseline.assignments().size(), row.assignments().size());
            assertEquals(Long.toString(row.metrics().score(row.strategy())), row.objectiveValue());
            assertNotNull(row.runtimeSec());
            assertEquals("OPTIMAL".equals(row.solverStatus()), row.optimalityProven());
            assertNotNull(row.improvementPercent().get("totalWaitingSec"));
            assertEquals(baseline.metrics().stationUtilizationPercent().keySet(), row.utilizationChangePoints().keySet());
        }

        var proposal = JSON.createObjectNode().put("status", "COMPLETE").put("inputHash", report.inputHash());
        proposal.putArray("unassignedTaskIds");
        proposal.set("assignments", baseline.assignments().deepCopy());
        proposal.set("omissions", baseline.omissions().deepCopy());
        assertTrue(AnalyticsBaselineVerifier.validate(scenario.input(), proposal).accepted());
        var first = (ObjectNode) proposal.path("assignments").get(0);
        first.put("endSec", first.path("endSec").longValue() + 1);
        assertEquals("ASSIGNMENT_WINDOW", AnalyticsBaselineVerifier.validate(scenario.input(), proposal).code());

        JSON.writerWithDefaultPrettyPrinter().writeValue(Path.of("target", "scheduling-analytics-010.json").toFile(), report);
    }

    private static PythonSubprocessSolverAdapter adapter(String script) {
        return PythonSubprocessSolverAdapter.isolatedScript(
                Path.of(System.getProperty("scheduler.strategy.python")), Path.of("../scheduler-offline"),
                Path.of(script), null, new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
    }
}
