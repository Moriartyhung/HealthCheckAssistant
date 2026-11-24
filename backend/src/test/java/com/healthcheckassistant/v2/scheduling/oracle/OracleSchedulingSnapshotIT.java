package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.CAPACITY_WINDOWS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@EnabledIfSystemProperty(named = "scheduler.oracle.snapshot", matches = "observe")
class OracleSchedulingSnapshotIT {
    private static final OracleSchedulingSchema SCHEMA = OracleSchedulingSchema.HEALTH_CHECK_TEST;
    private static final long BASE_CAPACITY = 2;
    private static final long CHANGED_CAPACITY = 3;
    private static final BigDecimal WINDOW = BigDecimal.valueOf(904400802);
    private static final String BASE_HASH = "3384E2FEFC13A0CEBAC0557F5B0DA6D2E45AD4E57D06BDBFFFB82107F1BDD6B5";
    private static final String CHANGED_HASH = "80B75C21BD4DD763A676E2DC007010DB2ADC1834A705D1AAC55B08205E2821F9";
    private static final Duration WRITER_TIMEOUT = Duration.ofMinutes(3);

    @Test
    void originalRepositoryTransactionDoesNotSeeIndependentCommit() throws Exception {
        var dataSource = OracleSchedulingLiveIT.readerDataSource(new StandardEnvironment());
        var sql = jdbc(dataSource);
        var jdbc = new NamedParameterJdbcTemplate(sql);
        OracleSchedulingPopulatedIT.verifyReader(dataSource, jdbc);
        var main = OracleSchedulingFixture.load().get("MAIN_AB");
        var repository = OracleSchedulingPopulatedIT.repository(dataSource, jdbc, main);
        var initial = OracleSchedulingFixture.assertBaseline(main, repository.read(main.sessionId(), main.version()));
        var changedVersion = new OracleSchedulingReadRepository.Version(main.version().rulesetId(), "8", "10", "2", "3",
                main.version().rulesetRowVersion());
        var originalState = state(main.version(), BASE_HASH, BASE_CAPACITY);
        var changedState = state(changedVersion, CHANGED_HASH, CHANGED_CAPACITY);
        assertThat(readState(sql)).isEqualTo(originalState);

        var headerReady = new CountDownLatch(1);
        var resumeReader = new CountDownLatch(1);
        var traced = new PausedReader(dataSource, initial.session(), headerReady, resumeReader);
        var executor = Executors.newSingleThreadExecutor(task -> {
            var thread = new Thread(task, "oracle-synthetic-snapshot-reader");
            thread.setDaemon(true);
            return thread;
        });
        try {
            var first = executor.submit(() -> OracleSchedulingPopulatedIT.repository(dataSource, traced, main)
                    .read(main.sessionId(), main.version()));
            if (!headerReady.await(25, TimeUnit.SECONDS)) {
                if (first.isDone()) first.get();
                throw new AssertionError("Reader did not reach its baseline header; writer must stop");
            }
            System.out.println("READY: Reader header read. Apply the approved owner change within 180 seconds.");
            System.out.flush();
            awaitOwnerCommit(sql, originalState, changedState);
            resumeReader.countDown();

            var oldFacts = OracleSchedulingFixture.assertBaseline(main, first.get(35, TimeUnit.SECONDS));
            assertThat(oldFacts).isEqualTo(initial);
            var queries = new ArrayList<String>();
            queries.add(SCHEMA.qualify(OracleSchedulingReadRepository.SESSION));
            for (var relation : OracleSchedulingReadRepository.Relation.values()) {
                queries.add(SCHEMA.qualify(relation.sql));
            }
            assertThat(traced.statements).containsExactlyElementsOf(queries);
            System.out.println("PASS: original Oracle read-only transaction retained all 12 baseline projections");

            var fresh = repository.read(main.sessionId(), changedVersion);
            assertThat(fresh.status()).isEqualTo("DATA_INCOMPLETE");
            assertThat(fresh.issues()).containsExactlyElementsOf(OracleSchedulingFixture.INCOMPLETE);
            assertThat(fresh.facts().orElseThrow()).isEqualTo(expectedChange(initial, changedVersion));
            OracleSchedulingPopulatedIT.rejected(repository.read(main.sessionId(), main.version()),
                    "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
            System.out.println("PASS: new Oracle transaction saw one coherent commit; old version rejected");
        } finally {
            resumeReader.countDown();
            executor.shutdownNow();
            System.out.println("OWNER STEP: if applied, restore the test change and run 03_verify_owner.sql on a fresh connection.");
        }
    }

    private static JdbcTemplate jdbc(DataSource dataSource) {
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(15);
        return jdbc;
    }

    private static Map<String, Object> state(OracleSchedulingReadRepository.Version version, String hash, long capacity) {
        return Map.of("SESSION_ROW_VERSION", new BigDecimal(version.sessionRowVersion()),
                "STATE_REV", new BigDecimal(version.stateRev()), "CALENDAR_ROW_VERSION", new BigDecimal(version.calendarRowVersion()),
                "CALENDAR_HASH", hash, "CAPACITY", BigDecimal.valueOf(capacity));
    }

    private static Map<String, Object> readState(JdbcTemplate sql) {
        return sql.queryForMap("""
                SELECT s.ROW_VERSION AS SESSION_ROW_VERSION, s.STATE_REV,
                       c.ROW_VERSION AS CALENDAR_ROW_VERSION, c.CONTENT_HASH AS CALENDAR_HASH, w.CAPACITY
                FROM HEALTH_CHECK_TEST.HC_SESSION s
                JOIN HEALTH_CHECK_TEST.HC_CAL_REV c ON c.SESSION_ID = s.SESSION_ID
                     AND c.RULESET_ID = s.RULESET_ID AND c.CAL_REV = s.ACTIVE_CAL_REV
                JOIN HEALTH_CHECK_TEST.HC_CP_WINDOW w ON w.SESSION_ID = c.SESSION_ID
                     AND w.RULESET_ID = c.RULESET_ID AND w.CAL_REV = c.CAL_REV
                WHERE s.SESSION_ID = 904400501 AND s.RULESET_ID = 904400101 AND c.CAL_REV = 2
                      AND w.CP_WINDOW_ID = 904400802 AND w.CHECKPOINT_ID = 904400211
                """);
    }

    private static void awaitOwnerCommit(JdbcTemplate sql, Map<String, Object> before,
                                         Map<String, Object> changed) throws InterruptedException {
        long deadline = System.nanoTime() + WRITER_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            var current = readState(sql);
            if (changed.equals(current)) return;
            assertThat(current).as("only the whole original or changed tuple may be visible").isEqualTo(before);
            Thread.sleep(750);
        }
        throw new AssertionError("Timed out waiting for the approved owner commit; verify the fixture before retrying");
    }

