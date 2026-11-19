package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.SchedulerDemoAccess;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Hidden
@RequestMapping("/api/v2/scheduler-demo")
class SchedulerDemoController {
    private final SchedulerDemoAccess access;
    private final ObjectProvider<SchedulerDemoService> service;

    SchedulerDemoController(SchedulerDemoAccess access, ObjectProvider<SchedulerDemoService> service) {
        this.access = access;
        this.service = service;
    }

    @GetMapping("/strategies")
    ResponseEntity<List<String>> strategies(HttpServletRequest request) {
        actor(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(SchedulerDemoService.STRATEGIES);
    }

    @GetMapping("/scenarios")
    ResponseEntity<List<DemoScenarioCatalog.Label>> scenarios(HttpServletRequest request) {
        actor(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.getObject().scenarios());
    }

    @PostMapping("/scenarios/{id}/runs/{strategy}")
    ResponseEntity<SchedulerDemoService.Job> run(@PathVariable String id, @PathVariable String strategy,
                                                  HttpServletRequest request) {
        return submit(id, strategy, request);
    }

    @PostMapping("/scenarios/{id}/comparisons")
    ResponseEntity<SchedulerDemoService.Job> compare(@PathVariable String id, HttpServletRequest request) {
        return submit(id, null, request);
    }

    @GetMapping("/jobs/{id}")
    ResponseEntity<SchedulerDemoService.Job> get(@PathVariable String id, HttpServletRequest request) {
        String owner = actor(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.getObject().get(owner, id));
    }

    private ResponseEntity<SchedulerDemoService.Job> submit(String id, String strategy, HttpServletRequest request) {
        String owner = actor(request);
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null
                || request.getQueryString() != null) throw V2ApiException.invalid();
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(service.getObject().submit(owner, id, strategy));
    }

    private String actor(HttpServletRequest request) {
        if (!access.enabled()) throw new V2ApiException(503, "FEATURE_DISABLED", "本機排程展示尚未啟用");
        if (request.getUserPrincipal() == null) throw new V2ApiException(401, "UNAUTHENTICATED", "請先登入");
        if (!request.isUserInRole("V2_READ") || !request.isUserInRole("V2_PREVIEW")) {
            throw new V2ApiException(403, "FORBIDDEN", "無權使用合成排程展示");
        }
        return request.getUserPrincipal().getName();
    }
}
