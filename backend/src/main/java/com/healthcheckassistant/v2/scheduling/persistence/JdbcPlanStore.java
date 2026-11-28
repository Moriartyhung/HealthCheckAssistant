package com.healthcheckassistant.v2.scheduling.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link PlanStore} on the formal V2 tables plus the two proposed plan tables
 * ({@code HC_PLAN_VERSION}, {@code HC_PLAN_SLOT}; see docs/v2/integration/v2_1_stage07a_plan_persistence_design.md).
 *
 * <ul>
 *   <li>The scope is an {@code HC_SESSION.SESSION_ID}; {@code HC_SESSION.STATE_REV} is the optimistic revision and
 *       its row lock ({@code FOR UPDATE}) serialises every writer of one session.</li>
 *   <li>A completion is one transaction: {@code HC_EXECUTION} (COMPLETED), {@code HC_EXEC_EVENT} (TASK_COMPLETED,
 *       keyed by REQUEST_KEY), {@code HC_VISIT_EXAM} status guarded by ROW_VERSION, and STATE_REV + 1. Any failure
 *       rolls back all of it. The unique index {@code X_EX_SUCCESS} is the database backstop against a second
 *       successful execution of one task.</li>
 *   <li>Times are stored as timestamps; the solver's seconds are offsets from {@code HC_SESSION.STARTS_AT}.</li>
 * </ul>
 *
 * <p>Not a Spring bean and not wired to any endpoint. Exercised only against an H2 test double; it has not been run
 * against Oracle.
 */