    private static OracleSchedulingReadRepository.Facts expectedChange(OracleSchedulingReadRepository.Facts before,
                                                                       OracleSchedulingReadRepository.Version version) {
        var changedState = state(version, CHANGED_HASH, CHANGED_CAPACITY);
        var header = new LinkedHashMap<>(before.session());
        changedState.forEach((name, value) -> {
            if (header.containsKey(name)) header.put(name, value);
        });
        var rows = new EnumMap<>(before.rows());
        rows.put(CAPACITY_WINDOWS, before.rows().get(CAPACITY_WINDOWS).stream().map(row -> {
            if (!WINDOW.equals(row.get("CP_WINDOW_ID"))) return row;
            var updated = new LinkedHashMap<>(row);
            updated.put("CAPACITY", changedState.get("CAPACITY"));
            return (Map<String, Object>) updated;
        }).toList());
        return new OracleSchedulingReadRepository.Facts(version, header, rows);
    }

    private static final class PausedReader extends NamedParameterJdbcTemplate {
        private final DataSource dataSource;
        private final Map<String, Object> baselineHeader;
        private final CountDownLatch headerReady;
        private final CountDownLatch resume;
        private final List<String> statements = new ArrayList<>();
        private Connection transactionConnection;

        private PausedReader(DataSource dataSource, Map<String, Object> baselineHeader,
                             CountDownLatch headerReady, CountDownLatch resume) {
            super(jdbc(dataSource));
            this.dataSource = dataSource;
            this.baselineHeader = baselineHeader;
            this.headerReady = headerReady;
            this.resume = resume;
        }

        @Override
        public List<Map<String, Object>> queryForList(String query, Map<String, ?> parameters) {
            var connection = DataSourceUtils.getConnection(dataSource);
            try {
                assertThat(DataSourceUtils.isConnectionTransactional(connection, dataSource)).isTrue();
                boolean header = statements.isEmpty();
                if (header) {
                    transactionConnection = connection;
                    var rejected = catchThrowableOfType(DataAccessException.class,
                            () -> getJdbcOperations().execute("SET TRANSACTION READ WRITE"));
                    OracleSchedulingLiveIT.assertOracleError(rejected, 1453);
                }
                assertThat(connection == transactionConnection).as("same transaction-bound JDBC connection").isTrue();
                var rows = super.queryForList(query, parameters);
                statements.add(query);
                if (header) {
                    assertThat(rows).as("paused header must still match the verified fixture").containsExactly(baselineHeader);
                    headerReady.countDown();
                    if (!resume.await(WRITER_TIMEOUT.plusSeconds(25).toSeconds(), TimeUnit.SECONDS)) {
                        throw new AssertionError("The paused reader did not receive a confirmed owner commit");
                    }
                }
                return rows;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Paused reader interrupted", interrupted);
            } finally {
                DataSourceUtils.releaseConnection(connection, dataSource);
            }
        }
    }
}
