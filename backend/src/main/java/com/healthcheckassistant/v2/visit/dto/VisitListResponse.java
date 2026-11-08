package com.healthcheckassistant.v2.visit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(requiredProperties={"sessionId","rulesetId","versionCode","items","total","page","size"})
public record VisitListResponse(String sessionId,String rulesetId,String versionCode,
        List<VisitResponse> items,long total,int page,int size) {
    public VisitListResponse { items=List.copyOf(items); }
}
