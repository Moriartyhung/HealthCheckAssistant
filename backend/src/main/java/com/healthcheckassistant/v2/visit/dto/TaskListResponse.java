package com.healthcheckassistant.v2.visit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(requiredProperties={"visitId","sessionId","rulesetId","versionCode","items","total","page","size"})
public record TaskListResponse(String visitId, String sessionId,String rulesetId,String versionCode,
        List<TaskResponse> items,long total,int page,int size) {
    public TaskListResponse { items=List.copyOf(items); }
}
