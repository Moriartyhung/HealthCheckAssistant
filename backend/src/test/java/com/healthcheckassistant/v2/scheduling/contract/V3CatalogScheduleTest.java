package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in replay of the actual synthetic run_catalog_v3.py exchanges, without a server or database. */
@EnabledIfSystemProperty(named = "scheduler.v3.catalog", matches = ".+")
class V3CatalogScheduleTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2099-01-02T00:00:00Z");

    static OfflineStrategyValidator.Prepared prepare(JsonNode request, StrictSchedulerJsonReader reader) throws Exception {
        var input = request.get("input");
        var payload = input.get("payload");
        assertEquals("SYNTHETIC", payload.path("dataClass").asText());
        assertEquals("INITIAL_PENDING_ONLY", payload.path("executionMode").asText());
        var evidence = new SyntheticSnapshotEvidence(input.get("snapshotId").asText(),
                input.get("snapshotHash").asText(), input.get("inputHash").asText(),
                SchedulerContractHashes.baseRevisionHash(payload), NOW.minusSeconds(1), NOW.plusSeconds(1));
        var validator = new OfflineStrategyValidator(reader, Clock.fixed(NOW, ZoneOffset.UTC),
                id -> id.equals(evidence.snapshotId())
                        ? Optional.of(new SyntheticSnapshotSource.Attestation(evidence, false)) : Optional.empty());
        return validator.prepare(JSON.writeValueAsBytes(request), request.get("requestHash").asText());
    }

    @Test void verifyEveryStationAndPackage() throws Exception {
        var sizes = Map.of("cohort-parallel", 10, "cohort-30", 30, "cohort-50", 50, "cohort-100", 100);
        var expected = new HashSet<>(Set.of("package-08", "package-14", "package-15", "package-20",
                "package-28", "cohort-mixed", "package-28-four-hours"));
        expected.addAll(sizes.keySet());
        var seen = new HashSet<String>();
        for (String line : Files.readAllLines(Path.of(System.getProperty("scheduler.v3.catalog")))) {
            var record = JSON.readTree(line);
            String name = record.get("case").asText();
            assertTrue(seen.add(name), "duplicate case " + name);
            var request = record.get("request");
            var payload = request.at("/input/payload");
            var response = record.get("response");
            var bytes = JSON.writeValueAsBytes(response);
            var verifier = prepare(request, new StrictSchedulerJsonReader());
            if (name.equals("package-28-four-hours")) {
                assertEquals(14400, payload.at("/time/horizonSec").asInt());
                assertEquals(28, payload.get("tasks").size());
                assertEquals("INFEASIBLE", verifier.boundStatus(bytes).status());
                assertTrue(response.at("/result/assignments").isEmpty());
                continue;
            }
            var verified = assertDoesNotThrow(() -> verifier.verify(bytes), name);
            var rows = verified.result().get("assignments");
            if (name.startsWith("station-")) {
                assertEquals(1, rows.size(), name);
                assertEquals(name, "station-" + rows.at("/0/checkpointId").asText());
            } else {
                assertEquals(43, payload.get("stations").size(), name);
                assertEquals(28, payload.get("exams").size(), name);
                int selected = sizes.containsKey(name) ? 57 + 4 * (sizes.get(name) - 10)
                        : name.equals("cohort-mixed") ? 34 : Integer.parseInt(name.substring(8));
                assertEquals(selected, rows.size(), name);
            }
            if (sizes.containsKey(name)) {
                assertEquals(14400, payload.at("/time/horizonSec").asInt());
                assertEquals(sizes.get(name).intValue(), payload.get("visits").size());
                var used = new HashSet<String>();
                for (var row : rows) used.add(row.get("checkpointId").asText());
                assertEquals(43, used.size());
            }
            if (name.equals("package-28")) {
                assertEquals(43, payload.get("candidates").size());
                for (var station : payload.get("stations")) {
                    assertTrue(expected.add("station-" + station.get("checkpointId").asText()));
                }
                // The verifier must spot a wrong duration even when Python's original check says PASSED.
                var tampered = response.deepCopy();
                ((ObjectNode) tampered.at("/result/assignments/0")).put("endSec", 0);
                assertThrows(SchedulerContractException.class,
                        () -> verifier.verify(JSON.writeValueAsBytes(tampered)));
            }
        }
        assertEquals(expected, seen);
    }
}
