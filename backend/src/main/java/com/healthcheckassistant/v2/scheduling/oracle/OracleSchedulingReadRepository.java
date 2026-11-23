package com.healthcheckassistant.v2.scheduling.oracle;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Reads Oracle facts for inspection. The result carries no formal source attestation. */
public final class OracleSchedulingReadRepository {
    private static final String SCHEMA = "@OWNER@.";
    static final String SESSION = """
            SELECT s.SESSION_ID, s.RULESET_ID, s."MODE" AS SESSION_MODE, s.STATUS AS SESSION_STATUS,
                   TO_CHAR(s.STARTS_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM') AS STARTS_AT,
                   TO_CHAR(s.ENDS_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM') AS ENDS_AT,
                   s.TIMEZONE_REGION, s.STATE_REV, s.ROW_VERSION AS SESSION_ROW_VERSION,
                   s.ACTIVE_CAL_REV, c.ROW_VERSION AS CALENDAR_ROW_VERSION, c.STATUS AS CALENDAR_STATUS,
                   c.CONTENT_HASH AS CALENDAR_HASH, c.SOURCE_REF AS CALENDAR_SOURCE_REF,
                   TO_CHAR(c.PUBLISHED_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM') AS PUBLISHED_AT,
                   r.STATUS AS RULESET_STATUS, r.ROW_VERSION AS RULESET_ROW_VERSION, r.VERSION_CODE,
                   r.SOURCE_HASH AS RULESET_HASH, r.SOURCE_REF AS RULESET_SOURCE_REF,
                   TO_CHAR(r.APPROVED_AT, 'YYYY-MM-DD"T"HH24:MI:SS.FF6TZH:TZM') AS APPROVED_AT,
                   r.ARRIVAL_ORDER_SCOPE, r.ARRIVAL_ORDER_STRENGTH, r.ARRIVAL_ORDER_PENALTY
            FROM @OWNER@.HC_SESSION s
            JOIN @OWNER@.HC_RULESET r ON r.RULESET_ID = s.RULESET_ID
            LEFT JOIN @OWNER@.HC_CAL_REV c ON c.SESSION_ID = s.SESSION_ID
                 AND c.RULESET_ID = s.RULESET_ID AND c.CAL_REV = s.ACTIVE_CAL_REV
            WHERE s.SESSION_ID = :session
            """;
    private static final String VISIT_SCOPE = """
            WHERE v.SESSION_ID = :session AND v.RULESET_ID = :ruleset
              AND v.PATIENT_ID IN (:patients)
            """;

    private static final String EXECUTION_JOIN = """
            JOIN @OWNER@.HC_VISIT v ON e.VISIT_ID = v.VISIT_ID
                 AND e.SESSION_ID = v.SESSION_ID AND e.RULESET_ID = v.RULESET_ID
            """;
    private static final String EXECUTIONS = select("e", "EXECUTION_ID SESSION_ID RULESET_ID VISIT_ID TASK_ID "
            + "EXAM_DEF_ID OFFERING_ID ATTEMPT_NO STATUS QUEUED_AT STARTED_AT ENDED_AT SOURCE_KIND ROW_VERSION",
            "HC_SCHED_EXEC_RO e " + EXECUTION_JOIN, VISIT_SCOPE);
    private static final String EXECUTION_EVENTS = select("e", "EVENT_ID SESSION_ID RULESET_ID VISIT_ID TASK_ID "
            + "EXECUTION_ID BOUND_EXECUTION_ID EVENT_TYPE OCCURRED_AT RECORDED_AT SOURCE_KIND PAYLOAD_HASH",
            "HC_SCHED_EXEC_EVENT_RO e " + EXECUTION_JOIN, VISIT_SCOPE);