public final class JdbcPlanStore implements PlanStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String S = "HEALTH_CHECK.";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public JdbcPlanStore(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    private record SessionRow(long revision, OffsetDateTime epoch) {}
    private record TaskRow(BigDecimal visitId, BigDecimal rulesetId, BigDecimal examDefId, String status, long rowVersion) {}

    @Override
    public State load(String scope) {
        BigDecimal session = number(scope);
        return tx.execute(status -> {
            var rows = jdbc.query("SELECT STATE_REV, STARTS_AT FROM " + S + "HC_SESSION WHERE SESSION_ID = ?",
                    (rs, n) -> new SessionRow(rs.getLong("STATE_REV"), rs.getObject("STARTS_AT", OffsetDateTime.class)), session);
            if (rows.isEmpty()) return State.empty();
            var row = rows.get(0);
            var header = activeHeader(session, false);
            Plan active = header == null ? null : plan(header);
            long planRevision = header == null ? 0 : header.stateRev;
            return new State(row.revision(), active, planRevision, completions(session, epoch(row)));
        });
    }

    @Override
    public long activate(String scope, Plan plan, long expectedRevision) {
        BigDecimal session = number(scope);
        plan.slots().forEach(slot -> { number(slot.taskId()); number(slot.offeringId()); });
        return Objects.requireNonNull(tx.execute(status -> {
            var row = lockSession(session);
            if (row == null || row.revision() != expectedRevision) throw new Stale();
            var current = activeHeader(session, true);
            if (!Objects.equals(current == null ? null : current.version, plan.parentVersion())) throw new Stale();
            Map<String, Slot> done = new HashMap<>();
            completions(session, epoch(row)).forEach(c -> done.put(c.taskId(), c.slot()));
            for (var slot : plan.slots()) {
                var completedIn = done.get(slot.taskId());
                if (completedIn != null && !completedIn.equals(slot)) throw new IllegalArgumentException("Plan moves a completed task");
            }
            long next = row.revision() + 1;
            jdbc.update("UPDATE " + S + "HC_PLAN_VERSION SET STATUS = 'SUPERSEDED' WHERE SESSION_ID = ? AND STATUS = 'ACTIVE'", session);
            jdbc.update("""
                    INSERT INTO HEALTH_CHECK.HC_PLAN_VERSION
                      (PLAN_VERSION, SESSION_ID, PARENT_VERSION, RUN_ID, SOLVER_STATUS, JAVA_VALIDATION, STATUS, STATE_REV, CREATED_BY)
                    VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?)
                    """, plan.version(), session, plan.parentVersion(), plan.runId(), plan.solverStatus(),
                    plan.javaValidation(), next, "plan-store");
            // A slot is written only for a task of the same session; anything else rolls the plan back.
            jdbc.batchUpdate("""
                    INSERT INTO HEALTH_CHECK.HC_PLAN_SLOT (PLAN_VERSION, TASK_ID, OFFERING_ID, START_SEC, END_SEC)
                    SELECT ?, TASK_ID, ?, ?, ? FROM HEALTH_CHECK.HC_VISIT_EXAM WHERE TASK_ID = ? AND SESSION_ID = ?
                    """, plan.slots(), 500, (ps, slot) -> {
                ps.setString(1, plan.version());
                ps.setBigDecimal(2, number(slot.offeringId()));
                ps.setInt(3, slot.startSec());
                ps.setInt(4, slot.endSec());
                ps.setBigDecimal(5, number(slot.taskId()));
                ps.setBigDecimal(6, session);
            });
            int stored = count("SELECT COUNT(*) FROM " + S + "HC_PLAN_SLOT WHERE PLAN_VERSION = ?", plan.version());
            if (stored != plan.slots().size()) throw new IllegalArgumentException("Plan contains a task outside the session");
            bump(session, row.revision());
            return next;
        }));
    }

    @Override
    public CompletionResult complete(String scope, Completion completion, long expectedRevision) {
        BigDecimal session = number(scope);
        BigDecimal task = number(completion.taskId());
        BigDecimal offering = number(completion.slot().offeringId());
        return tx.execute(status -> {
            var row = lockSession(session);
            if (row == null) return new CompletionResult(CompletionOutcome.STALE_PLAN, 0);
            var replay = jdbc.query("""
                    SELECT e.TASK_ID, e.PAYLOAD_HASH FROM HEALTH_CHECK.HC_EXEC_EVENT e
                    JOIN HEALTH_CHECK.HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID
                    WHERE e.REQUEST_KEY = ? AND e.EVENT_TYPE = 'TASK_COMPLETED' AND t.SESSION_ID = ?
                    """, (rs, n) -> new String[] {rs.getBigDecimal(1).toBigIntegerExact().toString(), rs.getString(2)},
                    completion.requestKey(), session);
            if (!replay.isEmpty()) {
                boolean same = replay.get(0)[0].equals(task.toBigIntegerExact().toString())
                        && replay.get(0)[1].equals(completion.payloadHash());
                return new CompletionResult(same ? CompletionOutcome.REPLAYED : CompletionOutcome.KEY_REUSED, row.revision());
            }
            var tasks = jdbc.query("""
                    SELECT VISIT_ID, RULESET_ID, EXAM_DEF_ID, STATUS, ROW_VERSION FROM HEALTH_CHECK.HC_VISIT_EXAM
                    WHERE TASK_ID = ? AND SESSION_ID = ? FOR UPDATE
                    """, (rs, n) -> new TaskRow(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3),
                    rs.getString(4), rs.getLong(5)), task, session);
            if (tasks.isEmpty()) return new CompletionResult(CompletionOutcome.NOT_IN_PLAN, row.revision());
            var target = tasks.get(0);
            if ("COMPLETED".equals(target.status())) return new CompletionResult(CompletionOutcome.ALREADY_COMPLETED, row.revision());
            var header = activeHeader(session, false);
            if (row.revision() != expectedRevision || header == null || !header.version.equals(completion.planVersion()))
                return new CompletionResult(CompletionOutcome.STALE_PLAN, row.revision());
            int planned = count("""
                    SELECT COUNT(*) FROM HEALTH_CHECK.HC_PLAN_SLOT WHERE PLAN_VERSION = ? AND TASK_ID = ?
                    AND OFFERING_ID = ? AND START_SEC = ? AND END_SEC = ?
                    """, header.version, task, offering, completion.slot().startSec(), completion.slot().endSec());
            if (planned != 1 || !List.of("PENDING", "QUEUED", "IN_PROGRESS").contains(target.status()))
                return new CompletionResult(CompletionOutcome.NOT_IN_PLAN, row.revision());

            var epoch = epoch(row);
            var startedAt = epoch.plusSeconds(completion.slot().startSec());
            var endedAt = epoch.plusSeconds(completion.completedSec());
            var open = jdbc.query("""
                    SELECT EXECUTION_ID FROM HEALTH_CHECK.HC_EXECUTION
                    WHERE TASK_ID = ? AND STATUS IN ('QUEUED', 'IN_PROGRESS') FOR UPDATE
                    """, (rs, n) -> rs.getBigDecimal(1), task);
            BigDecimal execution;
            if (open.isEmpty()) {
                execution = nextId("SQ_EX");
                int attempt = count("SELECT COALESCE(MAX(ATTEMPT_NO), 0) + 1 FROM " + S + "HC_EXECUTION WHERE TASK_ID = ?", task);
                jdbc.update(connection -> {
                    var ps = connection.prepareStatement("""
                            INSERT INTO HEALTH_CHECK.HC_EXECUTION
                              (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, OFFERING_ID, ATTEMPT_NO,
                               STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, CREATED_BY, ROW_VERSION)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'COMPLETED', ?, ?, 'LIVE', ?, 0)
                            """);
                    ps.setBigDecimal(1, execution); ps.setBigDecimal(2, task); ps.setBigDecimal(3, target.visitId());
                    ps.setBigDecimal(4, session); ps.setBigDecimal(5, target.rulesetId()); ps.setBigDecimal(6, target.examDefId());
                    ps.setBigDecimal(7, offering); ps.setInt(8, attempt);
                    ps.setObject(9, startedAt, Types.TIMESTAMP_WITH_TIMEZONE);
                    ps.setObject(10, endedAt, Types.TIMESTAMP_WITH_TIMEZONE);
                    ps.setString(11, completion.actor());
                    return ps;
                });
            } else {
                execution = open.get(0);
                int changed = jdbc.update(connection -> {
                    var ps = connection.prepareStatement("""
                            UPDATE HEALTH_CHECK.HC_EXECUTION SET STATUS = 'COMPLETED', OFFERING_ID = ?,
                              STARTED_AT = COALESCE(STARTED_AT, ?), ENDED_AT = ?, UPDATED_AT = SYSTIMESTAMP,
                              ROW_VERSION = ROW_VERSION + 1
                            WHERE EXECUTION_ID = ?
                            """);
                    ps.setBigDecimal(1, offering);
                    ps.setObject(2, startedAt, Types.TIMESTAMP_WITH_TIMEZONE);
                    ps.setObject(3, endedAt, Types.TIMESTAMP_WITH_TIMEZONE);
                    ps.setBigDecimal(4, execution);
                    return ps;
                });
                if (changed != 1) throw new IllegalStateException("Open execution changed during completion");
            }
            String detail = detail(completion);
            jdbc.update(connection -> {
                var ps = connection.prepareStatement("""
                        INSERT INTO HEALTH_CHECK.HC_EXEC_EVENT
                          (EVENT_ID, TASK_ID, EXECUTION_ID, EVENT_TYPE, OCCURRED_AT, RECORDED_AT, SOURCE_KIND, ACTOR_REF,
                           REQUEST_KEY, PAYLOAD_HASH, DETAIL_JSON, CREATED_BY)
                        VALUES (?, ?, ?, 'TASK_COMPLETED', ?, SYSTIMESTAMP, 'V2', ?, ?, ?, ?, ?)
                        """);
                ps.setBigDecimal(1, nextId("SQ_EE")); ps.setBigDecimal(2, task); ps.setBigDecimal(3, execution);
                ps.setObject(4, endedAt, Types.TIMESTAMP_WITH_TIMEZONE);
                ps.setString(5, completion.actor()); ps.setString(6, completion.requestKey());
                ps.setString(7, completion.payloadHash()); ps.setString(8, detail); ps.setString(9, completion.actor());
                return ps;
            });
            int changed = jdbc.update(connection -> {
                var ps = connection.prepareStatement("""
                        UPDATE HEALTH_CHECK.HC_VISIT_EXAM SET STATUS = 'COMPLETED', COMPLETED_AT = ?, UPDATED_AT = SYSTIMESTAMP,
                          ROW_VERSION = ROW_VERSION + 1
                        WHERE TASK_ID = ? AND ROW_VERSION = ?
                        """);
                ps.setObject(1, endedAt, Types.TIMESTAMP_WITH_TIMEZONE);
                ps.setBigDecimal(2, task);
                ps.setLong(3, target.rowVersion());
                return ps;
            });
            if (changed != 1) throw new IllegalStateException("Task changed during completion");
            bump(session, row.revision());
            return new CompletionResult(CompletionOutcome.APPLIED, row.revision() + 1);
        });
    }

    private static final class Header {
        String version; String parent; String runId; String solverStatus; String javaValidation; long stateRev;
    }

    private Header activeHeader(BigDecimal session, boolean lock) {
        var rows = jdbc.query("""
                SELECT PLAN_VERSION, PARENT_VERSION, RUN_ID, SOLVER_STATUS, JAVA_VALIDATION, STATE_REV
                FROM HEALTH_CHECK.HC_PLAN_VERSION WHERE SESSION_ID = ? AND STATUS = 'ACTIVE'
                """ + (lock ? " FOR UPDATE" : ""), (rs, n) -> {
            var header = new Header();
            header.version = rs.getString(1); header.parent = rs.getString(2); header.runId = rs.getString(3);
            header.solverStatus = rs.getString(4); header.javaValidation = rs.getString(5); header.stateRev = rs.getLong(6);
            return header;
        }, session);
        if (rows.size() > 1) throw new IllegalStateException("More than one active plan");
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Plan plan(Header header) {
        var slots = jdbc.query("""
                SELECT TASK_ID, OFFERING_ID, START_SEC, END_SEC FROM HEALTH_CHECK.HC_PLAN_SLOT
                WHERE PLAN_VERSION = ? ORDER BY START_SEC, TASK_ID
                """, (rs, n) -> new Slot(id(rs, 1), id(rs, 2), rs.getInt(3), rs.getInt(4)), header.version);
        return new Plan(header.version, header.parent, header.runId, header.solverStatus, header.javaValidation, slots);
    }

    private List<Completion> completions(BigDecimal session, OffsetDateTime epoch) {
        var rows = jdbc.query("""
                SELECT t.TASK_ID, x.OFFERING_ID, x.STARTED_AT, x.ENDED_AT, e.REQUEST_KEY, e.PAYLOAD_HASH, e.ACTOR_REF, e.DETAIL_JSON
                FROM HEALTH_CHECK.HC_VISIT_EXAM t
                JOIN HEALTH_CHECK.HC_EXEC_EVENT e ON e.TASK_ID = t.TASK_ID AND e.EVENT_TYPE = 'TASK_COMPLETED'
                JOIN HEALTH_CHECK.HC_EXECUTION x ON x.EXECUTION_ID = e.EXECUTION_ID
                WHERE t.SESSION_ID = ? AND t.STATUS = 'COMPLETED' ORDER BY e.EVENT_ID
                """, (rs, n) -> {
            var detail = readDetail(rs.getString(8));
            String taskId = id(rs, 1);
            int start = seconds(epoch, rs.getObject(3, OffsetDateTime.class));
            var slot = new Slot(taskId, id(rs, 2), start, detail.plannedEndSec());
            return new Completion(taskId, slot, seconds(epoch, rs.getObject(4, OffsetDateTime.class)), detail.planVersion(),
                    rs.getString(5), rs.getString(6), rs.getString(7));
        }, session);
        int completed = count("SELECT COUNT(*) FROM " + S + "HC_VISIT_EXAM WHERE SESSION_ID = ? AND STATUS = 'COMPLETED'", session);
        // A task completed through another path (legacy WS2, import) has no occupancy this store can restore.
        if (completed != rows.size()) throw new IllegalStateException("Completed task without a V2 completion event");
        return rows;
    }

    private SessionRow lockSession(BigDecimal session) {
        var rows = jdbc.query("SELECT STATE_REV, STARTS_AT FROM " + S + "HC_SESSION WHERE SESSION_ID = ? FOR UPDATE",
                (rs, n) -> new SessionRow(rs.getLong(1), rs.getObject(2, OffsetDateTime.class)), session);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void bump(BigDecimal session, long expected) {
        int changed = jdbc.update("""
                UPDATE HEALTH_CHECK.HC_SESSION SET STATE_REV = STATE_REV + 1, ROW_VERSION = ROW_VERSION + 1,
                  UPDATED_AT = SYSTIMESTAMP WHERE SESSION_ID = ? AND STATE_REV = ?
                """, session, expected);
        if (changed != 1) throw new Stale();
    }

    private BigDecimal nextId(String sequence) {
        return jdbc.queryForObject("SELECT " + S + sequence + ".NEXTVAL FROM DUAL", BigDecimal.class);
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private record Detail(String planVersion, int plannedEndSec) {}

    private static String detail(Completion completion) {
        try {
            return JSON.writeValueAsString(Map.of("planVersion", completion.planVersion(),
                    "plannedEndSec", completion.slot().endSec()));
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Detail readDetail(String json) {
        try {
            var node = JSON.readTree(json == null ? "{}" : json);
            if (!node.path("planVersion").isTextual() || !node.path("plannedEndSec").canConvertToInt())
                throw new IllegalStateException("Completion event lacks plan detail");
            return new Detail(node.get("planVersion").asText(), node.get("plannedEndSec").asInt());
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Completion event detail is not JSON", invalid);
        }
    }

    private static OffsetDateTime epoch(SessionRow row) {
        if (row.epoch() == null) throw new IllegalStateException("Session has no start time");
        return row.epoch();
    }

    private static int seconds(OffsetDateTime epoch, OffsetDateTime at) {
        var gap = Duration.between(epoch, at);
        if (gap.isNegative() || gap.getNano() != 0) throw new IllegalStateException("Time is not a whole second after the session start");
        return Math.toIntExact(gap.getSeconds());
    }

    private static String id(ResultSet rs, int column) throws SQLException {
        return rs.getBigDecimal(column).toBigIntegerExact().toString();
    }

    /** Formal identifiers are positive NUMBER(19) values; anything else (such as a synthetic "T001") is refused. */
    static BigDecimal number(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Not a formal identifier");
        return new BigDecimal(value);
    }

}
