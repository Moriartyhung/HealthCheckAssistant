package com.healthcheckassistant.v2.scheduling.oracle;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;

/**
 * Facts the plan-store API needs besides {@link com.healthcheckassistant.v2.scheduling.persistence.PlanStore}: whether a
 * session or task exists, and the session epoch with the database clock, so actual times come from the server.
 */
interface PlanStoreDirectory {
    /** The session epoch and the clock that decides actual times (Oracle: {@code SYSTIMESTAMP}). */
    record SessionClock(OffsetDateTime startsAt, OffsetDateTime now) {
        public SessionClock {
            Objects.requireNonNull(now);
        }
    }

    /** Empty when the session does not exist. */
    Optional<SessionClock> session(String sessionId);

    /** The session that owns {@code taskId}; empty when the task does not exist. */
    Optional<String> sessionOfTask(String taskId);

    /** SELECT-only reads with the writer connection: {@code HC_SESSION} and {@code HC_VISIT_EXAM} of the test owner. */
    final class Oracle implements PlanStoreDirectory {
        private final JdbcTemplate jdbc;
        private final OracleSchedulingSchema schema;

        Oracle(JdbcTemplate jdbc, OracleSchedulingSchema schema) {
            if (schema != OracleSchedulingSchema.HEALTH_CHECK_TEST) {
                throw new IllegalArgumentException("Plan persistence may only read the test owner");
            }
            this.jdbc = Objects.requireNonNull(jdbc);
            this.schema = schema;
        }

        @Override
        public Optional<SessionClock> session(String sessionId) {
            var rows = jdbc.query(schema.qualify("SELECT STARTS_AT, SYSTIMESTAMP FROM @OWNER@.HC_SESSION WHERE SESSION_ID = ?"),
                    (rs, n) -> new SessionClock(rs.getObject(1, OffsetDateTime.class), rs.getObject(2, OffsetDateTime.class)),
                    OraclePlanStore.number(sessionId));
            return rows.stream().findFirst();
        }

        @Override
        public Optional<String> sessionOfTask(String taskId) {
            var rows = jdbc.query(schema.qualify("SELECT SESSION_ID FROM @OWNER@.HC_VISIT_EXAM WHERE TASK_ID = ?"),
                    (rs, n) -> rs.getBigDecimal(1), OraclePlanStore.number(taskId));
            return rows.stream().findFirst().map(BigDecimal::toPlainString);
        }
    }
}
