package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.visit.dto.*;
import org.springframework.stereotype.Service;
import java.util.Set;

@Service
public class VisitReadService {
    private final VisitReadRepository repository;
    public VisitReadService(VisitReadRepository repository) { this.repository=repository; }
    public VisitListResponse visits(String id,String page,String size,VisitReadAuthorization.Access access) {
        validId(id); var paging=VisitReadPage.parse(page,size);
        var patients=access.scope().patients(id);
        if(patients.isEmpty()) throw VisitReadAuthorization.forbidden();
        var result=repository.visits(id,patients,access.preview(),paging).orElseThrow(()->missing("SESSION_NOT_FOUND","找不到健檢場次"));
        var context=result.context(); authorize(context,access.preview());
        if(!id.equals(context.sessionId())) throw inconsistent();
        for(var item:result.items())
            if(!id.equals(item.sessionId()) || !context.rulesetId().equals(item.rulesetId())
                    || !access.scope().allows(id,item.patientId())
                    || (!access.preview() && ("ARCHIVE".equals(item.flowMode()) || "ARCHIVED".equals(item.status())))) throw inconsistent();
        return new VisitListResponse(id,context.rulesetId(),context.versionCode(),result.items(),result.total(),paging.page(),paging.size());
    }
    public TaskListResponse tasks(String id,String page,String size,VisitReadAuthorization.Access access) {
        validId(id); var paging=VisitReadPage.parse(page,size);
        var result=repository.tasks(id,access.scope(),paging).orElseThrow(()->missing("VISIT_NOT_FOUND","找不到受檢紀錄"));
        var context=result.context();
        if(!id.equals(context.visitId()) || !access.scope().allows(context.sessionId(),context.patientId()))
            throw missing("VISIT_NOT_FOUND","找不到受檢紀錄");
        authorize(context,access.preview());
        if(!access.preview() && ("ARCHIVE".equals(context.flowMode()) || "ARCHIVED".equals(context.visitStatus())))
            throw VisitReadAuthorization.forbidden();
        for(var item:result.items())
            if(!id.equals(item.visitId()) || !context.sessionId().equals(item.sessionId())
                    || !context.rulesetId().equals(item.rulesetId())) throw inconsistent();
        return new TaskListResponse(id,context.sessionId(),context.rulesetId(),context.versionCode(),result.items(),result.total(),paging.page(),paging.size());
    }
    private static void validId(String id) { if(id==null || !id.matches("[1-9][0-9]{0,18}")) throw V2ApiException.invalid(); }
    private static void authorize(VisitReadRepository.Context c,boolean preview) {
        if(!preview && (!"APPROVED".equals(c.rulesetStatus()) || !"LIVE".equals(c.mode())
                || !Set.of("OPEN","CLOSED").contains(c.status()))) throw VisitReadAuthorization.forbidden();
    }
    private static V2ApiException missing(String code,String message) { return new V2ApiException(404,code,message); }
    private static IllegalStateException inconsistent() { return new IllegalStateException("Inconsistent scoped visit result"); }
}
