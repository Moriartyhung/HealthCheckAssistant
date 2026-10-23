package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.V2Authorization;
import com.healthcheckassistant.v2.session.dto.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import java.util.Set;

@RestController
@RequestMapping("/api/v2/sessions")
public class SessionController {
    private final SessionQueryService service;
    private final V2Authorization authorization;
    public SessionController(SessionQueryService service, V2Authorization authorization) { this.service = service; this.authorization = authorization; }
    private V2Authorization.Access access(HttpServletRequest req,HttpServletResponse res,String... names) {
        res.setHeader("Cache-Control","no-store");
        var access = authorization.requireRead(req);
        var allowed = Set.of(names);
        req.getParameterMap().forEach((key,values) -> { if (!allowed.contains(key) || values.length != 1) throw V2ApiException.invalid(); });
        return access;
    }
    @GetMapping
    public SessionListResponse list(@RequestParam(name="status",required=false) String status,
            @RequestParam(name="versionCode",required=false) String version,
            @RequestParam(name="sessionCode",required=false) String code,
            @RequestParam(name="localDateFrom",required=false) String from,
            @RequestParam(name="localDateTo",required=false) String to,
            @RequestParam(name="page",required=false) String page,@RequestParam(name="size",required=false) String size,
            HttpServletRequest req,HttpServletResponse res) {
        return service.list(status,version,from,to,page,size,code,access(req,res,"status","versionCode","sessionCode","localDateFrom","localDateTo","page","size"));
    }
    @GetMapping("/{sessionId}")
    public SessionResponse detail(@PathVariable("sessionId") String id,HttpServletRequest req,HttpServletResponse res) {
        return service.detail(id,access(req,res));
    }
    @GetMapping("/{sessionId}/preparation-report")
    public PreparationReportResponse preparationReport(@PathVariable("sessionId") String id,HttpServletRequest req,HttpServletResponse res) {
        return service.preparationReport(id,access(req,res));
    }
    @GetMapping("/{sessionId}/readiness")
    public ReadinessResponse readiness(@PathVariable("sessionId") String id,HttpServletRequest req,HttpServletResponse res) {
        return service.readiness(id,access(req,res));
    }
}
