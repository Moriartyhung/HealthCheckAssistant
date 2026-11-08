package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.visit.dto.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import static com.healthcheckassistant.v2.common.V2JdbcValues.*;

/** One SELECT per page: parent existence, scope, total and items share one statement snapshot. */
@Repository
public class VisitReadRepository {
    private final JdbcTemplate jdbc;
    public VisitReadRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public record Context(String sessionId,String rulesetId,String versionCode,String mode,String status,String rulesetStatus,
            String visitId,String patientId,String flowMode,String visitStatus) {}
    public record Page<T>(Context context,List<T> items,long total) { public Page { items=List.copyOf(items); } }
    private record Mapped<T>(Context context,T item,long total) {}
    private static final String SESSION_COLUMNS="""
        s.SESSION_ID AS P_SESSION_ID, s.RULESET_ID AS P_RULESET_ID, r.VERSION_CODE AS P_VERSION_CODE,
        s."MODE" AS P_MODE, s.STATUS AS P_STATUS, r.STATUS AS P_RULESET_STATUS
        """;
    private static final String VISIT_COLUMNS="""
        v.VISIT_ID, v.SESSION_ID, v.RULESET_ID, v.PATIENT_ID, v.OCCURRENCE_NO, v.FLOW_MODE, v.STATUS,
        v.ARRIVAL_SEQ, v.CHECKED_IN_AT, v.RELEASE_AT, v.DUE_AT, v.MOBILITY_PROFILE, v.ROW_VERSION
        """;
    public Optional<Page<VisitResponse>> visits(String sessionId,Set<String> patients,boolean preview,VisitReadPage page) {
        if(patients.isEmpty()) throw new IllegalArgumentException("Empty visit scope");
        var args=new ArrayList<Object>(); args.add(new BigDecimal(sessionId));
        var sorted=new TreeSet<>(patients); args.addAll(sorted);
        String sql="WITH parent AS (SELECT "+SESSION_COLUMNS+"""
            , NULL AS P_VISIT_ID, NULL AS P_PATIENT_ID, NULL AS P_FLOW_MODE, NULL AS P_VISIT_STATUS
            FROM HEALTH_CHECK.HC_SESSION s JOIN HEALTH_CHECK.HC_RULESET r ON r.RULESET_ID = s.RULESET_ID
            WHERE s.SESSION_ID = ?), filtered_rows AS (SELECT
            """+VISIT_COLUMNS+"""
            FROM HEALTH_CHECK.HC_VISIT v JOIN parent p ON v.SESSION_ID = p.P_SESSION_ID AND v.RULESET_ID = p.P_RULESET_ID
            WHERE v.PATIENT_ID IN (
            """+marks(sorted.size())+")"+(preview ? "" : " AND v.FLOW_MODE <> 'ARCHIVE' AND v.STATUS <> 'ARCHIVED'")+")";
        return select(sql,"VISIT_ID",args,page,VisitReadRepository::visit);
    }
    public Optional<Page<TaskResponse>> tasks(String visitId,VisitReadScope scope,VisitReadPage page) {
        var args=new ArrayList<Object>(); args.add(new BigDecimal(visitId));
        var predicate=new StringJoiner(" OR ","(",")");
        for(var entry:scope.patientsBySession().entrySet()) {
            predicate.add("(v.SESSION_ID = ? AND v.PATIENT_ID IN ("+marks(entry.getValue().size())+"))");
            args.add(new BigDecimal(entry.getKey())); args.addAll(entry.getValue());
        }
        String sql="WITH parent AS (SELECT "+SESSION_COLUMNS+"""
            , v.VISIT_ID AS P_VISIT_ID, v.PATIENT_ID AS P_PATIENT_ID, v.FLOW_MODE AS P_FLOW_MODE, v.STATUS AS P_VISIT_STATUS
            FROM HEALTH_CHECK.HC_VISIT v
            JOIN HEALTH_CHECK.HC_SESSION s ON s.SESSION_ID = v.SESSION_ID AND s.RULESET_ID = v.RULESET_ID
            JOIN HEALTH_CHECK.HC_RULESET r ON r.RULESET_ID = s.RULESET_ID
            WHERE v.VISIT_ID = ? AND
            """+predicate+"""
            ), filtered_rows AS (
            SELECT t.TASK_ID, t.VISIT_ID, t.SESSION_ID, t.RULESET_ID, t.EXAM_DEF_ID, e.EXAM_CODE, e.EXAM_NAME,
                   t.OCCURRENCE_NO, t.VARIANT_CODE, t.REQUIRED, t.STATUS, t.EARLIEST_START_AT, t.LATEST_END_AT,
                   t.COMPLETED_AT, t.SOURCE_KIND, t.ROW_VERSION
            FROM HEALTH_CHECK.HC_VISIT_EXAM t
            JOIN parent p ON t.VISIT_ID = p.P_VISIT_ID AND t.SESSION_ID = p.P_SESSION_ID AND t.RULESET_ID = p.P_RULESET_ID
            JOIN HEALTH_CHECK.HC_EXAM_DEF e ON e.EXAM_DEF_ID = t.EXAM_DEF_ID AND e.RULESET_ID = t.RULESET_ID)
            """;
        return select(sql,"TASK_ID",args,page,VisitReadRepository::task);
    }
    private <T> Optional<Page<T>> select(String sql,String key,List<Object> args,VisitReadPage page,RowMapper<T> mapper) {
        String statement=sql+", page_rows AS (SELECT * FROM filtered_rows ORDER BY "+key+"""
             ASC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY)
            SELECT p.*, totals.TOTAL_COUNT, c.* FROM parent p
            CROSS JOIN (SELECT COUNT(*) AS TOTAL_COUNT FROM filtered_rows) totals
            LEFT JOIN page_rows c ON 1=1 ORDER BY c.
            """+key+" ASC";
        args.add(page.offset()); args.add(page.size());
        var rows=jdbc.query(statement,(rs,n)->new Mapped<T>(context(rs),
                rs.getBigDecimal(key)==null ? null : mapper.mapRow(rs,n),rs.getBigDecimal("TOTAL_COUNT").longValueExact()),args.toArray());
        if(rows.isEmpty()) return Optional.empty();
        return Optional.of(new Page<>(rows.get(0).context(),rows.stream().map(Mapped::item).filter(Objects::nonNull).toList(),rows.get(0).total()));
    }
    private static String marks(int count) { return String.join(",",Collections.nCopies(count,"?")); }
    private static Context context(ResultSet rs) throws SQLException {
        return new Context(id(rs,"P_SESSION_ID"),id(rs,"P_RULESET_ID"),rs.getString("P_VERSION_CODE"),rs.getString("P_MODE"),
                rs.getString("P_STATUS"),rs.getString("P_RULESET_STATUS"),id(rs,"P_VISIT_ID"),rs.getString("P_PATIENT_ID"),
                rs.getString("P_FLOW_MODE"),rs.getString("P_VISIT_STATUS"));
    }
    private static VisitResponse visit(ResultSet rs,int n) throws SQLException {
        return new VisitResponse(id(rs,"VISIT_ID"),id(rs,"SESSION_ID"),id(rs,"RULESET_ID"),rs.getString("PATIENT_ID"),
                id(rs,"OCCURRENCE_NO"),rs.getString("FLOW_MODE"),rs.getString("STATUS"),id(rs,"ARRIVAL_SEQ"),time(rs,"CHECKED_IN_AT"),
                time(rs,"RELEASE_AT"),time(rs,"DUE_AT"),rs.getString("MOBILITY_PROFILE"),id(rs,"ROW_VERSION"));
    }
    private static TaskResponse task(ResultSet rs,int n) throws SQLException {
        String required=rs.getString("REQUIRED");
        if(!"Y".equals(required) && !"N".equals(required)) throw new IllegalStateException("Invalid task required value");
        return new TaskResponse(id(rs,"TASK_ID"),id(rs,"VISIT_ID"),id(rs,"SESSION_ID"),id(rs,"RULESET_ID"),id(rs,"EXAM_DEF_ID"),
                rs.getString("EXAM_CODE"),rs.getString("EXAM_NAME"),id(rs,"OCCURRENCE_NO"),rs.getString("VARIANT_CODE"),
                "Y".equals(required),rs.getString("STATUS"),time(rs,"EARLIEST_START_AT"),time(rs,"LATEST_END_AT"),time(rs,"COMPLETED_AT"),
                rs.getString("SOURCE_KIND"),id(rs,"ROW_VERSION"));
    }
}
