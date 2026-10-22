package com.healthcheckassistant.v2.common;

public class V2ApiException extends RuntimeException {
    private final int status;
    private final String code;
    public V2ApiException(int status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
    public int status() { return status; }
    public String code() { return code; }
    public static V2ApiException invalid() { return new V2ApiException(400, "INVALID_INPUT", "請求參數不正確"); }
}
