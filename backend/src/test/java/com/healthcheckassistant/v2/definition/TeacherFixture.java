package com.healthcheckassistant.v2.definition;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.*;
import java.util.regex.Pattern;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Frozen teacher source, synthetic IDs only in memory. Not a SQL parser or Oracle substitute. */
final class TeacherFixture {
    static final String VERSION = "TCHR2026_608BA873D2379FB0B04A";
    static final String RID = "9999999999999900001";
    static Map<String,List<Map<String,Object>>> rows() throws Exception {
        try (var in = TeacherFixture.class.getResourceAsStream("/v2/teacher-draft.json")) {
            return new ObjectMapper().readValue(in, new TypeReference<>() {});
        }
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void install(JdbcTemplate jdbc) throws Exception {
        var data = rows();
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(call -> {
            String sql = call.getArgument(0);
            var table = Pattern.compile("FROM HEALTH_CHECK\\.(HC_[A-Z_]+)").matcher(sql);
            if (!table.find()) throw new AssertionError("Unexpected SQL target");
            Object[] args = (Object[]) call.getRawArguments()[2];
            List<Map<String,Object>> selected = new ArrayList<>(data.get(table.group(1)));
            var where = sql.substring(sql.indexOf("WHERE"));
            if (table.group(1).equals("HC_EXAM_RULE") && where.contains("(f.EXAM_CODE = ? OR t.EXAM_CODE = ?)")) {
                Object exam = args[args.length - 1];
                selected.removeIf(row -> !Objects.equals(row.get("FROM_EXAM_CODE"),exam)
                        && !Objects.equals(row.get("TO_EXAM_CODE"),exam));
                where = where.replace("(f.EXAM_CODE = ? OR t.EXAM_CODE = ?)","1=1");
            }
            // Only the simple predicates exercised by these fixtures; SQL binding is also unit-tested.
            var predicates = Pattern.compile("(?:[a-z]\\.)?([A-Z_]+) = \\?").matcher(where);
            int index = 0;
            while (predicates.find()) {
                String key = predicates.group(1); Object value = args[index++];
                selected.removeIf(row -> !Objects.equals(String.valueOf(row.getOrDefault(key,row.get("L_" + key))), String.valueOf(value)));
            }
            if (where.contains("LOCATION_ID IS NULL")) selected.removeIf(row -> row.get("LOCATION_ID") != null);
            if (where.contains("LOCATION_ID IS NOT NULL")) selected.removeIf(row -> row.get("LOCATION_ID") == null);
            RowMapper mapper = call.getArgument(1); List<Object> result = new ArrayList<>();
            for (var row : selected) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getString(anyString())).thenAnswer(c -> {
                    Object v = row.get(c.getArgument(0)); return v == null ? null : v.toString();
                });
                when(rs.getBigDecimal(anyString())).thenAnswer(c -> {
                    Object v = row.get(c.getArgument(0)); return v == null ? null : new BigDecimal(v.toString());
                });
                result.add(mapper.mapRow(rs, result.size()));
            }
            return result;
        });
    }
}