    public enum Relation {
        VISITS("v", "VISIT_ID SESSION_ID RULESET_ID PATIENT_ID OCCURRENCE_NO FLOW_MODE STATUS ARRIVAL_SEQ "
                + "CHECKED_IN_AT RELEASE_AT DUE_AT MOBILITY_PROFILE ROW_VERSION", "HC_VISIT v", VISIT_SCOPE),
        TASKS("e", "TASK_ID VISIT_ID SESSION_ID RULESET_ID EXAM_DEF_ID OCCURRENCE_NO VARIANT_CODE REQUIRED STATUS "
                + "EARLIEST_START_AT LATEST_END_AT COMPLETED_AT SOURCE_KIND ROW_VERSION",
                "HC_VISIT_EXAM e JOIN @OWNER@.HC_VISIT v ON e.VISIT_ID = v.VISIT_ID "
                        + "AND e.SESSION_ID = v.SESSION_ID AND e.RULESET_ID = v.RULESET_ID", VISIT_SCOPE),
        EVENTS("e", "VISIT_EVENT_ID VISIT_ID RULESET_ID EVENT_TYPE OCCURRED_AT LOCATION_ID SCOPE_GENERATION PAYLOAD_HASH SOURCE_REF",
                "HC_VISIT_EVENT e JOIN @OWNER@.HC_VISIT v ON e.VISIT_ID = v.VISIT_ID AND e.RULESET_ID = v.RULESET_ID",
                VISIT_SCOPE.stripTrailing() + " AND e.EVENT_TYPE IN ('ARRIVED', 'LOCATION_OBSERVED')"),
        STATIONS("CHECKPOINT_ID RULESET_ID CHECKPOINT_CODE LOCATION_ID SOURCE_REF", "HC_CHECKPOINT"),
        LOCATIONS("LOCATION_ID RULESET_ID LOCATION_CODE", "HC_LOCATION"),
        EXAMS("EXAM_DEF_ID RULESET_ID EXAM_CODE FLOW_ROLE FASTING_MODE MIN_FAST_SEC", "HC_EXAM_DEF"),
        OFFERINGS("OFFERING_ID RULESET_ID EXAM_DEF_ID CHECKPOINT_ID SOURCE_MINUTES DURATION_SEC RESOURCE_DEMAND SOURCE_REF", "HC_OFFERING"),
        CAPACITY_WINDOWS("w", "CP_WINDOW_ID SESSION_ID RULESET_ID CAL_REV CHECKPOINT_ID OPENS_AT CLOSES_AT CAPACITY SOURCE_REF",
                "HC_CP_WINDOW w", "WHERE w.SESSION_ID = :session AND w.RULESET_ID = :ruleset AND w.CAL_REV = :calendar"),
        OFFERING_WINDOWS("w", "OFFER_WINDOW_ID SESSION_ID RULESET_ID CAL_REV OFFERING_ID WINDOW_KIND OPENS_AT CLOSES_AT SOURCE_REF",
                "HC_OFFER_WINDOW w", "WHERE w.SESSION_ID = :session AND w.RULESET_ID = :ruleset AND w.CAL_REV = :calendar"),
        TRAVEL("t", "TRAVEL_ID RULESET_ID TRAVEL_CODE RECORD_KIND FROM_LOCATION_ID TO_LOCATION_ID MOBILITY_PROFILE MIN_SEC MAX_SEC SOURCE_REF",
                "HC_TRAVEL_TIME t", "WHERE t.RULESET_ID = :ruleset AND t.RECORD_KIND = 'EDGE'"),
        RULES("RULE_ID RULESET_ID RULE_CODE RULE_TYPE FROM_EXAM_ID TO_EXAM_ID APPLIES_VARIANT "
                + "FROM_ANCHOR TO_ANCHOR MIN_LAG_SEC MAX_LAG_SEC LOCAL_TIME STRENGTH PENALTY SOURCE_REF", "HC_EXAM_RULE");

        final String sql;
        Relation(String columns, String table) {
            this("d", columns, table + " d", "WHERE d.RULESET_ID = :ruleset");
        }
        Relation(String alias, String columns, String table, String scope) {
            sql = select(alias, columns, table, scope);
        }
    }

    private static String select(String alias, String columns, String table, String scope) {
        var names = columns.split(" ");
        var select = new ArrayList<String>();
        for (var name : names) {
            String column = alias + "." + name;
            select.add(name.endsWith("_AT")
                    ? "TO_CHAR(" + column + ", 'YYYY-MM-DD\"T\"HH24:MI:SS.FF6TZH:TZM') AS " + name
                    : column);
        }
        return "SELECT " + String.join(", ", select) + " FROM " + SCHEMA + table + " " + scope
                + " ORDER BY " + alias + "." + names[0];
    }

