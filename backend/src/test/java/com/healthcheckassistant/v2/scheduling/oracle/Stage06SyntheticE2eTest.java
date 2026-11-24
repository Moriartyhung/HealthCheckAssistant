package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class Stage06SyntheticE2eTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void runsTheSyntheticDemoWithTheRealSolver() throws IOException {
        var output = Path.of("target", "stage06-synthetic-e2e");
        Stage06SyntheticDemo.run(output, OfflineOracleSnapshotIntegrationTest.python());

        var report = JSON.readTree(output.resolve("report.json").toFile());
        assertEquals("SYNTHETIC", report.path("dataClass").asText());
        assertEquals("NOT_PUBLISHED", report.path("publicationStatus").asText());
        var cases = report.path("scenarios");
        assertEquals(4, cases.size());
        var success = cases.path("success");
        assertEquals("CANDIDATE_READY", success.path("outcome").asText());
        assertEquals("PASSED", success.path("javaValidation").asText());
        assertEquals(1, success.path("pythonCalls").asInt(-1));
        assertEquals(2, success.path("assignments").size());
        assertEquals("ACTUAL", success.at("/assignments/0/lockKind").asText());
        assertEquals(55, success.at("/assignments/0/endSec").asInt());
        assertEquals(100, success.at("/assignments/1/startSec").asInt());
        assertEquals(120, success.at("/assignments/1/endSec").asInt());

        var missing = cases.path("missing-evidence");
        assertEquals("DATA_INCOMPLETE", missing.path("outcome").asText());
        assertEquals("SELECTION_EVIDENCE_MISSING", missing.path("code").asText());
        assertEquals(0, missing.path("pythonCalls").asInt(-1));
        var stale = cases.path("stale-version");
        assertEquals("STALE_SNAPSHOT", stale.path("outcome").asText());
        assertEquals("SOURCE_VERSION_CHANGED", stale.path("code").asText());
        assertEquals(0, stale.path("pythonCalls").asInt(-1));
        var invalid = cases.path("hard-constraint");
        assertEquals("CHECK_FAILED", invalid.path("outcome").asText());
        assertEquals("FAILED", invalid.path("javaValidation").asText());
        assertEquals(1, invalid.path("pythonCalls").asInt(-1));
        assertTrue(invalid.path("tamperedReply").asBoolean());
        for (var rejected : new String[]{"missing-evidence", "stale-version", "hard-constraint"}) {
            assertTrue(cases.path(rejected).path("assignments").isArray());
            assertTrue(cases.path(rejected).path("assignments").isEmpty());
        }

        var prepared = JSON.readTree(output.resolve("prepared-request.json").toFile());
        assertEquals("SYNTHETIC", prepared.at("/payload/facts/dataClass").asText());
        assertEquals(prepared.path("inputHash").asText(), success.path("inputHash").asText());
        assertEquals("NOT_SELECTED", prepared.at("/payload/facts/tasks/2/selectionDecision").asText());
    }
}
