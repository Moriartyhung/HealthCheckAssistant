package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.session.dto.CreateDraftSessionRequest.Validated;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.Optional;
import static com.healthcheckassistant.v2.common.V2JdbcValues.id;

/** Deliberately no update/delete or child-table writers. */
@Repository
public class SessionWriteRepository {
    private final JdbcTemplate jdbc;
    public SessionWriteRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public record Ruleset(String rulesetId,String status,String rowVersion,String defaultStartLocal) {}
    public Optional<Ruleset> lockRuleset(String versionCode) {
        return jdbc.query("""
            SELECT RULESET_ID, STATUS, ROW_VERSION, DEFAULT_START_LOCAL
            FROM HEALTH_CHECK.HC_RULESET WHERE VERSION_CODE = ? FOR UPDATE
            """,(rs,n)->new Ruleset(id(rs,"RULESET_ID"),rs.getString("STATUS"),id(rs,"ROW_VERSION"),rs.getString("DEFAULT_START_LOCAL")),
                versionCode).stream().findFirst();
    }
    public BigDecimal nextId() {
        return jdbc.queryForObject("SELECT HEALTH_CHECK.SQ_SE.NEXTVAL FROM DUAL",BigDecimal.class);
    }
    public void insertDraft(BigDecimal sessionId,BigDecimal rulesetId,Validated request,String actor) {
        int changed=jdbc.update(connection -> {
            var statement=connection.prepareStatement("""
                INSERT INTO HEALTH_CHECK.HC_SESSION
                  (SESSION_ID, SESSION_CODE, RULESET_ID, "MODE", STATUS, STARTS_AT, ENDS_AT,
                   TIMEZONE_REGION, ACTIVE_CAL_REV, STATE_REV, CREATED_BY, ROW_VERSION)
                VALUES (?, ?, ?, 'LIVE', 'DRAFT', ?, ?, ?, NULL, 0, ?, 0)
                """);
            statement.setBigDecimal(1,sessionId); statement.setString(2,request.sessionCode()); statement.setBigDecimal(3,rulesetId);
            if(request.startsAt()==null) statement.setNull(4,Types.TIMESTAMP_WITH_TIMEZONE);
            else statement.setObject(4,request.startsAt(),Types.TIMESTAMP_WITH_TIMEZONE);
            if(request.endsAt()==null) statement.setNull(5,Types.TIMESTAMP_WITH_TIMEZONE);
            else statement.setObject(5,request.endsAt(),Types.TIMESTAMP_WITH_TIMEZONE);
            statement.setString(6,request.timezoneRegion()); statement.setString(7,actor);
            return statement;
        });
        if(changed!=1) throw new IllegalStateException("Draft session insert did not affect exactly one row");
    }
}
