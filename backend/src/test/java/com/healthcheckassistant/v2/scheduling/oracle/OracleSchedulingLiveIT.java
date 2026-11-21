package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@EnabledIfSystemProperty(named = "scheduler.oracle.live", matches = "true")
class OracleSchedulingLiveIT {
    private static final String PROFILE = "scheduler-oracle-test";
    private static final OracleSchedulingSchema SCHEMA = OracleSchedulingSchema.HEALTH_CHECK_TEST;
    private static final String URL = "jdbc:oracle:thin:@//localhost:1521/orcl";
    private static final String READER = "HC_SCHED_TEST_RO";
    private static final String PROBE_ID = "9999999999999999999";
    private static final String PATIENT = "SYNTHETIC_TEST_ONLY";
    private static final List<String> TABLES = List.of(
            "HC_SESSION", "HC_RULESET", "HC_CAL_REV", "HC_VISIT", "HC_VISIT_EXAM", "HC_VISIT_EVENT",
            "HC_CHECKPOINT", "HC_LOCATION", "HC_EXAM_DEF", "HC_OFFERING", "HC_CP_WINDOW",
            "HC_OFFER_WINDOW", "HC_TRAVEL_TIME", "HC_EXAM_RULE");

    // N = Oracle NUMBER(…,0), C = CHAR, unmarked = VARCHAR2 (including formatted timestamps).
    static final String HEADER = """
            SESSION_ID:N RULESET_ID:N SESSION_MODE SESSION_STATUS STARTS_AT ENDS_AT TIMEZONE_REGION
            STATE_REV:N SESSION_ROW_VERSION:N ACTIVE_CAL_REV:N CALENDAR_ROW_VERSION:N CALENDAR_STATUS
            CALENDAR_HASH CALENDAR_SOURCE_REF PUBLISHED_AT RULESET_STATUS RULESET_ROW_VERSION:N VERSION_CODE
            RULESET_HASH RULESET_SOURCE_REF APPROVED_AT ARRIVAL_ORDER_SCOPE ARRIVAL_ORDER_STRENGTH ARRIVAL_ORDER_PENALTY:N
            """;
    static final Map<OracleSchedulingReadRepository.Relation, String> PROJECTIONS = Map.ofEntries(
            Map.entry(OracleSchedulingReadRepository.Relation.VISITS,
                    "VISIT_ID:N SESSION_ID:N RULESET_ID:N PATIENT_ID OCCURRENCE_NO:N FLOW_MODE STATUS ARRIVAL_SEQ:N CHECKED_IN_AT RELEASE_AT DUE_AT MOBILITY_PROFILE ROW_VERSION:N"),
            Map.entry(OracleSchedulingReadRepository.Relation.TASKS,
                    "TASK_ID:N VISIT_ID:N SESSION_ID:N RULESET_ID:N EXAM_DEF_ID:N OCCURRENCE_NO:N VARIANT_CODE REQUIRED:C STATUS EARLIEST_START_AT LATEST_END_AT COMPLETED_AT SOURCE_KIND ROW_VERSION:N"),
            Map.entry(OracleSchedulingReadRepository.Relation.EVENTS,
                    "VISIT_EVENT_ID:N VISIT_ID:N RULESET_ID:N EVENT_TYPE OCCURRED_AT LOCATION_ID:N SCOPE_GENERATION:N PAYLOAD_HASH SOURCE_REF"),
            Map.entry(OracleSchedulingReadRepository.Relation.STATIONS,
                    "CHECKPOINT_ID:N RULESET_ID:N CHECKPOINT_CODE LOCATION_ID:N SOURCE_REF"),
            Map.entry(OracleSchedulingReadRepository.Relation.LOCATIONS,
                    "LOCATION_ID:N RULESET_ID:N LOCATION_CODE"),
            Map.entry(OracleSchedulingReadRepository.Relation.EXAMS,
                    "EXAM_DEF_ID:N RULESET_ID:N EXAM_CODE FLOW_ROLE FASTING_MODE MIN_FAST_SEC:N"),
            Map.entry(OracleSchedulingReadRepository.Relation.OFFERINGS,
                    "OFFERING_ID:N RULESET_ID:N EXAM_DEF_ID:N CHECKPOINT_ID:N SOURCE_MINUTES:N DURATION_SEC:N RESOURCE_DEMAND:N SOURCE_REF"),
            Map.entry(OracleSchedulingReadRepository.Relation.CAPACITY_WINDOWS,
                    "CP_WINDOW_ID:N SESSION_ID:N RULESET_ID:N CAL_REV:N CHECKPOINT_ID:N OPENS_AT CLOSES_AT CAPACITY:N SOURCE_REF"),
            Map.entry(OracleSchedulingReadRepository.Relation.OFFERING_WINDOWS,
                    "OFFER_WINDOW_ID:N SESSION_ID:N RULESET_ID:N CAL_REV:N OFFERING_ID:N WINDOW_KIND OPENS_AT CLOSES_AT SOURCE_REF"),
            Map.entry(OracleSchedulingReadRepository.Relation.TRAVEL,
                    "TRAVEL_ID:N RULESET_ID:N TRAVEL_CODE RECORD_KIND FROM_LOCATION_ID:N TO_LOCATION_ID:N MOBILITY_PROFILE MIN_SEC:N MAX_SEC:N SOURCE_REF"),
            Map.entry(OracleSchedulingReadRepository.Relation.RULES,
                    "RULE_ID:N RULESET_ID:N RULE_CODE RULE_TYPE FROM_EXAM_ID:N TO_EXAM_ID:N APPLIES_VARIANT FROM_ANCHOR TO_ANCHOR MIN_LAG_SEC:N MAX_LAG_SEC:N LOCAL_TIME STRENGTH PENALTY:N SOURCE_REF"));

