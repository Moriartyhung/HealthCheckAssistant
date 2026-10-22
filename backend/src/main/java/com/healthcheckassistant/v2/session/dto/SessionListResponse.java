package com.healthcheckassistant.v2.session.dto;
import java.util.List;
public record SessionListResponse(List<SessionResponse> items, long total, int page, int size) {}
