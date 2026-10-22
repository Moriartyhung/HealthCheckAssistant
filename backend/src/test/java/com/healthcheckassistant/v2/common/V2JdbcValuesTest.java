package com.healthcheckassistant.v2.common;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.sql.ResultSet;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class V2JdbcValuesTest {
    @Test void preservesNullAndNumbersBeyondIntAndSignedLong() throws Exception {
        var rs = mock(ResultSet.class);
        when(rs.getBigDecimal("ID")).thenReturn(new BigDecimal("9999999999999999999"));
        when(rs.getBigDecimal("SECONDS")).thenReturn(new BigDecimal("9999999999"));
        assertThat(V2JdbcValues.id(rs,"ID")).isEqualTo("9999999999999999999");
        assertThat(V2JdbcValues.number(rs,"SECONDS")).isEqualTo(9999999999L);
        assertThat(V2JdbcValues.number(rs,"MISSING")).isNull(); assertThat(V2JdbcValues.id(rs,"MISSING")).isNull();
    }
    @Test void rejectsFractionalIdsRatherThanTruncating() throws Exception {
        var rs = mock(ResultSet.class); when(rs.getBigDecimal("ID")).thenReturn(new BigDecimal("1.5"));
        assertThatThrownBy(() -> V2JdbcValues.id(rs,"ID")).isInstanceOf(ArithmeticException.class);
    }
}
