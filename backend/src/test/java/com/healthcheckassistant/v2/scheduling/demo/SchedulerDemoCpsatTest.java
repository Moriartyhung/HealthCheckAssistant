package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "scheduler.strategy.python", matches = ".+")
class SchedulerDemoCpsatTest {
    @Test void comparisonUsesOneInputAndJavaRecomputesCommonMetrics() throws Exception {
        try (var service = realService()) {
            var job = service.submit("demo", "three-visits", null);
            var results = SchedulerDemoServiceTest.await(service, job.id()).results();
            assertEquals(SchedulerDemoService.STRATEGIES,
                    results.stream().map(SchedulerDemoService.Result::objectiveType).toList());
            assertEquals(1, results.stream().map(SchedulerDemoService.Result::inputHash).distinct().count());
            assertTrue(results.stream().allMatch(result -> "PASSED".equals(result.javaValidation())
                    && "OPTIMAL".equals(result.solverStatus()) && "NOT_PUBLISHED".equals(result.publicationStatus())));
            var byStrategy = results.stream().collect(Collectors.toMap(SchedulerDemoService.Result::objectiveType,
                    SchedulerDemoService.Result::objectiveValue));
            assertEquals(Map.of("MIN_TOTAL_WAITING_TIME", "120", "MIN_MAKESPAN", "165",
                    "MIN_MAX_WAITING_TIME", "90", "MIN_TOTAL_TARDINESS", "15"), byStrategy);
            var waiting = results.get(0);
            assertEquals(BigInteger.valueOf(120), waiting.metrics().totalWaitingSec());
            assertEquals("40.000", waiting.metrics().averageWaitingSec());
            assertEquals(90, waiting.metrics().maxWaitingSec());
            assertEquals(180, waiting.metrics().makespanSec());
            assertEquals(BigInteger.valueOf(105), waiting.metrics().totalTardinessSec());
            assertEquals(1, waiting.metrics().tardyVisits());
            var visits = waiting.byVisit().stream().flatMap(group -> group.assignments().stream())
                    .collect(Collectors.toSet());
            var stations = waiting.byStation().stream().flatMap(group -> group.assignments().stream())
                    .collect(Collectors.toSet());
            assertEquals(3, visits.size());
            assertEquals(visits, stations);
        }
    }

    @Test void provenInfeasibleHasNoAssignmentsOrScore() throws Exception {
        try (var service = realService()) {
            var job = service.submit("demo", "infeasible", "MIN_MAKESPAN");
            var result = SchedulerDemoServiceTest.await(service, job.id()).results().get(0);
            assertEquals("INFEASIBLE", result.solverStatus());
            assertEquals("NOT_RUN", result.javaValidation());
            assertNull(result.objectiveValue());
            assertNull(result.metrics());
            assertTrue(result.byStation().isEmpty());
        }
    }

    @ParameterizedTest
    @CsvSource({"INFEASIBLE,NOT_RUN,NOT_STARTED,CHECK_FAILED,REJECTED",
            "UNKNOWN,UNKNOWN,UNSPECIFIED,UNKNOWN,NOT_RUN"})
    void terminalStatusesMustAgreeWithSolverEvidence(String resultStatus, String solveStatus, String reason,
                                                      String expected, String validation) throws Exception {
        var adapter = realAdapter();
        var json = new ObjectMapper();
        try (var service = new SchedulerDemoService(new DemoScenarioCatalog(), (bytes, timeout) -> {
            var response = json.readTree(adapter.solve(bytes, timeout));
            ((ObjectNode) response.get("result")).put("resultStatus", resultStatus);
            ((ObjectNode) response.at("/result/solver")).put("solveStatus", solveStatus)
                    .put("terminationReason", reason);
            return json.writeValueAsBytes(response);
        }, Duration.ofMinutes(1))) {
            var job = service.submit("demo", "infeasible", "MIN_MAKESPAN");
            var result = SchedulerDemoServiceTest.await(service, job.id()).results().get(0);
            assertEquals(expected, result.solverStatus());
            assertEquals(validation, result.javaValidation());
            assertTrue(result.byStation().isEmpty());
        }
    }

    private static SchedulerDemoService realService() {
        return new SchedulerDemoService(new DemoScenarioCatalog(), realAdapter(), Duration.ofMinutes(1));
    }

    private static PythonSubprocessSolverAdapter realAdapter() {
        return PythonSubprocessSolverAdapter.isolatedScript(
                Path.of(System.getProperty("scheduler.strategy.python")), Path.of("../scheduler-offline"),
                Path.of("strategy.py"), null, new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
    }
}