    public record Version(String rulesetId, String sessionRowVersion, String stateRev, String calendarRev,
                          String calendarRowVersion, String rulesetRowVersion) {
        boolean valid() {
            return id(rulesetId) && revision(sessionRowVersion) && revision(stateRev) && id(calendarRev)
                    && revision(calendarRowVersion) && revision(rulesetRowVersion);
        }
    }

    public record Facts(Version version, Map<String, Object> session, Map<Relation, List<Map<String, Object>>> rows) {
        public Facts {
            session = immutableRow(session);
            var copy = new EnumMap<Relation, List<Map<String, Object>>>(Relation.class);
            rows.forEach((key, values) -> copy.put(key, values.stream().map(OracleSchedulingReadRepository::immutableRow).toList()));
            rows = Collections.unmodifiableMap(copy);
        }
        @Override public String toString() { return "OracleSchedulingFacts[redacted]"; }
    }

    public record Result(String status, Optional<Facts> facts, List<String> issues) {
        public Result { issues = List.copyOf(issues); }
        @Override public String toString() { return "OracleSchedulingReadResult[" + status + "]"; }
    }

    record Attempt(String id, String taskId, String visitId, String examId, String occurrence,
                   String offeringId, String attemptNo, String status, String queuedAt, String startedAt,
                   String endedAt, String sourceKind, String rowVersion) {
        @Override public String toString() { return "OracleExecutionAttempt[redacted]"; }
    }

    record ExecutionEvent(String id, String taskId, String attemptId, String type, String occurredAt,
                          String recordedAt, String sourceKind, String payloadHash) {
        @Override public String toString() { return "OracleExecutionEvent[redacted]"; }
    }

    record ExecutionRead(Result base, List<Attempt> attempts, List<ExecutionEvent> events) {
        ExecutionRead {
            attempts = List.copyOf(attempts);
            events = List.copyOf(events);
        }

        @Override public String toString() { return "OracleExecutionRead[" + base.status() + "]"; }
    }

    /** Future formal authorization boundary. Keys are internal IDs and values are scoped aliases. */
    @FunctionalInterface
    interface FormalScope {
        Optional<Map<String, String>> aliases(String sessionId);
    }

    private final NamedParameterJdbcOperations jdbc;
    private final TransactionOperations transaction;
    private final FormalScope authorization;
    private final OracleSchedulingSchema schema;

    /** Deliberately unwired. Until formal authorization exists, every request is denied. */
    OracleSchedulingReadRepository(DataSource dataSource, OracleSchedulingSchema schema) {
        this(new NamedParameterJdbcTemplate(dataSource), readOnlyTransaction(dataSource), session -> Optional.empty(), schema);
    }

