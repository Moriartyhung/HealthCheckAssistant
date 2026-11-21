package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in, read-only verification of the accepted synthetic batch. No cross-schema probes. */
@EnabledIfSystemProperty(named = "scheduler.oracle.snapshotEvidence", matches = "true")
class OracleSchedulingSnapshotEvidenceIT {
    private static final OracleSchedulingSchema SCHEMA = OracleSchedulingSchema.HEALTH_CHECK_TEST;
    private static final Authority TEST_READER = new Authority("SYN-JDBC-TEST-READER", "SYN-UNAPPROVED");

    @Test
    void liveJdbcFactsReachTheStage06d1EvidenceGateAndStayUnpublished() throws Exception {
        var env = new StandardEnvironment();
        var dataSource = OracleSchedulingLiveIT.readerDataSource(env);
        var jdbc = new NamedParameterJdbcTemplate(dataSource);
        var transaction = OracleSchedulingReadRepository.readOnlyTransaction(dataSource);
        transaction.executeWithoutResult(status -> {
            OracleSchedulingLiveIT.verifySession(jdbc.getJdbcOperations());
            OracleSchedulingLiveIT.verifyGrants(jdbc.getJdbcOperations());
            OracleSchedulingPopulatedIT.verifyReadOnlyProjectionMetadata(dataSource, jdbc);
            status.setRollbackOnly();
        });
        System.out.println("PASS: approved test Reader, grants and same-transaction projection metadata");

        var transport = new DynamicReplanFlow((bytes, budget) -> fail("Incomplete JDBC facts reached Stage 05"));
        var scenarios = OracleSchedulingFixture.load();
        for (var entry : scenarios.entrySet()) {
            var scenario = entry.getValue();
            var repository = OracleSchedulingPopulatedIT.repository(dataSource, jdbc, scenario);
            var result = repository.read(scenario.sessionId(), scenario.version());
            var facts = OracleSchedulingFixture.assertBaseline(scenario, result);
            OracleSchedulingPopulatedIT.verifyInputRecords(entry.getKey(), facts);
            OracleSchedulingPopulatedIT.verifyWindowAndTravelProjection(facts);

            var validator = new OfflineEvidenceSnapshotValidator(Clock.systemUTC(),
                    new UnapprovedJdbcSnapshot(facts),
                    Map.of("ruleset", TEST_READER, "calendar", TEST_READER));
            var refused = validator.integrate(scenario.sessionId(), Mode.SYNTHETIC, transport, Duration.ofSeconds(1));
            assertEquals("DATA_INCOMPLETE", refused.outcome());
            assertEquals("SOURCE_EVIDENCE_MISSING", refused.diagnostic());
            assertEquals("NOT_RUN", refused.javaValidation());
            assertEquals("NOT_PUBLISHED", refused.publicationStatus());
            assertNull(refused.receipt());

            var formal = validator.integrate(scenario.sessionId(), Mode.FORMAL, transport, Duration.ofSeconds(1));
            assertEquals("ACCESS_DENIED", formal.outcome());
            assertNull(formal.receipt());
            System.out.println("PASS: " + entry.getKey() + " JDBC facts verified; Stage 06D-1 refused incomplete evidence");
        }

        var scenario = scenarios.get("MAIN_AB");
        var repository = OracleSchedulingPopulatedIT.repository(dataSource, jdbc, scenario);
        var version = scenario.version();
        var oldCalendar = new OracleSchedulingReadRepository.Version(version.rulesetId(), version.sessionRowVersion(),
                version.stateRev(), "1", version.calendarRowVersion(), version.rulesetRowVersion());
        OracleSchedulingPopulatedIT.rejected(repository.read(scenario.sessionId(), oldCalendar),
                "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        OracleSchedulingPopulatedIT.rejected(repository.read(scenarios.get("GAP_A").sessionId(), version),
                "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");

        var evaluations = new AtomicInteger();
        var revoked = new OracleSchedulingReadRepository(jdbc, transaction,
                id -> scenario.sessionId().equals(id) && evaluations.getAndIncrement() == 0
                        ? Optional.of(scenario.aliases()) : Optional.empty(), SCHEMA);
        OracleSchedulingPopulatedIT.rejected(revoked.read(scenario.sessionId(), version),
                "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        assertEquals(2, evaluations.get());
        System.out.println("PASS: live Reader rejected an old calendar and a simulated scope revocation");
    }

    private static final class UnapprovedJdbcSnapshot implements Source {
        private final Manifest manifest;

        UnapprovedJdbcSnapshot(OracleSchedulingReadRepository.Facts facts) {
            var header = facts.session();
            var session = ((java.math.BigDecimal) header.get("SESSION_ID")).toPlainString();
            var scope = new Scope(session, facts.version().rulesetId(), "SYN-06D2C-TEST-SCOPE");
            Instant now = Instant.now();
            var grant = new Grant(scope, "SYN-06D2C-TEST-READER", "1", true, now.minusSeconds(1), now.plusSeconds(60));

            // SQL values are evidence candidates, not an independent scheduling approval or completeness claim.
            manifest = new Manifest(grant, null, null, Map.of(
                    "ruleset", unapproved(scope, facts.version().rulesetRowVersion(),
                            (String) header.get("RULESET_HASH"), (String) header.get("RULESET_SOURCE_REF")),
                    "calendar", unapproved(scope, facts.version().calendarRev(),
                            (String) header.get("CALENDAR_HASH"), (String) header.get("CALENDAR_SOURCE_REF"))));
        }

        private static SourceEvidence unapproved(Scope scope, String revision, String digest, String ref) {
            var proof = new FormalSchedulingSource.Evidence(revision, FormalSchedulingSource.Approval.UNAPPROVED,
                    null, null);
            return new SourceEvidence(proof, TEST_READER, true, scope, digest, Map.of(), null, null, ref, null);
        }

        @Override public Manifest current(String sessionId) {
            assertEquals(manifest.grant().scope().sessionId(), sessionId);
            return manifest;
        }

        @Override public byte[] read(String sessionId, Manifest expected) {
            return fail("Missing evidence must not be replaced by a serialized synthetic snapshot");
        }
    }
}
