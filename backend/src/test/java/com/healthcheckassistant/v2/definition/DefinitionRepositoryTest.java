package com.healthcheckassistant.v2.definition;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DefinitionRepositoryTest {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    DefinitionRepository repository = new DefinitionRepository(jdbc);
    @BeforeEach void fixture() throws Exception { TeacherFixture.install(jdbc); }

    @Test void allSevenRowMappersPreserveSourceValuesAndNoWriteMethodIsCalled() {
        var ruleset = repository.findDetail(TeacherFixture.VERSION).orElseThrow();
        assertThat(ruleset.rulesetId()).isEqualTo(TeacherFixture.RID);
        assertThat(ruleset.rulesText()).contains("腹部 MRI", "5～15 分鐘");
        var exams = repository.exams(TeacherFixture.RID,null,null);
        assertThat(exams).hasSize(28);
        assertThat(exams).allSatisfy(e -> { assertThat(e.minFastSec()).isNull(); assertThat(e.fastingMode()).isEqualTo("UNKNOWN"); });
        assertThat(repository.locations(TeacherFixture.RID)).hasSize(5).anySatisfy(l -> {
            assertThat(l.locationCode()).isEqualTo("RADIOLOGY"); assertThat(l.buildingName()).isEqualTo("檢驗大樓"); assertThat(l.floorLabel()).isNull();
        });
        assertThat(repository.checkpoints(TeacherFixture.RID,null,null)).hasSize(43).anySatisfy(c -> {
            assertThat(c.checkpointCode()).isEqualTo("11"); assertThat(c.checkpointName()).isEqualTo("櫃檯1");
            assertThat(c.sourceLine()).isEqualTo(1); assertThat(c.location().floorLabel()).isEqualTo("10F");
        });
        assertThat(repository.offerings(TeacherFixture.RID,null,null)).hasSize(43).anySatisfy(o -> {
            assertThat(o.checkpointCode()).isEqualTo("801"); assertThat(o.sourceMinutes()).isEqualTo(180);
            assertThat(o.durationSec()).isEqualTo(10800); assertThat(o.resourceDemand()).isNull();
        });
        assertThat(repository.rules(TeacherFixture.RID,null,null,null)).hasSize(28).allSatisfy(r -> assertThat(r.penalty()).isNull());
        assertThat(repository.travel(TeacherFixture.RID,null)).hasSize(4).allSatisfy(t -> {
            assertThat(t.fromLocationId()).isNull(); assertThat(t.mobilityProfile()).isNull(); assertThat(t.recordKind()).isEqualTo("HINT");
        });
        assertThat(mockingDetails(jdbc).getInvocations()).allSatisfy(i -> assertThat(i.getMethod().getName()).isEqualTo("query"));
    }

    @Test void optionalFiltersUseBoundValuesAndSameRulesetJoins() {
        reset(jdbc);
        String hostile = "x' OR 1=1 --";
        repository.offerings(TeacherFixture.RID,hostile,"801");
        verify(jdbc).query(argThat(sql -> sql.contains("e.RULESET_ID = o.RULESET_ID")
                        && sql.contains("c.RULESET_ID = o.RULESET_ID") && sql.contains("e.EXAM_CODE = ?")
                        && sql.contains("c.CHECKPOINT_CODE = ?") && sql.contains("ORDER BY e.EXAM_CODE, c.CHECKPOINT_CODE")
                        && !sql.contains(hostile)),any(RowMapper.class),eq(new BigDecimal(TeacherFixture.RID)),eq(hostile),eq("801"));
        clearInvocations(jdbc);
        repository.rules(TeacherFixture.RID,"SOFT","PRIORITY_PREF","MRI");
        verify(jdbc).query(argThat(sql -> sql.contains("f.RULESET_ID = r.RULESET_ID")
                        && sql.contains("t.RULESET_ID = r.RULESET_ID") && sql.contains("(f.EXAM_CODE = ? OR t.EXAM_CODE = ?)")
                        && sql.contains("LEFT JOIN") && sql.contains("ORDER BY r.RULE_CODE")),
                any(RowMapper.class),eq(new BigDecimal(TeacherFixture.RID)),eq("SOFT"),eq("PRIORITY_PREF"),eq("MRI"),eq("MRI"));
        clearInvocations(jdbc);
        repository.checkpoints(TeacherFixture.RID,"HC_10F",null);
        verify(jdbc).query(argThat(sql -> sql.contains("LEFT JOIN") && sql.contains("l.RULESET_ID = c.RULESET_ID")
                        && sql.contains("l.LOCATION_CODE = ?")),any(RowMapper.class),eq(new BigDecimal(TeacherFixture.RID)),eq("HC_10F"));
    }

    @Test void listAndParentLookupDoNotReadRulesClob() {
        repository.listRulesets("APPROVED"); repository.findSummary(TeacherFixture.VERSION);
        verify(jdbc,times(2)).query(argThat(sql -> !sql.contains("RULES_TEXT") && !sql.contains("SELECT *")),any(RowMapper.class),any(Object[].class));
    }

    @Test void timestampOffsetAndLargeNullableNumberAreMappedExactly() throws Exception {
        reset(jdbc);
        var at = OffsetDateTime.parse("2026-10-18T08:00:00.123456+08:00");
        when(jdbc.query(anyString(),any(RowMapper.class),eq("APPROVED"))).thenAnswer(call -> {
            var rs = mock(ResultSet.class);
            when(rs.getBigDecimal("RULESET_ID")).thenReturn(new BigDecimal(TeacherFixture.RID));
            when(rs.getString("VERSION_CODE")).thenReturn("approved-fixture");
            when(rs.getString("STATUS")).thenReturn("APPROVED");
            when(rs.getObject("APPROVED_AT",OffsetDateTime.class)).thenReturn(at);
            RowMapper<?> mapper = call.getArgument(1); return List.of(mapper.mapRow(rs,0));
        });
        var s = repository.listRulesets("APPROVED").get(0);
        assertThat(s.rulesetId()).isEqualTo(TeacherFixture.RID); assertThat(s.approvedAt()).isEqualTo(at); assertThat(s.previewOnly()).isFalse();
    }
}
