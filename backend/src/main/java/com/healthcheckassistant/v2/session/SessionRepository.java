package com.healthcheckassistant.v2.session;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Date;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.healthcheckassistant.v2.common.V2JdbcValues.*;

@Repository
public class SessionRepository {
    private final JdbcTemplate jdbc;
    public SessionRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    private static final String BASE = """
            SELECT s.SESSION_ID, s.SESSION_CODE, s.RULESET_ID, r.VERSION_CODE, s."MODE" AS SESSION_MODE,
                   s.STATUS AS SESSION_STATUS, s.STARTS_AT, s.ENDS_AT, s.TIMEZONE_REGION, s.ACTIVE_CAL_REV,
                   s.STATE_REV, s.ROW_VERSION, r.STATUS AS RULESET_STATUS, r.DEFAULT_START_LOCAL, r.TOKEN_TTL_SEC,
                   r.ROW_VERSION AS RULESET_ROW_VERSION, r.SOURCE_REF AS RULESET_SOURCE_REF,
                   c.STATUS AS CALENDAR_STATUS, c.PUBLISHED_AT AS CAL_PUBLISHED_AT,
                   (SELECT COUNT(*) FROM HEALTH_CHECK.HC_CP_WINDOW w
                    WHERE w.SESSION_ID = s.SESSION_ID AND w.RULESET_ID = s.RULESET_ID
                      AND w.CAL_REV = s.ACTIVE_CAL_REV AND w.CAPACITY > 0) AS CAPACITY_WINDOW_COUNT,
                   (SELECT COUNT(*) FROM HEALTH_CHECK.HC_OFFERING o
                    WHERE o.RULESET_ID = s.RULESET_ID) AS OFFERING_COUNT,
                   (SELECT COUNT(*) FROM HEALTH_CHECK.HC_OFFERING o
                    WHERE o.RULESET_ID = s.RULESET_ID AND
                      (o.DURATION_SEC IS NULL OR o.DURATION_SEC <= 0 OR o.RESOURCE_DEMAND IS NULL OR o.RESOURCE_DEMAND <= 0)) AS INCOMPLETE_OFFERING_COUNT
            FROM HEALTH_CHECK.HC_SESSION s
            JOIN HEALTH_CHECK.HC_RULESET r ON r.RULESET_ID = s.RULESET_ID
            LEFT JOIN HEALTH_CHECK.HC_CAL_REV c ON c.SESSION_ID = s.SESSION_ID
                 AND c.CAL_REV = s.ACTIVE_CAL_REV AND c.RULESET_ID = s.RULESET_ID
            """;
    private static final String PAGE_COLUMNS = """
            p.SESSION_ID, p.SESSION_CODE, p.RULESET_ID, p.VERSION_CODE, p.SESSION_MODE, p.SESSION_STATUS,
            p.STARTS_AT, p.ENDS_AT, p.TIMEZONE_REGION, p.ACTIVE_CAL_REV, p.STATE_REV, p.ROW_VERSION,
            p.RULESET_STATUS, p.DEFAULT_START_LOCAL, p.TOKEN_TTL_SEC, p.CALENDAR_STATUS, p.CAL_PUBLISHED_AT,
            p.CAPACITY_WINDOW_COUNT, p.OFFERING_COUNT, p.INCOMPLETE_OFFERING_COUNT
            """;
    public record Page(List<SessionSnapshot> items, long total) {}
    private record PageRow(SessionSnapshot item, long total) {}
    public Page list(SessionQuery query) {
        StringBuilder sql = new StringBuilder("WITH filtered_sessions AS (" + BASE + " WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (!query.preview()) sql.append(" AND r.STATUS = 'APPROVED' AND s.\"MODE\" = 'LIVE' AND s.STATUS IN ('OPEN','CLOSED')");
        if (query.status() != null) { sql.append(" AND s.STATUS = ?"); args.add(query.status()); }
        if (query.versionCode() != null) { sql.append(" AND r.VERSION_CODE = ?"); args.add(query.versionCode()); }
        if (query.sessionCode() != null) { sql.append(" AND s.SESSION_CODE = ?"); args.add(query.sessionCode()); }
        // Region belongs to each stored session. Typed DATE binds avoid NLS-dependent string date parsing.
        String date = "TRUNC(CAST((s.STARTS_AT AT TIME ZONE s.TIMEZONE_REGION) AS TIMESTAMP))";
        if (query.from() != null) { sql.append(" AND ").append(date).append(" >= ?"); args.add(Date.valueOf(query.from())); }
        if (query.to() != null) { sql.append(" AND ").append(date).append(" <= ?"); args.add(Date.valueOf(query.to())); }
        sql.append("), page_sessions AS (SELECT ")
                .append(PAGE_COLUMNS.replace("p.", "f."))
                .append(" FROM filtered_sessions f ORDER BY f.SESSION_ID DESC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY)")
                .append(" SELECT totals.TOTAL_COUNT, ").append(PAGE_COLUMNS)
                .append(" FROM (SELECT COUNT(*) AS TOTAL_COUNT FROM filtered_sessions) totals")
                .append(" LEFT JOIN page_sessions p ON 1=1 ORDER BY p.SESSION_ID DESC");
        args.add(Math.multiplyExact((long)query.page(), query.size())); args.add(query.size());
        var rows = jdbc.query(sql.toString(), (rs,n) -> new PageRow(
                rs.getBigDecimal("SESSION_ID") == null ? null : snapshot(rs), count(rs,"TOTAL_COUNT")), args.toArray());
        return new Page(rows.stream().map(PageRow::item).filter(java.util.Objects::nonNull).toList(),
                rows.isEmpty() ? 0 : rows.get(0).total());
    }
    public Optional<SessionSnapshot> find(String sessionId) {
        return jdbc.query(BASE + " WHERE s.SESSION_ID = ?", (rs,n) -> snapshot(rs), new BigDecimal(sessionId))
                .stream().findFirst();
    }
    public record PreparationSnapshot(SessionSnapshot session, String rulesetRowVersion, String sourceRef) {}
    public Optional<PreparationSnapshot> findPreparation(String sessionId) {
        return jdbc.query(BASE + " WHERE s.SESSION_ID = ?", (rs,n) -> new PreparationSnapshot(
                snapshot(rs),id(rs,"RULESET_ROW_VERSION"),rs.getString("RULESET_SOURCE_REF")),new BigDecimal(sessionId))
                .stream().findFirst();
    }
    private static long count(ResultSet rs, String name) throws SQLException {
        return rs.getBigDecimal(name).longValueExact();
    }
    private static SessionSnapshot snapshot(ResultSet rs) throws SQLException {
        return new SessionSnapshot(id(rs,"SESSION_ID"),rs.getString("SESSION_CODE"),id(rs,"RULESET_ID"),
                rs.getString("VERSION_CODE"),rs.getString("SESSION_MODE"),rs.getString("SESSION_STATUS"),
                time(rs,"STARTS_AT"),time(rs,"ENDS_AT"),rs.getString("TIMEZONE_REGION"),id(rs,"ACTIVE_CAL_REV"),
                id(rs,"STATE_REV"),id(rs,"ROW_VERSION"),rs.getString("RULESET_STATUS"),rs.getString("DEFAULT_START_LOCAL"),
                number(rs,"TOKEN_TTL_SEC"),rs.getString("CALENDAR_STATUS"),time(rs,"CAL_PUBLISHED_AT"),
                count(rs,"CAPACITY_WINDOW_COUNT"),count(rs,"OFFERING_COUNT"),count(rs,"INCOMPLETE_OFFERING_COUNT"));
    }
}
