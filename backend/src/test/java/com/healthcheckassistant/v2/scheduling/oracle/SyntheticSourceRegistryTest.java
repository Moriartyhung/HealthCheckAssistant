package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.*;

/** 06D-2 C: the SYNTHETIC_TEST_ONLY versioned source provider on its own. No Oracle, no system clock. */
class SyntheticSourceRegistryTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2035-01-15T00:22:00Z");

    @Test void formalModeIsRefusedAtConstruction() {
        var failure = assertThrows(SchedulerContractException.class,
                () -> new SyntheticSourceRegistry(Mode.FORMAL, new SyntheticClock(T0)));
        assertEquals("ACCESS_DENIED", failure.status());
        assertEquals("FORMAL_SCOPE_UNAVAILABLE", failure.code());
    }

    @Test void publishIssuesBoundTokensAndRefusesUnmarkedOrReusedContent() {
        var registry = new SyntheticSourceRegistry(Mode.SYNTHETIC, new SyntheticClock(T0));
        var token = publish(registry, "travel", "1", content("TRAVEL-SYN-501-R1"));
        assertEquals("travel", token.kind());
        assertEquals("1", token.revision());
        assertEquals(SchedulerContractHashes.hash(content("TRAVEL-SYN-501-R1")), token.contentDigest());
        assertEquals(1, token.issueSeq());
        assertEquals(0, token.revocationGeneration());
        assertEquals(token, registry.current("travel"));
        assertEquals(content("TRAVEL-SYN-501-R1"), registry.content(token));

        var unmarked = content("X").put("approval", "APPROVED");
        assertRefused("ACCESS_DENIED", "SYNTHETIC_MARKER_MISSING", () -> publish(registry, "policy", "1", unmarked));
        assertRefused("INPUT_INVALID", "SOURCE_KIND_UNKNOWN", () -> publish(registry, "weather", "1", content("X")));
        assertRefused("INPUT_INVALID", "SOURCE_REVISION_REUSED",
                () -> publish(registry, "travel", "1", content("TRAVEL-SYN-501-R1-ALTERED")));
        assertRefused("INPUT_INVALID", "SOURCE_VALIDITY_INVALID", () -> registry.publish("locks", "A", "S", "SC", "1",
                content("L"), T0, T0));
    }

    @Test void missingRevokedAndExpiredSourcesAreRefused() {
        var clock = new SyntheticClock(T0);
        var registry = new SyntheticSourceRegistry(Mode.SYNTHETIC, clock);
        assertRefused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", () -> registry.current("locks"));
        assertRefused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", registry::currentAll);

        var locks = publish(registry, "locks", "1", content("LOCK-SYN-501-R1"));
        registry.revoke("locks", "SYN-REVOKED-FOR-TEST");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> registry.current("locks"));
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> registry.content(locks));
        var again = publish(registry, "locks", "1", content("LOCK-SYN-501-R1"));
        assertEquals(1, again.revocationGeneration(), "a republication after revocation is a new generation");
        assertNotEquals(locks, again);

        clock.advance(Duration.ofMinutes(2));
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE", () -> registry.current("locks"));
    }

    @Test void restoringAnEarlierRevisionIsANewTokenSoAbaIsVisible() {
        var registry = new SyntheticSourceRegistry(Mode.SYNTHETIC, new SyntheticClock(T0));
        var first = publish(registry, "observations", "1", content("OBS-1"));
        publish(registry, "observations", "2", content("OBS-2"));
        var restored = publish(registry, "observations", "1", content("OBS-1"));
        assertEquals(first.revision(), restored.revision());
        assertEquals(first.contentDigest(), restored.contentDigest());
        assertNotEquals(first, restored, "same revision and digest, different issue sequence");
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> registry.content(first));
    }

    @Test void replayReproducesTokensAndDetectsTamperedContent() {
        var clock = new SyntheticClock(T0);
        var registry = new SyntheticSourceRegistry(Mode.SYNTHETIC, clock);
        publish(registry, "travel", "1", content("TRAVEL-SYN-501-R1"));
        publish(registry, "locks", "1", content("LOCK-SYN-501-R1"));
        registry.revoke("locks", "SYN-REVOKED-FOR-TEST");
        publish(registry, "locks", "2", content("LOCK-SYN-501-R2"));

        var replayed = SyntheticSourceRegistry.replay(clock, registry.history(), registry.archive());
        assertEquals(registry.current("travel"), replayed.current("travel"));
        assertEquals(registry.current("locks"), replayed.current("locks"));
        assertEquals(registry.history(), replayed.history());

        var tampered = new LinkedHashMap<>(registry.archive());
        var digest = registry.current("travel").contentDigest();
        tampered.put(digest, content("TRAVEL-SYN-501-R1").put("selection", "MIN"));
        assertRefused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED",
                () -> SyntheticSourceRegistry.replay(clock, registry.history(), tampered));
        var missing = new LinkedHashMap<>(registry.archive());
        missing.remove(digest);
        assertRefused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING",
                () -> SyntheticSourceRegistry.replay(clock, registry.history(), missing));
    }

    @Test void syntheticClockOnlyMovesWhenTold() {
        var clock = new SyntheticClock(T0);
        assertEquals(T0, clock.instant());
        clock.advance(Duration.ofSeconds(119));
        assertEquals(T0.plusSeconds(119), clock.withZone(java.time.ZoneId.of("Asia/Taipei")).instant());
        assertThrows(IllegalArgumentException.class, () -> clock.advance(Duration.ofSeconds(-1)));
    }

    private static SyntheticSourceRegistry.Token publish(SyntheticSourceRegistry registry, String kind, String revision,
                                                         ObjectNode content) {
        return registry.publish(kind, "SYN-AUTHORITY", "SYN-" + kind, "SYN-SCOPE-501", revision, content,
                T0.minusSeconds(60), T0.plusSeconds(120));
    }

    private static ObjectNode content(String spec) {
        return JSON.createObjectNode().put("approval", SyntheticSourceRegistry.APPROVAL).put("specRef", spec);
    }

    private static void assertRefused(String status, String code, org.junit.jupiter.api.function.Executable call) {
        var failure = assertThrows(SchedulerContractException.class, call);
        assertEquals(status, failure.status(), () -> "code=" + failure.code());
        assertEquals(code, failure.code());
    }
}
