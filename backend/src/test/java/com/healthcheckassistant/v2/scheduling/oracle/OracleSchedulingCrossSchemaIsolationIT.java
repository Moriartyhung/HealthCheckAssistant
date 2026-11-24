package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** Opt in only for the separately approved zero-row probe against HC_SESSION. */
@EnabledIfSystemProperty(named = "scheduler.oracle.crossSchemaIsolation", matches = "true")
class OracleSchedulingCrossSchemaIsolationIT {
    private static final String APPROVED_PROBE = "SELECT 1 FROM HEALTH_CHECK.HC_SESSION WHERE 1 = 0";

    @Test
    void testReaderCanReadApprovedTablesAndCannotSelectFromTheSpecifiedSchemaObject() {
        var dataSource = OracleSchedulingLiveIT.readerDataSource(new StandardEnvironment());
        var jdbc = new NamedParameterJdbcTemplate(dataSource);

        OracleSchedulingReadRepository.readOnlyTransaction(dataSource).executeWithoutResult(status -> {
            try {
                var sql = jdbc.getJdbcOperations();
                OracleSchedulingLiveIT.verifySession(sql);
                OracleSchedulingLiveIT.verifyGrants(sql);
                OracleSchedulingPopulatedIT.verifyReadOnlyProjectionMetadata(dataSource, jdbc);
                System.out.println("PASS: test Reader identity, 14 grants and 12 zero-row test projections");

                var denial = catchThrowableOfType(DataAccessException.class, () -> sql.queryForList(APPROVED_PROBE));
                assertThat(denial)
                        .as("The approved zero-row probe must be denied; successful execution signals an isolation anomaly")
                        .isNotNull();
                OracleSchedulingLiveIT.assertOracleError(denial, 942, 1031);
                System.out.printf("PASS: approved HC_SESSION zero-row probe denied (Oracle error %05d)%n",
                        ((SQLException) denial.getCause()).getErrorCode());
            } finally {
                status.setRollbackOnly();
            }
        });
    }
}
