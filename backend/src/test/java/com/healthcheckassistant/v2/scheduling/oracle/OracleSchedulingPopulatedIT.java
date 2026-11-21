package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.SchedulingInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.CAPACITY_WINDOWS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.TASKS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.VISITS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@EnabledIfSystemProperty(named = "scheduler.oracle.populated", matches = "true")
class OracleSchedulingPopulatedIT {
    private static final OracleSchedulingSchema SCHEMA = OracleSchedulingSchema.HEALTH_CHECK_TEST;
    private static final String MISSING_SESSION = "904400599";

    @Test
    void readsAcceptedFixtureAndKeepsSchedulingEvidenceRequired() throws Exception {
        var env = new StandardEnvironment();
        var dataSource = OracleSchedulingLiveIT.readerDataSource(env);
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseMajorVersion()).isEqualTo(19);
        }
        var jdbc = new NamedParameterJdbcTemplate(dataSource);
        boolean testSchemaOnly = Boolean.getBoolean("scheduler.oracle.populated.testSchemaOnly");
        verifyReader(dataSource, jdbc, testSchemaOnly);
        var scenarios = OracleSchedulingFixture.load();
        for (var entry : scenarios.entrySet()) {
            var scenario = entry.getValue();
            var result = repository(dataSource, jdbc, scenario).read(scenario.sessionId(), scenario.version());
            var facts = OracleSchedulingFixture.assertBaseline(scenario, result);
            verifyInputRecords(entry.getKey(), facts);
            if (testSchemaOnly) verifyWindowAndTravelProjection(facts);
            System.out.println("PASS: " + entry.getKey() + " (12 Java projections and scheduling input records)");
        }

        var main = scenarios.get("MAIN_AB");
        var formal = new OracleSchedulingConfiguration().oracleSchedulingReadRepository(env);
        rejected(formal.read(main.sessionId(), main.version()), "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        var missing = scopedRepository(dataSource, jdbc,
                id -> MISSING_SESSION.equals(id) ? Optional.of(main.aliases()) : Optional.empty());
        rejected(missing.read(MISSING_SESSION, main.version()), "DATA_INCOMPLETE", "SESSION_MISSING");
        var repository = repository(dataSource, jdbc, main);
        var version = main.version();
        var stale = new OracleSchedulingReadRepository.Version(version.rulesetId(), "6", version.stateRev(),
                version.calendarRev(), version.calendarRowVersion(), version.rulesetRowVersion());
        rejected(repository.read(main.sessionId(), stale), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        rejected(repository.read(scenarios.get("GAP_A").sessionId(), version), "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        var duplicateAlias = scopedRepository(dataSource, jdbc,
                id -> Optional.of(Map.of("SYN02F4C-P01", "synthetic-subject-1", "SYN02F4C-P02", "synthetic-subject-1")));
        rejected(duplicateAlias.read(main.sessionId(), version), "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        var evaluations = new AtomicInteger();
        var changedScope = scopedRepository(dataSource, jdbc, id -> evaluations.getAndIncrement() == 0
                ? Optional.of(main.aliases()) : Optional.empty());
        rejected(changedScope.read(main.sessionId(), version), "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        System.out.println("PASS: formal authorization denied; missing, stale and changed scope rejected");
    }

    static void verifyReader(DataSource dataSource, NamedParameterJdbcOperations jdbc) {
        verifyReader(dataSource, jdbc, false);
    }

    private static void verifyReader(DataSource dataSource, NamedParameterJdbcOperations jdbc, boolean testSchemaOnly) {
        OracleSchedulingReadRepository.readOnlyTransaction(dataSource).executeWithoutResult(status -> {
            var sql = jdbc.getJdbcOperations();
            OracleSchedulingLiveIT.verifySession(sql);
            OracleSchedulingLiveIT.verifyGrants(sql);
            if (testSchemaOnly) {
                verifyReadOnlyProjectionMetadata(dataSource, jdbc);
                System.out.println("PASS: test Reader grants and 12 zero-row projections in one read-only transaction");
                status.setRollbackOnly();
                return;
            }
            var probe = catchThrowableOfType(DataAccessException.class,
                    () -> sql.queryForObject("SELECT COUNT(*) FROM HEALTH_CHECK.HC_SESSION WHERE 1=0", Long.class));
            OracleSchedulingLiveIT.assertOracleError(probe, 942, 1031);
            status.setRollbackOnly();
        });
    }

    private static void verifyReadOnlyProjectionMetadata(DataSource dataSource, NamedParameterJdbcOperations jdbc) {
        assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
        var probeId = new BigDecimal("9999999999999999999");
        var parameters = Map.of("session", probeId, "ruleset", probeId, "calendar", probeId,
                "patients", List.of("SYN02F4C-P01"));
        var connection = DataSourceUtils.getConnection(dataSource);
        try {
            OracleSchedulingLiveIT.verifyProjection(jdbc, connection,
                    zeroRows(OracleSchedulingReadRepository.SESSION), parameters, OracleSchedulingLiveIT.HEADER);
            for (var relation : OracleSchedulingReadRepository.Relation.values()) {
                OracleSchedulingLiveIT.verifyProjection(jdbc, connection, zeroRows(relation.sql), parameters,
                        OracleSchedulingLiveIT.PROJECTIONS.get(relation));
            }
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private static String zeroRows(String projection) {
        return "SELECT * FROM (" + projection + ") WHERE 1 = 0";
    }

    private static void verifyWindowAndTravelProjection(OracleSchedulingReadRepository.Facts facts) {
        var capacity = facts.rows().get(CAPACITY_WINDOWS);
        if (!capacity.isEmpty()) {
            assertThat(capacity.stream().map(Row::new)).allSatisfy(window ->
                    assertThat(Duration.between(window.time("OPENS_AT"), window.time("CLOSES_AT")).toSeconds())
                            .isEqualTo(7_200L));
            var block = facts.rows().get(OracleSchedulingReadRepository.Relation.OFFERING_WINDOWS).stream()
                    .map(Row::new).filter(window -> "BLOCK".equals(window.text("WINDOW_KIND")))
                    .findFirst().orElseThrow();
            var start = block.time("OPENS_AT");
            var end = block.time("CLOSES_AT");
            assertThat(Duration.between(start, end).toSeconds()).isEqualTo(1_800L);
            assertThat(isInWindow(start, start, end)).isTrue();
            assertThat(isInWindow(end.minusSeconds(1), start, end)).isTrue();
            assertThat(isInWindow(end, start, end)).isFalse();
        }
        var edges = facts.rows().get(OracleSchedulingReadRepository.Relation.TRAVEL).stream().map(Row::new).toList();
        assertThat(edges).hasSize(2).allSatisfy(edge -> {
            assertThat(edge.text("RECORD_KIND")).isEqualTo("EDGE");
            assertThat(edge.id("FROM_LOCATION_ID")).isNotEqualTo(edge.id("TO_LOCATION_ID"));
            var reverse = edges.stream().filter(other -> other.id("TO_LOCATION_ID").equals(edge.id("FROM_LOCATION_ID"))
                    && other.id("FROM_LOCATION_ID").equals(edge.id("TO_LOCATION_ID"))).findFirst().orElseThrow();
            assertThat(edge.number("MIN_SEC")).isNotEqualTo(reverse.number("MIN_SEC"));
        });
    }

    private static boolean isInWindow(OffsetDateTime time, OffsetDateTime start, OffsetDateTime end) {
        return !time.isBefore(start) && time.isBefore(end);
    }

    static OracleSchedulingReadRepository repository(DataSource dataSource, NamedParameterJdbcOperations jdbc,
                                                      OracleSchedulingFixture.Scenario scenario) {
        return scopedRepository(dataSource, jdbc, id ->
                scenario.sessionId().equals(id) ? Optional.of(scenario.aliases()) : Optional.empty());
    }

    private static OracleSchedulingReadRepository scopedRepository(DataSource dataSource, NamedParameterJdbcOperations jdbc,
                                                                   OracleSchedulingReadRepository.FormalScope scope) {
        return new OracleSchedulingReadRepository(jdbc, OracleSchedulingReadRepository.readOnlyTransaction(dataSource),
                scope, SCHEMA);
    }

    static void rejected(OracleSchedulingReadRepository.Result result, String status, String reason) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.issues()).containsExactly(reason);
        assertThat(result.facts()).isEmpty();
    }

    // Exercise the fields available to the existing draft records. Formal evidence remains absent.
    private static void verifyInputRecords(String name, OracleSchedulingReadRepository.Facts facts) {
        var header = new Row(facts.session());
        var session = new SchedulingInput.Session(header.id("SESSION_ID"), header.id("RULESET_ID"),
                header.text("SESSION_MODE"), header.text("SESSION_STATUS"), header.time("STARTS_AT"),
                header.time("ENDS_AT"), header.text("TIMEZONE_REGION"), header.id("SESSION_ROW_VERSION"),
                header.id("STATE_REV"), header.id("ACTIVE_CAL_REV"));
        var visits = facts.rows().get(VISITS).stream().map(Row::new).map(row -> new SchedulingInput.Visit(
                row.id("VISIT_ID"), row.id("SESSION_ID"), row.id("RULESET_ID"), row.text("SUBJECT_REF"),
                row.id("OCCURRENCE_NO"), row.text("FLOW_MODE"), row.text("STATUS"), row.text("MOBILITY_PROFILE"),
                row.id("ROW_VERSION"), row.time("RELEASE_AT"), row.time("DUE_AT"), null, null)).toList();
        var tasks = facts.rows().get(TASKS).stream().map(Row::new).map(row -> new SchedulingInput.Task(
                row.id("TASK_ID"), row.id("VISIT_ID"), row.id("SESSION_ID"), row.id("RULESET_ID"),
                row.id("EXAM_DEF_ID"), row.id("OCCURRENCE_NO"), row.text("VARIANT_CODE"),
                "Y".equals(row.text("REQUIRED")), row.text("STATUS"), row.time("EARLIEST_START_AT"),
                row.time("LATEST_END_AT"), row.time("COMPLETED_AT"), row.text("SOURCE_KIND"), row.id("ROW_VERSION"))).toList();
        var windows = facts.rows().get(CAPACITY_WINDOWS).stream().map(Row::new).map(row ->
                new SchedulingInput.CapacityWindow(row.id("CP_WINDOW_ID"), row.id("SESSION_ID"), row.id("RULESET_ID"),
                        row.id("CAL_REV"), row.id("CHECKPOINT_ID"), row.time("OPENS_AT"), row.time("CLOSES_AT"),
                        row.number("CAPACITY"), row.text("SOURCE_REF"))).toList();

        assertThat(session.sessionId()).isEqualTo(header.id("SESSION_ID"));
        assertThat(session.stateRev()).isEqualTo(facts.version().stateRev());
        assertThat(session.activeCalRev()).isEqualTo(facts.version().calendarRev());
        if (name.equals("GAP_A")) {
            assertThat(session.startsAt()).isNull();
            assertThat(session.endsAt()).isNull();
            assertThat(visits).isEmpty();
            assertThat(tasks).isEmpty();
            assertThat(windows).isEmpty();
            return;
        }
        assertThat(session.startsAt()).isEqualTo(OffsetDateTime.parse("2035-01-15T08:00:00+08:00"));
        assertThat(visits.get(0).visitId()).isEqualTo("904400601");
        assertThat(visits.get(0).subjectRef()).isEqualTo("synthetic-subject-1");
        assertThat(visits.get(0).demandSource()).isNull();
        assertThat(tasks.get(0).visitId()).isEqualTo(visits.get(0).visitId());
        assertThat(tasks.get(0).examDefId()).isEqualTo("904400301");
        assertThat(tasks.get(0).required()).isTrue();
        assertThat(tasks.get(0).completedAt()).isEqualTo(OffsetDateTime.parse("2035-01-15T08:16:00+08:00"));
        assertThat(tasks.get(1).completedAt()).isNull();
        assertThat(tasks.get(3).required()).isFalse();
        assertThat(windows).extracting(SchedulingInput.CapacityWindow::capacity).containsExactly(2L, 1L);
    }

    private record Row(Map<String, Object> values) {
        String text(String field) { return (String) values.get(field); }
        String id(String field) { return ((BigDecimal) values.get(field)).toPlainString(); }
        Long number(String field) { return ((BigDecimal) values.get(field)).longValueExact(); }
        OffsetDateTime time(String field) {
            var value = text(field);
            return value == null ? null : OffsetDateTime.parse(value);
        }
    }
}
