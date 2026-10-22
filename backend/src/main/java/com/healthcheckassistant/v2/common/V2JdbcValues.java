package com.healthcheckassistant.v2.common;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;

public final class V2JdbcValues {
    private V2JdbcValues() {}
    public static String id(ResultSet rs, String column) throws SQLException {
        var value = rs.getBigDecimal(column);
        return value == null ? null : value.toBigIntegerExact().toString();
    }
    public static Long number(ResultSet rs, String column) throws SQLException {
        var value = rs.getBigDecimal(column);
        return value == null ? null : value.longValueExact();
    }
    public static OffsetDateTime time(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class);
    }
    public static boolean preview(String status) {
        if (!java.util.Set.of("DRAFT", "APPROVED", "RETIRED", "ARCHIVE").contains(status))
            throw new IllegalStateException("Unknown ruleset status");
        return !"APPROVED".equals(status);
    }
}
