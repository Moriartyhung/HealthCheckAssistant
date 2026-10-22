package com.healthcheckassistant.v2.common;

import java.util.List;
public record V2ErrorResponse(String code, String message, String requestId, List<String> details) {}
