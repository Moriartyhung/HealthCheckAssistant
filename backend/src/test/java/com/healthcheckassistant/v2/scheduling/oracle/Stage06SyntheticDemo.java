package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.SnapshotEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionDemandWiringTest.Fixture;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionFixture.SECOND;

/** Local test-scope demo. Oracle-shaped rows and trusted ports are supplied by a synthetic JDBC fixture. */
final class Stage06SyntheticDemo {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration BUDGET = Duration.ofSeconds(15);

    private Stage06SyntheticDemo() {}

    static void run(Path output, SolverAdapter python) throws IOException {
        Files.createDirectories(output);
        Files.deleteIfExists(output.resolve("report.json"));
        Files.deleteIfExists(output.resolve("prepared-request.json"));

        var report = JSON.createObjectNode()
                .put("dataClass", "SYNTHETIC")
                .put("publicationStatus", "NOT_PUBLISHED");
        var scenarios = report.putObject("scenarios");

        var success = scenarios.putObject("success");
        var prepared = runScenario(success, new Fixture(), python);
        if (prepared != null && "CANDIDATE_READY".equals(success.path("outcome").asText())) {
            Files.write(output.resolve("prepared-request.json"), prepared);
        }

        var missing = new Fixture();
        missing.decisions.remove(missing.decisions.size() - 1);
        runScenario(scenarios.putObject("missing-evidence"), missing, python);

        var stale = new Fixture();
        stale.catalogRevision = "2";
        runScenario(scenarios.putObject("stale-version"), stale, python);

        var hard = scenarios.putObject("hard-constraint");
        runScenario(hard, new Fixture(), (bytes, budget) -> {
            if (!(JSON.readTree(python.solve(bytes, budget)) instanceof ObjectNode proposal)) {
                throw new IOException("Python did not return a dynamic proposal");
            }
            for (var assignment : proposal.path("assignments")) {
                if (SECOND.equals(assignment.path("taskId").asText())) {
                    // Offering 62 is blocked throughout [80,100). Keep the task and duration intact.
                    ((ObjectNode) assignment).put("startSec", 80).put("endSec", 100);
                    hard.put("tamperedReply", true);
                    break;
                }
            }
            return SchedulerContractHashes.canonical(proposal);
        });
        JSON.writerWithDefaultPrettyPrinter().writeValue(output.resolve("report.json").toFile(), report);
    }

    private static byte[] runScenario(ObjectNode outcome, Fixture fixture, SolverAdapter solver) throws IOException {
        outcome.put("pythonCalls", 0);
        outcome.putArray("assignments");
        byte[] prepared;
        try {
            var execution = fixture.readGated();
            var draft = OracleStage05DraftProjection.project(execution,
                    OracleDynamicProjectionFixture.gatedSupplement(fixture));
            prepared = OracleStage05DraftProjection.prepare(draft);
        } catch (SchedulerContractException refused) {
            outcome.put("outcome", refused.status()).put("code", refused.code())
                    .put("javaValidation", "NOT_RUN");
            return null;
        }

        var request = JSON.readTree(prepared);
        String inputHash = request.path("inputHash").asText();
        outcome.put("inputHash", inputHash).put("snapshotHash", request.path("snapshotHash").asText());
        // The fixture owns this local snapshot pin. It is not an Oracle or production authorization.
        var evidence = new SnapshotEvidence(inputHash,
                SchedulerContractHashes.hash(request.at("/payload/facts/revisionVector")),
                request.at("/payload/facts/replanAtSec").asInt(), true);
        var flow = new DynamicReplanFlow((bytes, budget) -> {
            outcome.put("pythonCalls", outcome.path("pythonCalls").asInt() + 1);
            return solver.solve(bytes, budget);
        });

        var result = flow.solve(prepared, () -> evidence, BUDGET);
        outcome.put("outcome", result.outcome()).put("solverStatus", result.solverStatus())
                .put("javaValidation", result.javaValidation()).put("publicationStatus", result.publicationStatus());
        outcome.set("assignments", JSON.valueToTree(result.assignments()));
        return prepared;
    }
}
