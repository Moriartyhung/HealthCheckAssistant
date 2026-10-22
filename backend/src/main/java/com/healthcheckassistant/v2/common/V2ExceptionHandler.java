package com.healthcheckassistant.v2.common;

import java.util.List;
import java.util.UUID;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.sql.SQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "com.healthcheckassistant.v2")
public class V2ExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(V2ExceptionHandler.class);
    @ExceptionHandler(Exception.class)
    public ResponseEntity<V2ErrorResponse> handle(Exception exception) {
        int status = 500; String code = "INTERNAL_ERROR"; String message = "服務暫時無法使用";
        if (exception instanceof V2ApiException api) {
            status = api.status(); code = api.code(); message = api.getMessage();
        } else if (exception instanceof HttpMessageNotReadableException) {
            status = 400; code = "INVALID_INPUT"; message = "請求參數不正確";
        } else if (exception instanceof ErrorResponse error && error.getStatusCode().is4xxClientError()) {
            status = error.getStatusCode().value(); code = "INVALID_INPUT"; message = "請求參數不正確";
        }
        String requestId = UUID.randomUUID().toString();
        if (status >= 500) logFailure(requestId, exception);
        return ResponseEntity.status(status).header("Cache-Control", "no-store")
                .body(new V2ErrorResponse(code, message, requestId, List.of()));
    }
    private static void logFailure(String requestId, Exception exception) {
        // Never log Throwable/message, SQL, binds, request headers/body, or connection settings.
        Throwable root = exception;
        SQLException sql = null;
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        Throwable cursor = exception;
        for (int depth = 0; cursor != null && depth < 16 && seen.add(cursor); depth++) {
            root = cursor;
            if (sql == null && cursor instanceof SQLException found) sql = found;
            cursor = cursor.getCause();
        }
        String sqlState = sql == null ? "none" : sql.getSQLState();
        if (sql != null && (sqlState == null || !sqlState.matches("[A-Z0-9]{5}"))) sqlState = "unavailable";
        var frames = root.getStackTrace();
        String origin = frames.length == 0 ? "unavailable"
                : frames[0].getClassName() + "#" + frames[0].getMethodName() + ":" + frames[0].getLineNumber();
        log.error("V2 request failed requestId={} exceptionType={} rootCauseType={} sqlErrorCode={} sqlState={} origin={}",
                requestId, exception.getClass().getName(), root.getClass().getName(),
                sql == null ? "none" : Integer.toString(sql.getErrorCode()), sqlState, origin);
    }
}
