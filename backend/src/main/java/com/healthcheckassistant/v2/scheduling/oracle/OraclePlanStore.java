package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link PlanStore} on the formal V2 execution tables plus the proposed {@code HC_PLAN_VERSION} / {@code HC_PLAN_SLOT}
 * (docs/v2/integration/v2_1_stage07a_plan_persistence_design.md).
 *
 * <ul>
 *   <li><b>Owner:</b> every identifier is qualified through {@link OracleSchedulingSchema}; only the
 *       {@code HEALTH_CHECK_TEST} owner may be written. {@code HEALTH_CHECK} is refused at construction.</li>
 *   <li><b>Execution contract (Stage 06):</b> {@link #start} writes an {@code IN_PROGRESS} execution with the actual
 *       start and one V2 {@code STARTED} event; {@link #complete} closes that execution with the actual end and one V2
 *       {@code TASK_COMPLETED} event. The planned slot is never used as an actual time, and times after the database
 *       clock are refused.</li>
 *   <li><b>Writes</b> lock {@code HC_SESSION} ({@code FOR UPDATE}), check {@code STATE_REV}, and bump it in the same
 *       transaction; any failure rolls everything back.</li>
 *   <li><b>Reads</b> run in a read-only transaction (Stage 06 uses {@code SET TRANSACTION READ ONLY}) and are retried
 *       if {@code STATE_REV} moved between the first and last statement, so a load never mixes revisions.</li>
 *   <li><b>Restore</b> refuses incomplete history with Stage 06 codes, e.g. a COMPLETED task without both events.</li>
 *   <li><b>Eligibility (07A-3):</b> every write needs a {@code LIVE}/{@code OPEN} session. {@link #activate} also needs each
 *       slot's offering to belong to the task's ruleset and exam definition, and each not-yet-executed task's visit to be
 *       {@code PLANNED} or {@code CHECKED_IN}; {@link #start} and {@link #complete} need the visit to be
 *       {@code CHECKED_IN}, and completion needs exactly one V2 {@code STARTED} event at the execution's start.</li>
 * </ul>
 *
 * <p>Not a Spring bean; nothing in the application constructs it. Verified only against an H2 test double.
 */
public final class OraclePlanStore implements PlanStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int READ_ATTEMPTS = 3;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate write;
    private final TransactionOperations read;
    private final OracleSchedulingSchema schema;

    OraclePlanStore(JdbcTemplate jdbc, PlatformTransactionManager transactions, TransactionOperations read,
                    OracleSchedulingSchema schema) {
        if (schema != OracleSchedulingSchema.HEALTH_CHECK_TEST) {
            throw new IllegalArgumentException("Plan persistence may only write the test owner");
        }
        this.jdbc = Objects.requireNonNull(jdbc);
        this.write = new TransactionTemplate(transactions);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.read = Objects.requireNonNull(read);
        this.schema = schema;
    }

    /** The only factory: the owner must match the test profile through the existing Stage 06 allow-list. */
    static OraclePlanStore forTestOwner(DataSource dataSource, PlatformTransactionManager transactions,
                                        String profile, String owner) {
        var schema = OracleSchedulingSchema.forEnvironment(profile, owner);
        return new OraclePlanStore(new JdbcTemplate(dataSource), transactions,
                OracleSchedulingReadRepository.readOnlyTransaction(dataSource), schema);
    }

    private String q(String sql) { return schema.qualify(sql); }

    // ---------------------------------------------------------------- reads

    private record SessionRow(long revision, OffsetDateTime epoch, String mode, String status) {
        /** Only a LIVE session in OPEN status accepts writes (C_SE_09; DRAFT, CLOSED and ARCHIVED do not). */
        boolean open() { return "LIVE".equals(mode) && "OPEN".equals(status); }
    }
    private record TaskFacts(BigDecimal rulesetId, BigDecimal examDefId, String visitStatus) {}
    private record OfferingFacts(BigDecimal rulesetId, BigDecimal examDefId) {}

    /** Visit states a plan may still schedule pending work for: registered or checked in (V2 visit enum). */
    private static final java.util.Set<String> SCHEDULABLE_VISITS = java.util.Set.of("PLANNED", "CHECKED_IN");
    private record Header(String version, String parent, String runId, String solverStatus, String javaValidation,
                          int basis, String contentHash) {}
    private record TaskRow(String taskId, String status, OffsetDateTime completedAt) {}
    private record ExecutionRow(String id, String taskId, String offeringId, String status, String sourceKind,
                                OffsetDateTime startedAt, OffsetDateTime endedAt) {}
    private record EventRow(String taskId, String executionId, String type, String sourceKind, OffsetDateTime occurredAt,
                            String requestKey, String payloadHash, String actor, String planVersion) {}

    @Override
    public State load(String scope) {
        BigDecimal session = number(scope);
        for (int attempt = 0; attempt < READ_ATTEMPTS; attempt++) {
            var state = read.execute(tx -> {
                var first = session(session, false);
                if (first == null) return State.empty();
                var loaded = loadAt(session, first);
                var last = session(session, false);
                // Under Oracle READ ONLY both reads see one snapshot; elsewhere a commit in between is detected here.
                return last != null && last.revision() == first.revision() ? loaded : null;
            });
            if (state != null) return state;
        }
        throw new Stale();
    }

    private State loadAt(BigDecimal session, SessionRow row) {
        var header = activeHeader(session, false);
        var slotsByVersion = new HashMap<String, Map<String, Slot>>();
        jdbc.query(q("""
                SELECT s.PLAN_VERSION, s.TASK_ID, s.OFFERING_ID, s.START_SEC, s.END_SEC
                FROM @OWNER@.HC_PLAN_SLOT s JOIN @OWNER@.HC_PLAN_VERSION v ON v.PLAN_VERSION = s.PLAN_VERSION
                WHERE v.SESSION_ID = ?
                """), rs -> {
            var slot = new Slot(id(rs.getBigDecimal(2)), id(rs.getBigDecimal(3)), rs.getInt(4), rs.getInt(5));
            slotsByVersion.computeIfAbsent(rs.getString(1), key -> new HashMap<>()).put(slot.taskId(), slot);
        }, session);
        Plan active = null;
        if (header != null) {
            var slots = new ArrayList<>(slotsByVersion.getOrDefault(header.version(), Map.of()).values());
            slots.sort(Comparator.comparingInt(Slot::startSec).thenComparing(Slot::taskId));
            if (!contentHash(slots).equals(header.contentHash())) throw new Refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
            active = new Plan(header.version(), header.parent(), header.runId(), header.solverStatus(), header.javaValidation(), slots);
        }
        var tasks = jdbc.query(q("""
                SELECT TASK_ID, STATUS, COMPLETED_AT FROM @OWNER@.HC_VISIT_EXAM WHERE SESSION_ID = ? ORDER BY TASK_ID
                """), (rs, n) -> new TaskRow(id(rs.getBigDecimal(1)), rs.getString(2),
                rs.getObject(3, OffsetDateTime.class)), session);
        var executions = jdbc.query(q("""
                SELECT EXECUTION_ID, TASK_ID, OFFERING_ID, STATUS, SOURCE_KIND, STARTED_AT, ENDED_AT
                FROM @OWNER@.HC_EXECUTION WHERE SESSION_ID = ?
                """), (rs, n) -> new ExecutionRow(id(rs.getBigDecimal(1)), id(rs.getBigDecimal(2)),
                rs.getBigDecimal(3) == null ? null : id(rs.getBigDecimal(3)), rs.getString(4), rs.getString(5),
                rs.getObject(6, OffsetDateTime.class), rs.getObject(7, OffsetDateTime.class)), session);
        var events = jdbc.query(q("""
                SELECT e.TASK_ID, e.EXECUTION_ID, e.EVENT_TYPE, e.SOURCE_KIND, e.OCCURRED_AT, e.REQUEST_KEY, e.PAYLOAD_HASH,
                       e.ACTOR_REF, e.DETAIL_JSON
                FROM @OWNER@.HC_EXEC_EVENT e JOIN @OWNER@.HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID
                WHERE t.SESSION_ID = ? ORDER BY e.EVENT_ID
                """), (rs, n) -> new EventRow(id(rs.getBigDecimal(1)), rs.getBigDecimal(2) == null ? null : id(rs.getBigDecimal(2)),
                rs.getString(3), rs.getString(4), rs.getObject(5, OffsetDateTime.class), rs.getString(6), rs.getString(7),
                rs.getString(8), planVersion(rs.getString(9))), session);

        var epoch = epoch(row);
        var done = new ArrayList<Done>();
        var open = new ArrayList<Start>();
        for (var task : tasks) {
            var live = executions.stream().filter(e -> e.taskId().equals(task.taskId()) && !"ABORTED".equals(e.status())).toList();
            switch (task.status()) {
                case "PENDING", "CANCELLED", "SKIPPED" -> {
                    if (!live.isEmpty()) throw new Refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
                }
                case "QUEUED" -> throw new Refused("POLICY_UNRESOLVED", "QUEUED_POLICY_UNRESOLVED");
                case "IN_PROGRESS" -> {
                    var execution = single(live, "IN_PROGRESS");
                    var started = event(events, execution, "STARTED", execution.startedAt());
                    if (events.stream().anyMatch(e -> execution.id().equals(e.executionId()) && "TASK_COMPLETED".equals(e.type())))
                        throw new Refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
                    open.add(new Start(task.taskId(), planned(slotsByVersion, started, execution),
                            seconds(epoch, execution.startedAt()), started.planVersion(), started.requestKey(),
                            started.payloadHash(), started.actor()));
                }
                case "COMPLETED" -> {
                    var execution = single(live, "COMPLETED");
                    var started = event(events, execution, "STARTED", execution.startedAt());
                    var ended = event(events, execution, "TASK_COMPLETED", execution.endedAt());
                    if (!execution.startedAt().isBefore(execution.endedAt()))
                        throw new Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_INVALID");
                    if (task.completedAt() == null || !task.completedAt().toInstant().equals(execution.endedAt().toInstant()))
                        throw new Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
                    var slot = planned(slotsByVersion, started, execution);
                    if (!slot.equals(planned(slotsByVersion, ended, execution)))
                        throw new Refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
                    done.add(new Done(
                            new Start(task.taskId(), slot, seconds(epoch, execution.startedAt()), started.planVersion(),
                                    started.requestKey(), started.payloadHash(), started.actor()),
                            new Completion(task.taskId(), slot, seconds(epoch, execution.endedAt()), ended.planVersion(),
                                    ended.requestKey(), ended.payloadHash(), ended.actor())));
                }
                default -> throw new Refused("INPUT_INVALID", "TASK_STATUS_INVALID");
            }
        }
        done.sort(Comparator.comparingInt(d -> d.completion().completedSec()));
        return new State(row.revision(), active, header == null ? 0 : header.basis(), done, open);
    }

    private static ExecutionRow single(List<ExecutionRow> live, String status) {
        if (live.isEmpty()) throw new Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
        if (live.size() > 1 || !status.equals(live.get(0).status())) throw new Refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
        var execution = live.get(0);
        if (!"LIVE".equals(execution.sourceKind()) || execution.offeringId() == null || execution.startedAt() == null
                || ("COMPLETED".equals(status) && execution.endedAt() == null))
            throw new Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
        return execution;
    }

    /** Exactly one V2 event of {@code type} bound to the execution, at exactly the execution's recorded time. */
    private static EventRow event(List<EventRow> events, ExecutionRow execution, String type, OffsetDateTime at) {
        var matching = events.stream().filter(e -> execution.id().equals(e.executionId()) && type.equals(e.type())
                && "V2".equals(e.sourceKind())).toList();
        if (matching.size() > 1) throw new Refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
        if (matching.isEmpty()) throw new Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
        var event = matching.get(0);
        if (event.occurredAt() == null || !event.occurredAt().toInstant().equals(at.toInstant())
                || event.payloadHash() == null || event.planVersion() == null)
            throw new Refused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
        return event;
    }

    /** The planned slot comes from HC_PLAN_SLOT of the version named by the event, never from the actual times. */
    private static Slot planned(Map<String, Map<String, Slot>> slots, EventRow event, ExecutionRow execution) {
        var slot = slots.getOrDefault(event.planVersion(), Map.of()).get(execution.taskId());
        if (slot == null) throw new Refused("DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING");
        if (!slot.offeringId().equals(execution.offeringId())) throw new Refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
        return slot;
    }

    // ---------------------------------------------------------------- writes

    @Override
    public long activate(String scope, Plan plan, long expectedRevision) {
        BigDecimal session = number(scope);
        plan.slots().forEach(slot -> { number(slot.taskId()); number(slot.offeringId()); });
        return Objects.requireNonNull(write.execute(tx -> {
            var row = session(session, true);
            if (row == null || row.revision() != expectedRevision) throw new Stale();
            if (!row.open()) throw new Refused("INPUT_INVALID", "SESSION_NOT_OPEN");
            var current = activeHeader(session, true);
            if (!Objects.equals(current == null ? null : current.version(), plan.parentVersion())) throw new Stale();
            var state = loadAt(session, row);
            for (var slot : plan.slots()) {
                for (var done : state.completed())
                    if (done.taskId().equals(slot.taskId()) && !done.completion().slot().equals(slot))
                        throw new IllegalArgumentException("Plan moves an executed task");
                for (var open : state.inProgress())
                    if (open.taskId().equals(slot.taskId()) && !open.slot().equals(slot))
                        throw new IllegalArgumentException("Plan moves an executed task");
            }
            checkEligibility(session, plan, state);
            long next = row.revision() + 1;
            jdbc.update(q("UPDATE @OWNER@.HC_PLAN_VERSION SET STATUS = 'SUPERSEDED' WHERE SESSION_ID = ? AND STATUS = 'ACTIVE'"), session);
            jdbc.update(q("""
                    INSERT INTO @OWNER@.HC_PLAN_VERSION (PLAN_VERSION, SESSION_ID, PARENT_VERSION, RUN_ID, SOLVER_STATUS,
                      JAVA_VALIDATION, STATUS, STATE_REV, BASIS_COMPLETED, CONTENT_HASH, CREATED_BY)
                    VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, 'plan-store')
                    """), plan.version(), session, plan.parentVersion(), plan.runId(), plan.solverStatus(),
                    plan.javaValidation(), next, state.completed().size(), contentHash(plan.slots()));
            jdbc.batchUpdate(q("""
                    INSERT INTO @OWNER@.HC_PLAN_SLOT (PLAN_VERSION, TASK_ID, OFFERING_ID, START_SEC, END_SEC)
                    SELECT ?, TASK_ID, ?, ?, ? FROM @OWNER@.HC_VISIT_EXAM WHERE TASK_ID = ? AND SESSION_ID = ?
                    """), plan.slots(), 500, (ps, slot) -> {
                ps.setString(1, plan.version());
                ps.setBigDecimal(2, number(slot.offeringId()));
                ps.setInt(3, slot.startSec());
                ps.setInt(4, slot.endSec());
                ps.setBigDecimal(5, number(slot.taskId()));
                ps.setBigDecimal(6, session);
            });
            if (count(q("SELECT COUNT(*) FROM @OWNER@.HC_PLAN_SLOT WHERE PLAN_VERSION = ?"), plan.version()) != plan.slots().size())
                throw new IllegalArgumentException("Plan contains a task outside the session");
            bump(session, row.revision());
            return next;
        }));
    }

    private record Locked(SessionRow session, String status, long rowVersion, BigDecimal visitId, BigDecimal rulesetId,
                          BigDecimal examDefId) {}

    @Override
    public Result start(String scope, Start start, long expectedRevision) {
        BigDecimal session = number(scope);
        BigDecimal task = number(start.taskId());
        BigDecimal offering = number(start.slot().offeringId());
        return write.execute(tx -> {
            var row = session(session, true);
            if (row == null) return new Result(Outcome.STALE_PLAN, 0);
            var replay = replay(session, "STARTED", start.taskId(), start.requestKey(), start.payloadHash(), row);
            if (replay != null) return replay;
            if (!row.open()) return new Result(Outcome.SESSION_NOT_OPEN, row.revision());
            var target = lockTask(task, session, row);
            if (target == null) return new Result(Outcome.NOT_IN_PLAN, row.revision());
            if ("COMPLETED".equals(target.status())) return new Result(Outcome.ALREADY_COMPLETED, row.revision());
            if ("IN_PROGRESS".equals(target.status())) return new Result(Outcome.ALREADY_STARTED, row.revision());
            if (!"CHECKED_IN".equals(visitStatus(target.visitId()))) return new Result(Outcome.VISIT_NOT_ELIGIBLE, row.revision());
            var header = activeHeader(session, false);
            if (row.revision() != expectedRevision || header == null || !header.version().equals(start.planVersion()))
                return new Result(Outcome.STALE_PLAN, row.revision());
            if (!"PENDING".equals(target.status()) || !inPlan(header.version(), start.slot())
                    || count(q("SELECT COUNT(*) FROM @OWNER@.HC_EXECUTION WHERE TASK_ID = ? AND STATUS <> 'ABORTED'"), task) != 0)
                return new Result(Outcome.NOT_IN_PLAN, row.revision());
            var startedAt = epoch(row).plusSeconds(start.startedSec());
            if (!happened(startedAt)) return new Result(Outcome.INVALID_TIME, row.revision());

            var execution = nextId("SQ_EX");
            int attempt = count(q("SELECT COALESCE(MAX(ATTEMPT_NO), 0) + 1 FROM @OWNER@.HC_EXECUTION WHERE TASK_ID = ?"), task);
            jdbc.update(connection -> {
                var ps = connection.prepareStatement(q("""
                        INSERT INTO @OWNER@.HC_EXECUTION (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID,
                          OFFERING_ID, ATTEMPT_NO, STATUS, STARTED_AT, SOURCE_KIND, CREATED_BY, ROW_VERSION)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'IN_PROGRESS', ?, 'LIVE', ?, 0)
                        """));
                ps.setBigDecimal(1, execution); ps.setBigDecimal(2, task); ps.setBigDecimal(3, target.visitId());
                ps.setBigDecimal(4, session); ps.setBigDecimal(5, target.rulesetId()); ps.setBigDecimal(6, target.examDefId());
                ps.setBigDecimal(7, offering); ps.setInt(8, attempt);
                ps.setObject(9, startedAt, Types.TIMESTAMP_WITH_TIMEZONE); ps.setString(10, start.actor());
                return ps;
            });
            insertEvent(task, execution, "STARTED", startedAt, start.actor(), start.requestKey(), start.payloadHash(), start.planVersion());
            setTask(task, "IN_PROGRESS", null, target.rowVersion());
            bump(session, row.revision());
            return new Result(Outcome.APPLIED, row.revision() + 1);
        });
    }

    @Override
    public Result complete(String scope, Completion completion, long expectedRevision) {
        BigDecimal session = number(scope);
        BigDecimal task = number(completion.taskId());
        number(completion.slot().offeringId());
        return write.execute(tx -> {
            var row = session(session, true);
            if (row == null) return new Result(Outcome.STALE_PLAN, 0);
            var replay = replay(session, "TASK_COMPLETED", completion.taskId(), completion.requestKey(),
                    completion.payloadHash(), row);
            if (replay != null) return replay;
            if (!row.open()) return new Result(Outcome.SESSION_NOT_OPEN, row.revision());
            var target = lockTask(task, session, row);
            if (target == null) return new Result(Outcome.NOT_IN_PLAN, row.revision());
            if ("COMPLETED".equals(target.status())) return new Result(Outcome.ALREADY_COMPLETED, row.revision());
            if (!"IN_PROGRESS".equals(target.status())) return new Result(Outcome.NOT_STARTED, row.revision());
            if (!"CHECKED_IN".equals(visitStatus(target.visitId()))) return new Result(Outcome.VISIT_NOT_ELIGIBLE, row.revision());
            var header = activeHeader(session, false);
            if (row.revision() != expectedRevision || header == null || !header.version().equals(completion.planVersion()))
                return new Result(Outcome.STALE_PLAN, row.revision());
            var open = jdbc.query(q("""
                    SELECT EXECUTION_ID, OFFERING_ID, STARTED_AT FROM @OWNER@.HC_EXECUTION
                    WHERE TASK_ID = ? AND STATUS = 'IN_PROGRESS' AND SOURCE_KIND = 'LIVE' FOR UPDATE
                    """), (rs, n) -> new Object[] {rs.getBigDecimal(1), id(rs.getBigDecimal(2)), rs.getObject(3, OffsetDateTime.class)}, task);
            if (open.size() != 1) return new Result(Outcome.NOT_STARTED, row.revision());
            var execution = (BigDecimal) open.get(0)[0];
            var startedAt = (OffsetDateTime) open.get(0)[2];
            // Lawful start history: exactly one V2 STARTED event for this execution, at the execution's actual start.
            var startedEvents = jdbc.query(q("""
                    SELECT OCCURRED_AT FROM @OWNER@.HC_EXEC_EVENT WHERE EXECUTION_ID = ? AND EVENT_TYPE = 'STARTED' AND SOURCE_KIND = 'V2'
                    """), (rs, n) -> rs.getObject(1, OffsetDateTime.class), execution);
            if (startedAt == null || startedEvents.size() != 1 || startedEvents.get(0) == null
                    || !startedEvents.get(0).toInstant().equals(startedAt.toInstant()))
                return new Result(Outcome.NOT_STARTED, row.revision());
            if (!completion.slot().offeringId().equals(open.get(0)[1]) || !inPlan(header.version(), completion.slot()))
                return new Result(Outcome.NOT_IN_PLAN, row.revision());
            var endedAt = epoch(row).plusSeconds(completion.completedSec());
            if (!endedAt.isAfter(startedAt) || !happened(endedAt)) return new Result(Outcome.INVALID_TIME, row.revision());

            int closed = jdbc.update(connection -> {
                var ps = connection.prepareStatement(q("""
                        UPDATE @OWNER@.HC_EXECUTION SET STATUS = 'COMPLETED', ENDED_AT = ?, UPDATED_AT = SYSTIMESTAMP,
                          ROW_VERSION = ROW_VERSION + 1 WHERE EXECUTION_ID = ? AND STATUS = 'IN_PROGRESS'
                        """));
                ps.setObject(1, endedAt, Types.TIMESTAMP_WITH_TIMEZONE);
                ps.setBigDecimal(2, execution);
                return ps;
            });
            if (closed != 1) throw new IllegalStateException("Execution changed during completion");
            insertEvent(task, execution, "TASK_COMPLETED", endedAt, completion.actor(), completion.requestKey(),
                    completion.payloadHash(), completion.planVersion());
            setTask(task, "COMPLETED", endedAt, target.rowVersion());
            bump(session, row.revision());
            return new Result(Outcome.APPLIED, row.revision() + 1);
        });
    }

    // ---------------------------------------------------------------- helpers

    private Result replay(BigDecimal session, String type, String taskId, String key, String hash, SessionRow row) {
        var previous = jdbc.query(q("""
                SELECT e.TASK_ID, e.EVENT_TYPE, e.PAYLOAD_HASH FROM @OWNER@.HC_EXEC_EVENT e
                JOIN @OWNER@.HC_VISIT_EXAM t ON t.TASK_ID = e.TASK_ID
                WHERE e.REQUEST_KEY = ? AND t.SESSION_ID = ?
                """), (rs, n) -> List.of(id(rs.getBigDecimal(1)), rs.getString(2), rs.getString(3)), key, session);
        if (previous.isEmpty()) return null;
        boolean same = previous.size() == 1 && previous.get(0).equals(List.of(taskId, type, hash));
        return new Result(same ? Outcome.REPLAYED : Outcome.KEY_REUSED, row.revision());
    }

    private Locked lockTask(BigDecimal task, BigDecimal session, SessionRow row) {
        var rows = jdbc.query(q("""
                SELECT STATUS, ROW_VERSION, VISIT_ID, RULESET_ID, EXAM_DEF_ID FROM @OWNER@.HC_VISIT_EXAM
                WHERE TASK_ID = ? AND SESSION_ID = ? FOR UPDATE
                """), (rs, n) -> new Locked(row, rs.getString(1), rs.getLong(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                rs.getBigDecimal(5)), task, session);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private String visitStatus(BigDecimal visit) {
        var rows = jdbc.queryForList(q("SELECT STATUS FROM @OWNER@.HC_VISIT WHERE VISIT_ID = ?"), String.class, visit);
        return rows.size() == 1 ? rows.get(0) : null;
    }

    /**
     * B-1 / B-2 for a plan, before anything is written: every slot names a task of this session, its offering serves
     * that task's ruleset and exam definition, and work not yet executed belongs to a visit that can still be scheduled.
     * Executed tasks keep their slot (checked by the caller) whatever their visit has become since.
     */
    private void checkEligibility(BigDecimal session, Plan plan, State state) {
        var tasks = new HashMap<String, TaskFacts>();
        jdbc.query(q("""
                SELECT t.TASK_ID, t.RULESET_ID, t.EXAM_DEF_ID, v.STATUS
                FROM @OWNER@.HC_VISIT_EXAM t JOIN @OWNER@.HC_VISIT v ON v.VISIT_ID = t.VISIT_ID
                WHERE t.SESSION_ID = ?
                """), rs -> {
            tasks.put(id(rs.getBigDecimal(1)), new TaskFacts(rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getString(4)));
        }, session);
        var executed = new java.util.HashSet<String>();
        state.completed().forEach(done -> executed.add(done.taskId()));
        state.inProgress().forEach(open -> executed.add(open.taskId()));
        var offerings = new HashMap<String, OfferingFacts>();
        for (var slot : plan.slots()) {
            var task = tasks.get(slot.taskId());
            if (task == null) throw new IllegalArgumentException("Plan contains a task outside the session");
            var offering = offerings.computeIfAbsent(slot.offeringId(), this::offering);
            if (offering == null || offering.rulesetId().compareTo(task.rulesetId()) != 0
                    || offering.examDefId().compareTo(task.examDefId()) != 0)
                throw new Refused("INPUT_INVALID", "OFFERING_INPUT_INVALID");
            if (!executed.contains(slot.taskId()) && !SCHEDULABLE_VISITS.contains(task.visitStatus()))
                throw new Refused("INPUT_INVALID", "VISIT_NOT_ELIGIBLE");
        }
    }

    private OfferingFacts offering(String offeringId) {
        var rows = jdbc.query(q("SELECT RULESET_ID, EXAM_DEF_ID FROM @OWNER@.HC_OFFERING WHERE OFFERING_ID = ?"),
                (rs, n) -> new OfferingFacts(rs.getBigDecimal(1), rs.getBigDecimal(2)), number(offeringId));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private boolean inPlan(String version, Slot slot) {
        return count(q("""
                SELECT COUNT(*) FROM @OWNER@.HC_PLAN_SLOT WHERE PLAN_VERSION = ? AND TASK_ID = ? AND OFFERING_ID = ?
                AND START_SEC = ? AND END_SEC = ?
                """), version, number(slot.taskId()), number(slot.offeringId()), slot.startSec(), slot.endSec()) == 1;
    }

    /** An actual time must already have happened by the database clock. */
    private boolean happened(OffsetDateTime at) {
        var now = jdbc.queryForObject("SELECT SYSTIMESTAMP FROM DUAL", OffsetDateTime.class);
        return now != null && !at.isAfter(now);
    }

    private void insertEvent(BigDecimal task, BigDecimal execution, String type, OffsetDateTime at, String actor,
                             String key, String hash, String planVersion) {
        String detail;
        try {
            detail = JSON.writeValueAsString(Map.of("planVersion", planVersion));
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
        var eventId = nextId("SQ_EE");
        jdbc.update(connection -> {
            var ps = connection.prepareStatement(q("""
                    INSERT INTO @OWNER@.HC_EXEC_EVENT (EVENT_ID, TASK_ID, EXECUTION_ID, EVENT_TYPE, OCCURRED_AT, RECORDED_AT,
                      SOURCE_KIND, ACTOR_REF, REQUEST_KEY, PAYLOAD_HASH, DETAIL_JSON, CREATED_BY)
                    VALUES (?, ?, ?, ?, ?, SYSTIMESTAMP, 'V2', ?, ?, ?, ?, ?)
                    """));
            ps.setBigDecimal(1, eventId); ps.setBigDecimal(2, task); ps.setBigDecimal(3, execution); ps.setString(4, type);
            ps.setObject(5, at, Types.TIMESTAMP_WITH_TIMEZONE);
            ps.setString(6, actor); ps.setString(7, key); ps.setString(8, hash); ps.setString(9, detail); ps.setString(10, actor);
            return ps;
        });
    }

    private void setTask(BigDecimal task, String status, OffsetDateTime completedAt, long rowVersion) {
        int changed = jdbc.update(connection -> {
            var ps = connection.prepareStatement(q("""
                    UPDATE @OWNER@.HC_VISIT_EXAM SET STATUS = ?, COMPLETED_AT = ?, UPDATED_AT = SYSTIMESTAMP,
                      ROW_VERSION = ROW_VERSION + 1 WHERE TASK_ID = ? AND ROW_VERSION = ?
                    """));
            ps.setString(1, status);
            if (completedAt == null) ps.setNull(2, Types.TIMESTAMP_WITH_TIMEZONE);
            else ps.setObject(2, completedAt, Types.TIMESTAMP_WITH_TIMEZONE);
            ps.setBigDecimal(3, task);
            ps.setLong(4, rowVersion);
            return ps;
        });
        if (changed != 1) throw new IllegalStateException("Task changed during the write");
    }

    private Header activeHeader(BigDecimal session, boolean lock) {
        var rows = jdbc.query(q("""
                SELECT PLAN_VERSION, PARENT_VERSION, RUN_ID, SOLVER_STATUS, JAVA_VALIDATION, BASIS_COMPLETED, CONTENT_HASH
                FROM @OWNER@.HC_PLAN_VERSION WHERE SESSION_ID = ? AND STATUS = 'ACTIVE'
                """) + (lock ? " FOR UPDATE" : ""), (rs, n) -> new Header(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7)), session);
        if (rows.size() > 1) throw new Refused("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
        return rows.isEmpty() ? null : rows.get(0);
    }

    private SessionRow session(BigDecimal session, boolean lock) {
        var rows = jdbc.query(q("SELECT STATE_REV, STARTS_AT, \"MODE\", STATUS FROM @OWNER@.HC_SESSION WHERE SESSION_ID = ?")
                        + (lock ? " FOR UPDATE" : ""),
                (rs, n) -> new SessionRow(rs.getLong(1), rs.getObject(2, OffsetDateTime.class), rs.getString(3), rs.getString(4)),
                session);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void bump(BigDecimal session, long expected) {
        int changed = jdbc.update(q("""
                UPDATE @OWNER@.HC_SESSION SET STATE_REV = STATE_REV + 1, ROW_VERSION = ROW_VERSION + 1,
                  UPDATED_AT = SYSTIMESTAMP WHERE SESSION_ID = ? AND STATE_REV = ?
                """), session, expected);
        if (changed != 1) throw new Stale();
    }

    private BigDecimal nextId(String sequence) {
        return jdbc.queryForObject(q("SELECT @OWNER@." + sequence + ".NEXTVAL FROM DUAL"), BigDecimal.class);
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    /** Integrity check for a stored plan: SHA-256 over its slots in start order. */
    static String contentHash(List<Slot> slots) {
        var sorted = new ArrayList<>(slots);
        sorted.sort(Comparator.comparingInt(Slot::startSec).thenComparing(Slot::taskId));
        var text = new StringBuilder();
        for (var slot : sorted) {
            text.append(slot.taskId()).append(',').append(slot.offeringId()).append(',')
                    .append(slot.startSec()).append(',').append(slot.endSec()).append('\n');
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String planVersion(String json) {
        if (json == null) return null;
        try {
            var node = JSON.readTree(json).path("planVersion");
            return node.isTextual() ? node.asText() : null;
        } catch (JsonProcessingException invalid) {
            return null;
        }
    }

    private static OffsetDateTime epoch(SessionRow row) {
        if (row.epoch() == null) throw new Refused("DATA_INCOMPLETE", "SESSION_WINDOW_MISSING");
        return row.epoch();
    }

    private static int seconds(OffsetDateTime epoch, OffsetDateTime at) {
        var gap = Duration.between(epoch, at);
        if (gap.isNegative() || gap.getNano() != 0) throw new Refused("INPUT_INVALID", "TIME_PRECISION_UNSUPPORTED");
        return Math.toIntExact(gap.getSeconds());
    }

    private static String id(BigDecimal value) {
        return value.toBigIntegerExact().toString();
    }

    /** Formal identifiers are positive NUMBER(19) values; anything else (such as a synthetic "T001") is refused. */
    static BigDecimal number(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Not a formal identifier");
        return new BigDecimal(value);
    }
}