    @Test
    void verifiesEmptyTestSchemaThroughJdbc() throws SQLException {
        var env = new StandardEnvironment();
        var dataSource = readerDataSource(env);
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseMajorVersion()).isEqualTo(19);
            verifySession(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        }
        System.out.println("PASS: Oracle 19c JDBC and test reader identity");

        var jdbc = new NamedParameterJdbcTemplate(dataSource);
        var transaction = OracleSchedulingReadRepository.readOnlyTransaction(dataSource);
        var number = new BigDecimal(PROBE_ID);
        var parameters = Map.of("session", number, "ruleset", number, "calendar", number, "patients", List.of(PATIENT));
        transaction.executeWithoutResult(status -> {
            var connection = DataSourceUtils.getConnection(dataSource);
            try {
                var sql = jdbc.getJdbcOperations();
                var secondMode = catchThrowableOfType(DataAccessException.class,
                        () -> sql.execute("SET TRANSACTION READ WRITE"));
                assertOracleError(secondMode, 1453);
                verifySession(sql);
                verifyGrants(sql);
                for (var table : TABLES) {
                    assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + SCHEMA.name() + "." + table, Long.class))
                            .as("empty test table %s", table).isZero();
                }
                verifyProjection(jdbc, connection, OracleSchedulingReadRepository.SESSION, parameters, HEADER);
                for (var relation : OracleSchedulingReadRepository.Relation.values()) {
                    verifyProjection(jdbc, connection, relation.sql, parameters, PROJECTIONS.get(relation));
                }
                var productionProbe = catchThrowableOfType(DataAccessException.class,
                        () -> sql.queryForObject("SELECT COUNT(*) FROM HEALTH_CHECK.HC_SESSION WHERE 1=0", Long.class));
                assertOracleError(productionProbe, 942, 1031);
            } finally {
                status.setRollbackOnly();
                DataSourceUtils.releaseConnection(connection, dataSource);
            }
        });
        System.out.println("PASS: 12 repository projections covering 14 empty tables in one Oracle read-only transaction");
        System.out.println("PASS: test READ grants and production isolation");

        var expected = new OracleSchedulingReadRepository.Version(PROBE_ID, "0", "0", PROBE_ID, "0", "0");
        assertThat(new OracleSchedulingConfiguration().oracleSchedulingReadRepository(env).read(PROBE_ID, expected).status())
                .isEqualTo("ACCESS_DENIED");
        var testRepository = new OracleSchedulingReadRepository(jdbc, transaction,
                session -> PROBE_ID.equals(session) ? Optional.of(Map.of(PATIENT, "synthetic-subject")) : Optional.empty(),
                SCHEMA);
        var result = testRepository.read(PROBE_ID, expected);
        assertThat(result.status()).isEqualTo("DATA_INCOMPLETE");
        assertThat(result.issues()).containsExactly("SESSION_MISSING");
        assertThat(result.facts()).isEmpty();
        System.out.println("PASS: formal scope denied; synthetic probe returned DATA_INCOMPLETE / SESSION_MISSING");
    }

    static javax.sql.DataSource readerDataSource(StandardEnvironment env) {
        assertThat(env.getActiveProfiles()).containsExactly(PROFILE);
        assertThat(URL.equals(env.getProperty("SCHEDULER_ORACLE_URL"))).as("approved local JDBC URL").isTrue();
        assertThat(READER.equals(env.getProperty("SCHEDULER_ORACLE_USERNAME"))).as("test reader").isTrue();
        assertThat(env.getProperty("SCHEDULER_ORACLE_SCHEMA")).isEqualTo(SCHEMA.name());

        return new OracleSchedulingConfiguration().schedulingDataSource(env);
    }

    static void verifySession(JdbcOperations jdbc) {
        var flags = jdbc.queryForObject("""
                SELECT CASE WHEN UPPER(SYS_CONTEXT('USERENV','DB_NAME')) = 'ORCL'
                  AND LOWER(SYS_CONTEXT('USERENV','DB_UNIQUE_NAME')) = 'orcl'
                  AND LOWER(SYS_CONTEXT('USERENV','CON_NAME')) = 'orcl'
                  AND UPPER(SYS_CONTEXT('USERENV','SERVICE_NAME')) IN ('ORCL','SYS$USERS')
                  AND SYS_CONTEXT('USERENV','SESSION_USER') = 'HC_SCHED_TEST_RO'
                  AND SYS_CONTEXT('USERENV','CURRENT_SCHEMA') = 'HC_SCHED_TEST_RO'
                  AND SYS_CONTEXT('USERENV','ISDBA') = 'FALSE'
                  AND SYS_CONTEXT('USERENV','PROXY_USER') IS NULL
                  THEN 1 ELSE 0 END FROM DUAL
                """, Integer.class);
        assertThat(flags).as("expected non-DBA Oracle test session").isEqualTo(1);
    }

    static void verifyGrants(JdbcOperations jdbc) {
        assertThat(jdbc.queryForList("SELECT PRIVILEGE FROM SESSION_PRIVS", String.class))
                .containsExactly("CREATE SESSION");
        assertThat(jdbc.queryForList("SELECT ROLE FROM SESSION_ROLES", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM ALL_COL_PRIVS_RECD WHERE OWNER IN ('HEALTH_CHECK','HEALTH_CHECK_TEST')
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT TABLE_SCHEMA || '.' || TABLE_NAME || ':' || TYPE || ':' || PRIVILEGE || ':' || GRANTEE || ':' || GRANTABLE
                FROM ALL_TAB_PRIVS
                WHERE TABLE_SCHEMA IN ('HEALTH_CHECK','HEALTH_CHECK_TEST')
                  AND GRANTEE IN (USER,'PUBLIC')
                  AND NOT (NVL(TYPE, '#') = 'USER' AND TABLE_NAME = TABLE_SCHEMA AND NVL(GRANTOR, '#') = TABLE_SCHEMA
                        AND GRANTEE = 'PUBLIC' AND PRIVILEGE = 'INHERIT PRIVILEGES' AND NVL(GRANTABLE, '#') = 'NO')
                """, String.class)).containsExactlyInAnyOrderElementsOf(TABLES.stream()
                .map(table -> SCHEMA.name() + "." + table + ":TABLE:READ:" + READER + ":NO").toList());
    }

    static void verifyProjection(NamedParameterJdbcOperations jdbc, Connection connection, String sql,
                                         Map<String, ?> parameters, String projection) {
        jdbc.query(SCHEMA.qualify(sql), parameters, (ResultSetExtractor<Void>) result -> {
            assertThat(DataSourceUtils.getTargetConnection(result.getStatement().getConnection()))
                    .isSameAs(DataSourceUtils.getTargetConnection(connection));
            var metadata = result.getMetaData();
            var columns = projection.strip().split("\\s+");
            assertThat(metadata.getColumnCount()).isEqualTo(columns.length);
            for (int index = 1; index <= columns.length; index++) {
                var field = columns[index - 1].split(":");
                assertThat(metadata.getColumnLabel(index)).isEqualTo(field[0]);
                if (field.length == 1) {
                    assertThat(metadata.getColumnType(index)).as(field[0]).isEqualTo(Types.VARCHAR);
                } else if (field[1].equals("C")) {
                    assertThat(metadata.getColumnType(index)).as(field[0]).isEqualTo(Types.CHAR);
                } else {
                    assertThat(metadata.getColumnType(index)).as(field[0]).isEqualTo(Types.NUMERIC);
                    assertThat(metadata.getScale(index)).as(field[0]).isZero();
                }
            }
            assertThat(result.next()).isFalse();
            return null;
        });
    }

    static void assertOracleError(DataAccessException error, Integer... codes) {
        assertThat(error).as("Oracle rejected the probe").isNotNull();
        assertThat(error.getCause()).isInstanceOfSatisfying(SQLException.class,
                cause -> assertThat(cause.getErrorCode()).isIn(List.of(codes)));
    }
}
