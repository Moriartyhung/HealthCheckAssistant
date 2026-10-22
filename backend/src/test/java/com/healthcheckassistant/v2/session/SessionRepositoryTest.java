package com.healthcheckassistant.v2.session;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SessionRepositoryTest {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    SessionRepository repository = new SessionRepository(jdbc);
    @Test void exactSessionCodeRecoveryUsesABindAndKeepsOriginalReadScope() {
        String code="x' OR 1=1--";
        repository.list(new SessionQuery(null,null,null,null,0,20,false,code));
        verify(jdbc).query(argThat(sql->sql.contains("s.SESSION_CODE = ?") && !sql.contains(code)
                && sql.contains("r.STATUS = 'APPROVED'") && sql.contains("s.STATUS IN ('OPEN','CLOSED')")),
                any(RowMapper.class),eq(code),eq(0L),eq(20));
    }
    private ResultSet row(boolean sentinel,long total) throws Exception {
        Map<String,Object> values = new HashMap<>();
        values.put("TOTAL_COUNT",BigDecimal.valueOf(total));
        if (!sentinel) {
            for (String key : List.of("SESSION_ID","RULESET_ID","STATE_REV","ROW_VERSION","ACTIVE_CAL_REV")) values.put(key,new BigDecimal(SessionFixtures.ID));
            values.put("SESSION_CODE","fixture");values.put("VERSION_CODE","fixture-version");values.put("SESSION_MODE","LIVE");
            values.put("SESSION_STATUS","DRAFT");values.put("RULESET_STATUS","DRAFT");values.put("TIMEZONE_REGION","Asia/Taipei");
            values.put("STARTS_AT",OffsetDateTime.parse("2026-10-19T08:00:00.123456+08:00"));
            for (String key : List.of("CAPACITY_WINDOW_COUNT","OFFERING_COUNT","INCOMPLETE_OFFERING_COUNT")) values.put(key,BigDecimal.ZERO);
            values.remove("ACTIVE_CAL_REV");
        }
        var rs = mock(ResultSet.class);
        when(rs.getBigDecimal(anyString())).thenAnswer(call -> values.get(call.getArgument(0)));
        when(rs.getString(anyString())).thenAnswer(call -> values.get(call.getArgument(0)));
        when(rs.getObject(anyString(),eq(OffsetDateTime.class))).thenAnswer(call -> values.get(call.getArgument(0)));
        return rs;
    }
    private void map(ResultSet rs) {
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call -> {
            RowMapper<?> mapper = call.getArgument(1);return List.of(mapper.mapRow(rs,0));
        });
    }
    @Test void listMapsLargeIdsAndNullableTimesExactlyUsingOnlyQuery() throws Exception {
        map(row(false,1));
        var page=repository.list(new SessionQuery(null,null,null,null,0,20,true));
        var result=page.items().get(0);
        assertThat(page.total()).isEqualTo(1);assertThat(result.sessionId()).isEqualTo(SessionFixtures.ID);
        assertThat(result.stateRev()).isEqualTo(SessionFixtures.ID);assertThat(result.activeCalRev()).isNull();
        assertThat(result.endsAt()).isNull();assertThat(result.tokenTtlSec()).isNull();
        assertThat(result.startsAt().toString()).isEqualTo("2026-10-19T08:00:00.123456+08:00");
        assertThat(mockingDetails(jdbc).getInvocations()).allSatisfy(i->assertThat(i.getMethod().getName()).isEqualTo("query"));
    }
    @Test void emptyOutOfRangePagePreservesTotalFromSingleStatement() throws Exception {
        map(row(true,17));
        var result=repository.list(new SessionQuery(null,null,null,null,5,20,true));
        assertThat(result.items()).isEmpty();assertThat(result.total()).isEqualTo(17);
        verify(jdbc,times(1)).query(anyString(),any(RowMapper.class),any(Object[].class));
    }
    @Test void filtersPaginationAndDateBoundsAreBoundWithPublishedScopeInSql() {
        String hostile="x' OR 1=1 --";
        repository.list(new SessionQuery("OPEN",hostile,LocalDate.parse("2026-10-18"),LocalDate.parse("2026-10-19"),2_000_000_000,100,false));
        verify(jdbc).query(argThat(sql -> sql.contains("r.STATUS = 'APPROVED'") && sql.contains("s.\"MODE\" = 'LIVE'")
                        && sql.contains("s.STATUS IN ('OPEN','CLOSED')") && sql.contains("c.RULESET_ID = s.RULESET_ID")
                        && sql.contains("w.CAL_REV = s.ACTIVE_CAL_REV") && sql.contains("AT TIME ZONE s.TIMEZONE_REGION")
                        && sql.contains("OFFSET ? ROWS FETCH NEXT ? ROWS ONLY") && sql.contains("LEFT JOIN page_sessions") && !sql.contains(hostile)),
                any(RowMapper.class),eq("OPEN"),eq(hostile),eq(java.sql.Date.valueOf("2026-10-18")),eq(java.sql.Date.valueOf("2026-10-19")),eq(200_000_000_000L),eq(100));
    }
    @Test void findBindsNumberBeyondLongRangeAndMapsNullCalendar() throws Exception {
        map(row(false,0));
        var found=repository.find(SessionFixtures.ID).orElseThrow();
        assertThat(found.calendarStatus()).isNull();assertThat(found.calendarPublishedAt()).isNull();
        verify(jdbc).query(argThat(sql->sql.contains("WHERE s.SESSION_ID = ?") && !sql.contains(SessionFixtures.ID)),any(RowMapper.class),eq(new BigDecimal(SessionFixtures.ID)));
    }
    @Test void missingFindIsEmptyAndPreviewQueryDoesNotAddPublicOnlyFilter() {
        assertThat(repository.find("1")).isEmpty();
        clearInvocations(jdbc);
        repository.list(new SessionQuery(null,null,null,null,0,20,true));
        verify(jdbc).query(argThat(sql->!sql.contains("r.STATUS = 'APPROVED'") && sql.contains("COUNT(*) AS TOTAL_COUNT")),any(RowMapper.class),eq(0L),eq(20));
    }
}
