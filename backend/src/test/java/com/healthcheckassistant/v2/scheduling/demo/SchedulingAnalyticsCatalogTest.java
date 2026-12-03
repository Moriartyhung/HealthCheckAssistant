package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SchedulingAnalyticsCatalogTest {
    @TempDir Path directory;

    @Test void overridesOnlySolverBudgetAndInputBinding() {
        var catalog = new SchedulingAnalyticsCatalog(directory);
        var original = catalog.scenario("integrated-scale-010");
        var adjusted = catalog.scenario("integrated-scale-010", 15);
        assertEquals(5L, SchedulingAnalyticsCatalog.budget(original));
        assertEquals(15L, SchedulingAnalyticsCatalog.budget(adjusted));
        assertEquals(original.evidence().snapshotHash(), adjusted.evidence().snapshotHash());
        assertEquals(original.evidence().baseRevisionHash(), adjusted.evidence().baseRevisionHash());
        assertNotEquals(original.evidence().inputHash(), adjusted.evidence().inputHash());
        assertEquals(SchedulerContractHashes.inputHash(adjusted.input()), adjusted.evidence().inputHash());
        ObjectNode repaired = adjusted.input().deepCopy();
        ((ObjectNode) repaired.at("/payload/run/solverLimits")).put("wallTimeSec", 5);
        repaired.put("inputHash", original.evidence().inputHash());
        assertEquals(original.input(), repaired);
        assertEquals(List.of(5, 10, 15, 30, 60, 90),
                catalog.scenarios().get(1).allowedSolverBudgetsSec());
        assertEquals("SOLVER_BUDGET_UNSUPPORTED", assertThrows(V2ApiException.class,
                () -> catalog.scenario("integrated-scale-010", 180)).code());
    }

    @Test void persistsServerReportsAcrossCatalogRestartWithoutOverwritingArchives() {
        var catalog = new SchedulingAnalyticsCatalog(directory);
        var original = (ObjectNode) catalog.saved("ten-warm-30s-r2");
        var live = original.deepCopy().put("source", "LIVE").put("elapsedSec", 41.25);
        String job = UUID.randomUUID().toString();
        var saved = catalog.save(job, live);
        assertEquals(saved, catalog.save(job, live));
        var reopened = new SchedulingAnalyticsCatalog(directory);
        var record = reopened.saved(saved.id());
        assertEquals("SAVED", record.path("source").asText());
        assertEquals("LIVE", record.path("originalSource").asText());
        assertEquals(41.25, record.path("elapsedSec").asDouble());
        assertEquals(live.path("inputHash"), record.path("inputHash"));
        assertEquals(live.path("solverLimits"), record.path("solverLimits"));
        assertEquals(live.path("strategies"), record.path("strategies"));
        assertEquals(original, reopened.saved("ten-warm-30s-r2"));
        assertEquals(4, reopened.saved().size());
    }

    @Test void readsStationAndFullTaskNamesFromTheSameBundledFixture() {
        var catalog = new SchedulingAnalyticsCatalog(directory);
        var record = catalog.saved("ten-warm-30s-r2");
        assertEquals("合成抽血站", record.at("/stationLabels/300").asText());
        assertEquals("抽血", record.at("/taskNames/2000").asText());
        assertEquals("BLOOD", record.at("/taskLabels/2000").asText());
    }
}
