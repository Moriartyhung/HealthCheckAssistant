package com.healthcheckassistant.v2.definition;

import com.healthcheckassistant.v2.definition.dto.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import static com.healthcheckassistant.v2.common.V2JdbcValues.*;

/** Definition reads only. All optional predicate fragments are private constants; values are binds. */
@Repository
public class DefinitionRepository {
    private final JdbcTemplate jdbc;
    public DefinitionRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private static final String SUMMARY = """
            SELECT RULESET_ID, VERSION_CODE, STATUS, DEFAULT_START_LOCAL, APPROVED_AT, APPROVED_BY
            FROM HEALTH_CHECK.HC_RULESET
            """;
    private static RulesetSummary summary(ResultSet rs, int row) throws SQLException {
        String status = rs.getString("STATUS");
        return new RulesetSummary(id(rs,"RULESET_ID"),rs.getString("VERSION_CODE"),status,
                rs.getString("DEFAULT_START_LOCAL"),time(rs,"APPROVED_AT"),rs.getString("APPROVED_BY"),
                preview(status),false,false);
    }
    public List<RulesetSummary> listRulesets(String status) {
        return jdbc.query(SUMMARY + " WHERE STATUS = ? ORDER BY VERSION_CODE", DefinitionRepository::summary, status);
    }
    public Optional<RulesetSummary> findSummary(String version) {
        return jdbc.query(SUMMARY + " WHERE VERSION_CODE = ?", DefinitionRepository::summary, version).stream().findFirst();
    }
    public Optional<RulesetDetailResponse> findDetail(String version) {
        return jdbc.query("""
                SELECT RULESET_ID, VERSION_CODE, STATUS, DEFAULT_START_LOCAL, APPROVED_AT, APPROVED_BY,
                       SOURCE_REF, SOURCE_HASH, RULES_TEXT, ARRIVAL_ORDER_SCOPE, ARRIVAL_ORDER_STRENGTH,
                       ARRIVAL_ORDER_PENALTY, TOKEN_TTL_SEC, ROW_VERSION
                FROM HEALTH_CHECK.HC_RULESET WHERE VERSION_CODE = ?
                """, (rs,row) -> {
            var s = summary(rs,row);
            return new RulesetDetailResponse(s.rulesetId(),s.versionCode(),s.status(),s.defaultStartLocal(),
                    s.approvedAt(),s.approvedBy(),s.previewOnly(),false,false,rs.getString("SOURCE_REF"),
                    rs.getString("SOURCE_HASH"),rs.getString("RULES_TEXT"),rs.getString("ARRIVAL_ORDER_SCOPE"),
                    rs.getString("ARRIVAL_ORDER_STRENGTH"),number(rs,"ARRIVAL_ORDER_PENALTY"),
                    number(rs,"TOKEN_TTL_SEC"),id(rs,"ROW_VERSION"));
        }, version).stream().findFirst();
    }

