package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.session.dto.CreateDraftSessionRequest;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import java.math.BigDecimal;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class SessionWriteRepositoryTest {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    SessionWriteRepository repository=new SessionWriteRepository(jdbc);
    @Test void rulesetLockUsesVersionBindAndMapsRevisionBeyondLongRange() throws Exception {
        String hostile="version' OR 1=1 --";
        var rs=mock(ResultSet.class);
        when(rs.getBigDecimal("RULESET_ID")).thenReturn(new BigDecimal(SessionFixtures.RS));
        when(rs.getBigDecimal("ROW_VERSION")).thenReturn(new BigDecimal(SessionFixtures.ID));
        when(rs.getString("STATUS")).thenReturn("DRAFT");when(rs.getString("DEFAULT_START_LOCAL")).thenReturn("08:00");
        when(jdbc.query(anyString(),any(RowMapper.class),eq(hostile))).thenAnswer(call->List.of(((RowMapper<?>)call.getArgument(1)).mapRow(rs,0)));
        var result=repository.lockRuleset(hostile).orElseThrow();
        assertThat(result.rulesetId()).isEqualTo(SessionFixtures.RS);assertThat(result.rowVersion()).isEqualTo(SessionFixtures.ID);
        verify(jdbc).query(argThat(sql->sql.contains("WHERE VERSION_CODE = ? FOR UPDATE")&&!sql.contains(hostile)),any(RowMapper.class),eq(hostile));
    }
    @Test void sequenceIsExistingSqSeAndNeverNarrowsToLong() {
        when(jdbc.queryForObject(anyString(),eq(BigDecimal.class))).thenReturn(new BigDecimal(SessionFixtures.ID));
        assertThat(repository.nextId()).isEqualByComparingTo(SessionFixtures.ID);
        verify(jdbc).queryForObject("SELECT HEALTH_CHECK.SQ_SE.NEXTVAL FROM DUAL",BigDecimal.class);
    }
    private PreparedStatement insert(CreateDraftSessionRequest request,int rows) throws Exception {
        var connection=mock(Connection.class);var statement=mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(jdbc.update(any(PreparedStatementCreator.class))).thenAnswer(call->{
            ((PreparedStatementCreator)call.getArgument(0)).createPreparedStatement(connection);return rows;
        });
        repository.insertDraft(new BigDecimal(SessionFixtures.ID),new BigDecimal(SessionFixtures.RS),request.validate(),"actor-fixture");
        verify(connection).prepareStatement(argThat(sql->sql.contains("INSERT INTO HEALTH_CHECK.HC_SESSION")
                && sql.contains("'LIVE', 'DRAFT'") && sql.contains("NULL, 0, ?, 0")
                && !sql.contains("actor-fixture") && !sql.contains("fixture-session")
                && !sql.contains("HC_VISIT") && !sql.contains("HC_CAL_REV") && !sql.contains("PATIENT")));
        verify(statement).setBigDecimal(1,new BigDecimal(SessionFixtures.ID));verify(statement).setBigDecimal(3,new BigDecimal(SessionFixtures.RS));
        verify(statement).setString(7,"actor-fixture");return statement;
    }
    @Test void insertFixesModeStatusCalendarAndRevisionsWithoutCreatingChildren() throws Exception {
        var statement=insert(new CreateDraftSessionRequest("fixture-session","fixture-version",null,null,"Asia/Taipei","0"),1);
        verify(statement).setString(2,"fixture-session");verify(statement).setNull(4,Types.TIMESTAMP_WITH_TIMEZONE);
        verify(statement).setNull(5,Types.TIMESTAMP_WITH_TIMEZONE);verify(statement).setString(6,"Asia/Taipei");
        verify(jdbc,times(1)).update(any(PreparedStatementCreator.class));verifyNoMoreInteractions(jdbc);
    }
    @Test void knownOffsetTimesUseExplicitJdbcTimeWithZoneAndPreserveMicroseconds() throws Exception {
        var request=new CreateDraftSessionRequest("fixture-session","fixture-version","2026-10-20T08:00:00+08:00",
                "2026-10-20T10:00:00.123456+08:00","Asia/Taipei","0");
        var statement=insert(request,1);
        verify(statement).setObject(4,java.time.OffsetDateTime.parse(request.startsAt()),Types.TIMESTAMP_WITH_TIMEZONE);
        verify(statement).setObject(5,java.time.OffsetDateTime.parse(request.endsAt()),Types.TIMESTAMP_WITH_TIMEZONE);
    }
    @Test void nonOneRowInsertRaisesFailureRatherThanPartialSuccess() {
        assertThatThrownBy(()->insert(new CreateDraftSessionRequest("fixture-session","fixture-version",null,null,"Asia/Taipei","0"),0))
                .isInstanceOf(IllegalStateException.class);
    }
}