    OracleSchedulingReadRepository(NamedParameterJdbcOperations jdbc, TransactionOperations transaction,
                                  FormalScope authorization, OracleSchedulingSchema schema) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.transaction = Objects.requireNonNull(transaction);
        this.authorization = Objects.requireNonNull(authorization);
        this.schema = Objects.requireNonNull(schema);
    }

    static TransactionTemplate readOnlyTransaction(DataSource dataSource) {
        var manager = new JdbcTransactionManager(dataSource);
        manager.setEnforceReadOnly(true); // Oracle SET TRANSACTION READ ONLY supplies one view for all SELECTs.
        var template = new TransactionTemplate(manager);
        template.setReadOnly(true);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    public Result read(String sessionId, Version expected) {
        if (!id(sessionId) || expected == null || !expected.valid()) {
            return reject("INPUT_INVALID", "INVALID_SESSION_OR_VERSION");
        }
        var aliases = currentAliases(sessionId);
        if (aliases.isEmpty()) {
            return reject("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        }
        var result = Objects.requireNonNull(transaction.execute(tx -> readFacts(sessionId, expected, aliases)));
        // Diagnostics also reveal scoped information and require authorization at return time.
        if (!aliases.equals(currentAliases(sessionId))) {
            return reject("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        }
        return result;
    }

    private Map<String, String> currentAliases(String sessionId) {
        var map = authorization.aliases(sessionId).map(Map::copyOf).orElseGet(Map::of);
        return aliasesValid(map) ? map : Map.of();
    }

    private static boolean aliasesValid(Map<String, String> map) {
        return !(map.size() > 1000 || map.entrySet().stream().anyMatch(entry ->
                entry.getKey().isBlank() || entry.getKey().length() > 20 || entry.getValue().isBlank()
                        || map.containsKey(entry.getValue()))
                || map.values().stream().distinct().count() != map.size());
    }

    boolean executionReadEnabled() {
        return schema == OracleSchedulingSchema.HEALTH_CHECK_TEST;
    }

    // Invoked only by the evidence-gated service. The existing read() retains its 14-table boundary.
    ExecutionRead readExecution(String sessionId, Version expected, Map<String, String> aliases) {
        if (!executionReadEnabled() || aliases.isEmpty() || !aliasesValid(aliases)) {
            return executionRefusal("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        }
        if (!id(sessionId) || expected == null || !expected.valid()) {
            return executionRefusal("INPUT_INVALID", "INVALID_SESSION_OR_VERSION");
        }

        try {
            return Objects.requireNonNull(transaction.execute(tx -> readExecutionFacts(sessionId, expected, aliases)));
        } catch (DataAccessException | TransactionException unavailable) {
            return executionRefusal("DATA_INCOMPLETE", "EXECUTION_READ_UNAVAILABLE");
        }
    }

    private ExecutionRead readExecutionFacts(String sessionId, Version expected, Map<String, String> aliases) {
        var base = readFacts(sessionId, expected, aliases);
        if (base.facts().isEmpty()) return new ExecutionRead(base, List.of(), List.of());
        var facts = base.facts().orElseThrow();
        var tasks = new LinkedHashMap<String, Map<String, Object>>();
        for (var task : facts.rows().get(Relation.TASKS)) {
            String taskId = number(task, "TASK_ID");
            if (!id(taskId) || !id(number(task, "EXAM_DEF_ID")) || !id(number(task, "OCCURRENCE_NO"))
                    || !revision(number(task, "ROW_VERSION")) || string(task, "STATUS") == null
                    || tasks.putIfAbsent(taskId, task) != null) {
                return executionRefusal("DATA_INCOMPLETE", "EXECUTION_TASK_UNVERIFIED");
            }
        }
        if (tasks.isEmpty()) return executionRefusal("DATA_INCOMPLETE", "SCOPED_TASKS_MISSING");

        var parameters = Map.of("session", new BigDecimal(sessionId), "ruleset", new BigDecimal(expected.rulesetId()),
                "patients", aliases.keySet().stream().sorted().toList());
        var attempts = new LinkedHashMap<String, Attempt>();
        for (var row : jdbc.queryForList(schema.qualify(EXECUTIONS), parameters)) {
            String taskId = number(row, "TASK_ID");
            var task = tasks.get(taskId);
            if (!sameTaskScope(row, task, sessionId, expected.rulesetId())) {
                return executionRefusal("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            }
            if (!Objects.equals(number(task, "EXAM_DEF_ID"), number(row, "EXAM_DEF_ID"))) {
                return executionRefusal("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
            }
            String executionId = number(row, "EXECUTION_ID");
            if (!id(executionId) || !id(number(row, "ATTEMPT_NO")) || !id(number(task, "OCCURRENCE_NO"))
                    || !revision(number(row, "ROW_VERSION")) || !id(number(task, "EXAM_DEF_ID"))) {
                return executionRefusal("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING");
            }
            var attempt = new Attempt(executionId, taskId, number(task, "VISIT_ID"), number(task, "EXAM_DEF_ID"),
                    number(task, "OCCURRENCE_NO"), number(row, "OFFERING_ID"), number(row, "ATTEMPT_NO"),
                    string(row, "STATUS"), string(row, "QUEUED_AT"), string(row, "STARTED_AT"),
                    string(row, "ENDED_AT"), string(row, "SOURCE_KIND"), number(row, "ROW_VERSION"));
            if (attempts.putIfAbsent(executionId, attempt) != null) {
                return executionRefusal("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");
            }
        }

        var events = new ArrayList<ExecutionEvent>();
        var eventIds = new HashSet<String>();
        for (var row : jdbc.queryForList(schema.qualify(EXECUTION_EVENTS), parameters)) {
            String taskId = number(row, "TASK_ID");
            if (!sameTaskScope(row, tasks.get(taskId), sessionId, expected.rulesetId())) {
                return executionRefusal("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            }
            String eventId = number(row, "EVENT_ID");
            String attemptId = number(row, "EXECUTION_ID");
            String bound = number(row, "BOUND_EXECUTION_ID");
            String eventType = string(row, "EVENT_TYPE");
            var attempt = attempts.get(attemptId);
            if ((attemptId != null && (bound == null || attempt == null))
                    || (attemptId == null && "V2".equals(string(row, "SOURCE_KIND"))
                        && eventType != null && List.of("QUEUED", "STARTED", "TASK_COMPLETED", "ABORTED").contains(eventType))) {
                return executionRefusal("DATA_INCOMPLETE", "EXECUTION_EVENT_UNBOUND");
            }
            if (!Objects.equals(attemptId, bound) || (attempt != null && !taskId.equals(attempt.taskId()))) {
                return executionRefusal("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            }
            if (eventType == null || !id(eventId) || !eventIds.add(eventId)) {
                return executionRefusal("DATA_INCOMPLETE", "EXECUTION_HISTORY_INVALID");
            }
            events.add(new ExecutionEvent(eventId, taskId, attemptId, eventType, string(row, "OCCURRED_AT"),
                    string(row, "RECORDED_AT"), string(row, "SOURCE_KIND"), string(row, "PAYLOAD_HASH")));
        }
        return new ExecutionRead(base, List.copyOf(attempts.values()), events);
    }

    private static boolean sameTaskScope(Map<String, Object> row, Map<String, Object> task, String session, String ruleset) {
        return task != null && session.equals(number(row, "SESSION_ID")) && ruleset.equals(number(row, "RULESET_ID"))
                && Objects.equals(number(row, "VISIT_ID"), number(task, "VISIT_ID"));
    }

    static String string(Map<String, Object> row, String key) {
        return row.get(key) instanceof String value ? value : null;
    }

    private static ExecutionRead executionRefusal(String status, String issue) {
        return new ExecutionRead(reject(status, issue), List.of(), List.of());
    }

    private Result readFacts(String sessionId, Version expected, Map<String, String> aliases) {
        var headers = jdbc.queryForList(schema.qualify(SESSION), Map.of("session", new BigDecimal(sessionId)));
        if (headers.isEmpty()) return reject("DATA_INCOMPLETE", "SESSION_MISSING");
        if (headers.size() != 1) return reject("INPUT_INVALID", "SESSION_NOT_UNIQUE");
        var session = headers.get(0);
        if (!sessionId.equals(number(session, "SESSION_ID"))) return reject("ACCESS_DENIED", "SESSION_SCOPE_MISMATCH");
        if (!"APPROVED".equals(session.get("RULESET_STATUS"))) return reject("DATA_INCOMPLETE", "RULESET_UNAPPROVED");
        if (!"PUBLISHED".equals(session.get("CALENDAR_STATUS"))) return reject("DATA_INCOMPLETE", "CALENDAR_UNPUBLISHED");
        var actual = new Version(number(session, "RULESET_ID"), number(session, "SESSION_ROW_VERSION"),
                number(session, "STATE_REV"), number(session, "ACTIVE_CAL_REV"),
                number(session, "CALENDAR_ROW_VERSION"), number(session, "RULESET_ROW_VERSION"));
        if (!actual.valid()) return reject("DATA_INCOMPLETE", "SOURCE_VERSION_MISSING");
        if (!expected.equals(actual)) return reject("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");

        var parameters = Map.of("session", new BigDecimal(sessionId), "ruleset", new BigDecimal(actual.rulesetId()),
                "calendar", new BigDecimal(actual.calendarRev()), "patients", aliases.keySet().stream().sorted().toList());
        var rows = new EnumMap<Relation, List<Map<String, Object>>>(Relation.class);
        var visitIds = new HashSet<String>();
        for (var relation : Relation.values()) {
            var selected = new ArrayList<Map<String, Object>>();
            for (var row : jdbc.queryForList(schema.qualify(relation.sql), parameters)) {
                if (!actual.rulesetId().equals(number(row, "RULESET_ID"))
                        || (sessionScoped(relation) && !sessionId.equals(number(row, "SESSION_ID")))) {
                    return reject("ACCESS_DENIED", "SESSION_SCOPE_MISMATCH");
                }
                if ((relation == Relation.CAPACITY_WINDOWS || relation == Relation.OFFERING_WINDOWS)
                        && !actual.calendarRev().equals(number(row, "CAL_REV"))) {
                    return reject("STALE_SNAPSHOT", "CALENDAR_VERSION_CHANGED");
                }
                if (relation == Relation.VISITS) {
                    String alias = aliases.get(row.get("PATIENT_ID"));
                    String visitId = number(row, "VISIT_ID");
                    if (alias == null || !id(visitId) || !visitIds.add(visitId)) {
                        return reject("ACCESS_DENIED", "VISIT_SCOPE_MISMATCH");
                    }
                    var masked = new LinkedHashMap<>(row);
                    masked.remove("PATIENT_ID");
                    masked.put("SUBJECT_REF", alias);
                    selected.add(masked);
                } else {
                    if ((relation == Relation.TASKS || relation == Relation.EVENTS)
                            && !visitIds.contains(number(row, "VISIT_ID"))) {
                        return reject("ACCESS_DENIED", "VISIT_SCOPE_MISMATCH");
                    }
                    selected.add(row);
                }
            }
            rows.put(relation, selected);
        }

        var issues = new ArrayList<String>();
        issues.add("FORMAL_SOURCE_APPROVAL_UNVERIFIED");
        issues.add("DEMAND_AND_SELECTION_EVIDENCE_MISSING");
        issues.add("RULE_EXPANSION_AND_OBSERVATION_POLICY_UNVERIFIED");
        if (session.get("STARTS_AT") == null || session.get("ENDS_AT") == null) issues.add("SESSION_WINDOW_MISSING");
        if (rows.get(Relation.VISITS).isEmpty()) issues.add("SCOPED_VISITS_MISSING");
        if (rows.get(Relation.TASKS).isEmpty()) issues.add("SCOPED_TASKS_MISSING");
        if (rows.get(Relation.CAPACITY_WINDOWS).isEmpty()) issues.add("CAPACITY_WINDOWS_MISSING");
        if (rows.get(Relation.OFFERINGS).stream().anyMatch(row -> row.get("DURATION_SEC") == null
                || row.get("RESOURCE_DEMAND") == null)) issues.add("OFFERING_INPUT_MISSING");
        if (rows.get(Relation.TRAVEL).isEmpty()) issues.add("TRAVEL_EDGES_MISSING");
        return new Result("DATA_INCOMPLETE", Optional.of(new Facts(actual, session, rows)), issues);
    }

    private static boolean sessionScoped(Relation relation) {
        return relation == Relation.VISITS || relation == Relation.TASKS
                || relation == Relation.CAPACITY_WINDOWS || relation == Relation.OFFERING_WINDOWS;
    }

    private static Map<String, Object> immutableRow(Map<String, Object> row) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(row)); // Preserve SQL NULL.
    }

    static String number(Map<String, Object> row, String key) {
        return row.get(key) instanceof BigDecimal decimal && decimal.scale() == 0 ? decimal.toPlainString() : null;
    }

    private static boolean id(String value) { return value != null && value.matches("[1-9][0-9]{0,18}"); }
    private static boolean revision(String value) { return "0".equals(value) || id(value); }

    private static Result reject(String status, String issue) {
        return new Result(status, Optional.empty(), List.of(issue));
    }
}