    private static final class Read {
        final StringBuilder sql;
        final List<Object> args = new ArrayList<>();
        Read(String select, String rulesetId) { sql = new StringBuilder(select); args.add(new BigDecimal(rulesetId)); }
        void filter(String predicate, String value) {
            if (value != null) { sql.append(" AND ").append(predicate); args.add(value); }
        }
    }
    private <T> List<T> query(Read read, String order, RowMapper<T> mapper) {
        return jdbc.query(read.sql + " ORDER BY " + order, mapper, read.args.toArray());
    }
    public List<ExamDefinitionResponse> exams(String rid, String kind, String role) {
        var q = new Read("""
                SELECT e.RULESET_ID, e.EXAM_DEF_ID, e.EXAM_CODE, e.EXAM_NAME,
                       e.KIND, e.FLOW_ROLE, e.FASTING_MODE, e.MIN_FAST_SEC
                FROM HEALTH_CHECK.HC_EXAM_DEF e WHERE e.RULESET_ID = ?
                """,rid);
        q.filter("e.KIND = ?",kind); q.filter("e.FLOW_ROLE = ?",role);
        return query(q,"e.EXAM_CODE",(rs,row) -> new ExamDefinitionResponse(id(rs,"RULESET_ID"),id(rs,"EXAM_DEF_ID"),
                rs.getString("EXAM_CODE"),rs.getString("EXAM_NAME"),rs.getString("KIND"),
                rs.getString("FLOW_ROLE"),rs.getString("FASTING_MODE"),number(rs,"MIN_FAST_SEC")));
    }
    public List<LocationResponse> locations(String rid) {
        var q = new Read("""
                SELECT l.RULESET_ID, l.LOCATION_ID, l.LOCATION_CODE, l.LOCATION_NAME, l.BUILDING_NAME, l.FLOOR_LABEL
                FROM HEALTH_CHECK.HC_LOCATION l WHERE l.RULESET_ID = ?
                """,rid);
        return query(q,"l.LOCATION_CODE",(rs,row) -> new LocationResponse(id(rs,"RULESET_ID"),id(rs,"LOCATION_ID"),
                rs.getString("LOCATION_CODE"),rs.getString("LOCATION_NAME"),rs.getString("BUILDING_NAME"),rs.getString("FLOOR_LABEL")));
    }
    public List<CheckpointResponse> checkpoints(String rid, String locationCode, Boolean known) {
        var q = new Read("""
                SELECT c.RULESET_ID, c.CHECKPOINT_ID, c.CHECKPOINT_CODE, c.CHECKPOINT_NAME, c.LOCATION_ID,
                       c.LEGACY_STATION_ID, c.SOURCE_LINE, c.SOURCE_REF,
                       l.LOCATION_ID AS L_LOCATION_ID, l.LOCATION_CODE AS L_LOCATION_CODE,
                       l.LOCATION_NAME AS L_LOCATION_NAME, l.BUILDING_NAME AS L_BUILDING_NAME, l.FLOOR_LABEL AS L_FLOOR_LABEL
                FROM HEALTH_CHECK.HC_CHECKPOINT c
                LEFT JOIN HEALTH_CHECK.HC_LOCATION l ON l.RULESET_ID = c.RULESET_ID AND l.LOCATION_ID = c.LOCATION_ID
                WHERE c.RULESET_ID = ?
                """,rid);
        q.filter("l.LOCATION_CODE = ?",locationCode);
        if (known != null) q.sql.append(known ? " AND c.LOCATION_ID IS NOT NULL" : " AND c.LOCATION_ID IS NULL");
        return query(q,"c.CHECKPOINT_CODE",(rs,row) -> {
            String location = id(rs,"L_LOCATION_ID");
            var l = location == null ? null : new LocationResponse(id(rs,"RULESET_ID"),location,
                    rs.getString("L_LOCATION_CODE"),rs.getString("L_LOCATION_NAME"),
                    rs.getString("L_BUILDING_NAME"),rs.getString("L_FLOOR_LABEL"));
            return new CheckpointResponse(id(rs,"RULESET_ID"),id(rs,"CHECKPOINT_ID"),rs.getString("CHECKPOINT_CODE"),
                    rs.getString("CHECKPOINT_NAME"),id(rs,"LOCATION_ID"),rs.getString("LEGACY_STATION_ID"),
                    number(rs,"SOURCE_LINE"),rs.getString("SOURCE_REF"),l);
        });
    }
    public List<OfferingResponse> offerings(String rid, String exam, String checkpoint) {
        var q = new Read("""
                SELECT o.RULESET_ID, o.OFFERING_ID, o.EXAM_DEF_ID, o.CHECKPOINT_ID,
                       e.EXAM_CODE, c.CHECKPOINT_CODE, o.SOURCE_MINUTES, o.DURATION_SEC,
                       o.RESOURCE_DEMAND, o.SOURCE_LINE, o.SOURCE_REF
                FROM HEALTH_CHECK.HC_OFFERING o
                JOIN HEALTH_CHECK.HC_EXAM_DEF e ON e.RULESET_ID = o.RULESET_ID AND e.EXAM_DEF_ID = o.EXAM_DEF_ID
                JOIN HEALTH_CHECK.HC_CHECKPOINT c ON c.RULESET_ID = o.RULESET_ID AND c.CHECKPOINT_ID = o.CHECKPOINT_ID
                WHERE o.RULESET_ID = ?
                """,rid);
        q.filter("e.EXAM_CODE = ?",exam); q.filter("c.CHECKPOINT_CODE = ?",checkpoint);
        return query(q,"e.EXAM_CODE, c.CHECKPOINT_CODE",(rs,row) -> new OfferingResponse(id(rs,"RULESET_ID"),id(rs,"OFFERING_ID"),
                id(rs,"EXAM_DEF_ID"),id(rs,"CHECKPOINT_ID"),rs.getString("EXAM_CODE"),rs.getString("CHECKPOINT_CODE"),
                number(rs,"SOURCE_MINUTES"),number(rs,"DURATION_SEC"),number(rs,"RESOURCE_DEMAND"),
                number(rs,"SOURCE_LINE"),rs.getString("SOURCE_REF")));
    }
    public List<ExamRuleResponse> rules(String rid, String strength, String type, String exam) {
        var q = new Read("""
                SELECT r.RULESET_ID, r.RULE_ID, r.RULE_CODE, r.RULE_TYPE, r.FROM_EXAM_ID, r.TO_EXAM_ID,
                       r.APPLIES_VARIANT, r.FROM_ANCHOR, r.TO_ANCHOR, r.MIN_LAG_SEC, r.MAX_LAG_SEC,
                       r.LOCAL_TIME, r.STRENGTH, r.PENALTY, r.SOURCE_REF
                FROM HEALTH_CHECK.HC_EXAM_RULE r
                LEFT JOIN HEALTH_CHECK.HC_EXAM_DEF f ON f.RULESET_ID = r.RULESET_ID AND f.EXAM_DEF_ID = r.FROM_EXAM_ID
                JOIN HEALTH_CHECK.HC_EXAM_DEF t ON t.RULESET_ID = r.RULESET_ID AND t.EXAM_DEF_ID = r.TO_EXAM_ID
                WHERE r.RULESET_ID = ?
                """,rid);
        q.filter("r.STRENGTH = ?",strength); q.filter("r.RULE_TYPE = ?",type);
        if (exam != null) { q.sql.append(" AND (f.EXAM_CODE = ? OR t.EXAM_CODE = ?)"); q.args.add(exam); q.args.add(exam); }
        return query(q,"r.RULE_CODE",(rs,row) -> new ExamRuleResponse(id(rs,"RULESET_ID"),id(rs,"RULE_ID"),
                rs.getString("RULE_CODE"),rs.getString("RULE_TYPE"),id(rs,"FROM_EXAM_ID"),id(rs,"TO_EXAM_ID"),
                rs.getString("APPLIES_VARIANT"),rs.getString("FROM_ANCHOR"),rs.getString("TO_ANCHOR"),
                number(rs,"MIN_LAG_SEC"),number(rs,"MAX_LAG_SEC"),rs.getString("LOCAL_TIME"),
                rs.getString("STRENGTH"),number(rs,"PENALTY"),rs.getString("SOURCE_REF")));
    }
    public List<TravelTimeResponse> travel(String rid, String kind) {
        var q = new Read("""
                SELECT t.RULESET_ID, t.TRAVEL_ID, t.TRAVEL_CODE, t.RECORD_KIND, t.FROM_LOCATION_ID,
                       t.TO_LOCATION_ID, t.MOBILITY_PROFILE, t.MIN_SEC, t.MAX_SEC, t.SOURCE_REF
                FROM HEALTH_CHECK.HC_TRAVEL_TIME t WHERE t.RULESET_ID = ?
                """,rid);
        q.filter("t.RECORD_KIND = ?",kind);
        return query(q,"t.TRAVEL_CODE",(rs,row) -> new TravelTimeResponse(id(rs,"RULESET_ID"),id(rs,"TRAVEL_ID"),
                rs.getString("TRAVEL_CODE"),rs.getString("RECORD_KIND"),id(rs,"FROM_LOCATION_ID"),
                id(rs,"TO_LOCATION_ID"),rs.getString("MOBILITY_PROFILE"),number(rs,"MIN_SEC"),number(rs,"MAX_SEC"),rs.getString("SOURCE_REF")));
    }
}
