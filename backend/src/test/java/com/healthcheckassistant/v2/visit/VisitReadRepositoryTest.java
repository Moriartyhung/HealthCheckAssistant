package com.healthcheckassistant.v2.visit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.*;
import org.mockito.ArgumentCaptor;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.healthcheckassistant.v2.visit.VisitReadFixtures.*;

class VisitReadRepositoryTest {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    VisitReadRepository repository=new VisitReadRepository(jdbc);
    void maps(Map<String,Object> values) throws Exception {
        var rs=resultSet(values);
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(c->{
            RowMapper<?> mapper=c.getArgument(1);return List.of(mapper.mapRow(rs,0));
        });
    }
    @Test void visitCountAndPageAreScopedInOneBoundSelectAndOpaquePatientCannotInjectSql() throws Exception {
        maps(values(false,false));String patient="x' OR 1=1--";
        var result=repository.visits(SID,Set.of(patient),true,new VisitReadPage(2,10)).orElseThrow();
        assertThat(result.items().get(0).visitId()).isEqualTo(VID);
        verify(jdbc).query(argThat(sql->sql.contains("v.SESSION_ID = p.P_SESSION_ID AND v.RULESET_ID = p.P_RULESET_ID")
                && sql.contains("WHERE v.PATIENT_ID IN (") && !sql.contains(patient)
                && sql.contains("COUNT(*) AS TOTAL_COUNT FROM filtered_rows")
                && sql.contains("ORDER BY VISIT_ID ASC OFFSET ? ROWS FETCH NEXT ? ROWS ONLY")
                && sql.contains("LEFT JOIN page_rows")),any(RowMapper.class),eq(new BigDecimal(SID)),eq(patient),eq(20L),eq(10));
        assertThat(mockingDetails(jdbc).getInvocations()).hasSize(1).allSatisfy(i->assertThat(i.getMethod().getName()).isEqualTo("query"));
    }
    @Test void taskScopePreservesExactSessionPatientPairsAndSameVisitSessionRulesetExamJoins() {
        repository.tasks(VID,scope("reader"),new VisitReadPage(0,20));
        verify(jdbc).query(argThat(sql->sql.contains("(v.SESSION_ID = ? AND v.PATIENT_ID IN (?)) OR (v.SESSION_ID = ? AND v.PATIENT_ID IN (?))")
                && sql.contains("s.SESSION_ID = v.SESSION_ID AND s.RULESET_ID = v.RULESET_ID")
                && sql.contains("t.VISIT_ID = p.P_VISIT_ID AND t.SESSION_ID = p.P_SESSION_ID AND t.RULESET_ID = p.P_RULESET_ID")
                && sql.contains("e.EXAM_DEF_ID = t.EXAM_DEF_ID AND e.RULESET_ID = t.RULESET_ID")),
                any(RowMapper.class),eq(new BigDecimal(VID)),eq(new BigDecimal(2)),eq("SYNTHETIC-B"),eq(new BigDecimal(SID)),eq(PATIENT),eq(0L),eq(20));
    }
    @Test void absentParentAndExistingEmptyParentRemainDistinctAndOutOfRangeRetainsTotal() throws Exception {
        assertThat(repository.visits(SID,Set.of(PATIENT),true,new VisitReadPage(0,20))).isEmpty();
        var m=values(false,true);m.put("TOTAL_COUNT",new BigDecimal(7));maps(m);
        var page=repository.visits(SID,Set.of(PATIENT),true,new VisitReadPage(999,20)).orElseThrow();
        assertThat(page.items()).isEmpty();assertThat(page.total()).isEqualTo(7);
    }
    @Test void noPreviewFiltersArchivedVisitsAndNeverUsesDmlOrSequence() {
        repository.visits(SID,Set.of(PATIENT),false,new VisitReadPage(Integer.MAX_VALUE,100));
        verify(jdbc).query(argThat(sql->sql.contains("v.FLOW_MODE <> 'ARCHIVE' AND v.STATUS <> 'ARCHIVED'")
                && !sql.toUpperCase(Locale.ROOT).matches("(?s).*\\b(INSERT|UPDATE|DELETE|MERGE|NEXTVAL)\\b.*")),
                any(RowMapper.class),eq(new BigDecimal(SID)),eq(PATIENT),eq(214748364700L),eq(100));
        assertThat(mockingDetails(jdbc).getInvocations()).allSatisfy(i->assertThat(i.getMethod().getName()).isEqualTo("query"));
    }
    @ParameterizedTest @ValueSource(strings={"Y","N"})
    void requiredBooleanAndNullableTimesUseActualColumnTypes(String required) throws Exception {
        var m=values(true,false);m.put("REQUIRED",required);maps(m);
        m.put("STATUS","COMPLETED");m.put("COMPLETED_AT",OffsetDateTime.parse("2026-10-23T08:00:00.123456+08:00"));
        var task=repository.tasks(VID,scope("reader"),new VisitReadPage(0,20)).orElseThrow().items().get(0);
        assertThat(task.required()).isEqualTo("Y".equals(required));assertThat(task.taskId()).isEqualTo(TID);
        assertThat(task.occurrenceNo()).isEqualTo("9999999999");assertThat(task.earliestStartAt()).isNull();
        assertThat(task.completedAt().toString()).isEqualTo("2026-10-23T08:00:00.123456+08:00");
    }
    @Test void invalidStoredRequiredIsNotSilentlyConvertedToFalse() throws Exception {
        var m=values(true,false);m.put("REQUIRED","?");maps(m);
        assertThatThrownBy(()->repository.tasks(VID,scope("reader"),new VisitReadPage(0,20))).isInstanceOf(IllegalStateException.class);
    }
}
