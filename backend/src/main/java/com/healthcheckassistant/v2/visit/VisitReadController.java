package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.visit.dto.*;
import jakarta.servlet.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.Set;

@RestController
@RequestMapping("/api/v2")
public class VisitReadController {
    private final VisitReadService service;
    private final VisitReadAuthorization authorization;
    public VisitReadController(VisitReadService service,VisitReadAuthorization authorization) { this.service=service;this.authorization=authorization; }
    private VisitReadAuthorization.Access access(HttpServletRequest request,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        var access=authorization.require(request);
        request.getParameterMap().forEach((key,values)->{
            if(!Set.of("page","size").contains(key) || values.length!=1) throw V2ApiException.invalid();
        });
        return access;
    }
    @GetMapping("/sessions/{sessionId}/visits")
    public VisitListResponse visits(@PathVariable("sessionId") String id,
            @RequestParam(required=false,name="page") String page,@RequestParam(required=false,name="size") String size,
            HttpServletRequest request,HttpServletResponse response) {
        var access=access(request,response);
        var result=service.visits(id,page,size,access);
        authorization.verifyStillAuthorized(request,access);
        return result;
    }
    @GetMapping("/visits/{visitId}/tasks")
    public TaskListResponse tasks(@PathVariable("visitId") String id,
            @RequestParam(required=false,name="page") String page,@RequestParam(required=false,name="size") String size,
            HttpServletRequest request,HttpServletResponse response) {
        var access=access(request,response);
        var result=service.tasks(id,page,size,access);
        authorization.verifyStillAuthorized(request,access);
        return result;
    }
}
