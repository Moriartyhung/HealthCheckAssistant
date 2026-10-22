package com.healthcheckassistant.v2.common;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import static org.assertj.core.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class V2ExceptionHandlerTest {
    @Test void unexpectedSqlFailureLogsCorrelatedMetadataWithoutExceptionMessages(CapturedOutput output) {
        var sql = new SQLException("sensitive-fixture-connection-and-bind-values", "42000", 942);
        var result = new V2ExceptionHandler().handle(new DataAccessResourceFailureException("sensitive-fixture-wrapper", sql));
        assertThat(result.getStatusCode().value()).isEqualTo(500);
        assertThat(result.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(result.getBody().message()).isEqualTo("服務暫時無法使用");
        assertThat(output.getAll()).contains("requestId=" + result.getBody().requestId(),
                "exceptionType=org.springframework.dao.DataAccessResourceFailureException",
                "rootCauseType=java.sql.SQLException", "sqlErrorCode=942", "sqlState=42000");
        assertThat(output.getAll().contains("sensitive-fixture")).isFalse();
        assertThat(result.getBody().details()).isEmpty();
    }
    @Test void unexpectedNonSqlFailureIsLoggedWithoutMessageOrThrowableDump(CapturedOutput output) {
        var result = new V2ExceptionHandler().handle(new IllegalStateException("sensitive-fixture-runtime"));
        assertThat(output.getAll()).contains("requestId=" + result.getBody().requestId(),
                "exceptionType=java.lang.IllegalStateException", "sqlErrorCode=none", "sqlState=none", "origin=");
        assertThat(output.getAll().contains("sensitive-fixture")).isFalse();
        assertThat(output.getAll().contains("\tat ")).isFalse();
    }
    @Test void expectedClientErrorsPreserveContractAndDoNotCreateServerErrorLogs(CapturedOutput output) {
        var result = new V2ExceptionHandler().handle(new V2ApiException(403,"FORBIDDEN","無權查詢此資料"));
        assertThat(result.getStatusCode().value()).isEqualTo(403);
        assertThat(result.getBody().code()).isEqualTo("FORBIDDEN");
        assertThat(output.getAll()).doesNotContain("V2 request failed");
    }
    @Test void unsafeSqlStateAndCauseCycleCannotLeakOrHang(CapturedOutput output) {
        var sql = new SQLException("sensitive-fixture-message", "sensitive-fixture-state", 17002);
        var wrapper = new RuntimeException("sensitive-fixture-wrapper",sql);
        sql.initCause(wrapper);
        new V2ExceptionHandler().handle(wrapper);
        assertThat(output.getAll()).contains("sqlErrorCode=17002", "sqlState=unavailable");
        assertThat(output.getAll().contains("sensitive-fixture")).isFalse();
    }
}
