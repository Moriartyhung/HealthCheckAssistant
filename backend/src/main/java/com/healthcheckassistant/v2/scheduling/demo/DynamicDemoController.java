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

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

@RestController
@Hidden
@RequestMapping("/api/v2/scheduler-demo")
class DynamicDemoController {
    private static final Pattern VERSION_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,128}");
    private static final Pattern SNAPSHOT = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern ALIAS = Pattern.compile("SYN-[A-Za-z0-9_-]{1,120}");
    private final SchedulerDemoAccess access;
    private final ObjectProvider<DynamicDemoService> service;

    DynamicDemoController(SchedulerDemoAccess access, ObjectProvider<DynamicDemoService> service) {
        this.access = access;
        this.service = service;
    }

    @GetMapping("/dynamic/scenarios")
    ResponseEntity<List<DynamicDemoCatalog.ScenarioLabel>> scenarios(HttpServletRequest request) {
        actor(request);
        bodyless(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.getObject().scenarios());
    }

    @PostMapping("/scenarios/{id}/replans/{stepId}/{strategy}")
    ResponseEntity<DynamicDemoService.Job> submit(@PathVariable String id, @PathVariable String stepId,
                                                 @PathVariable String strategy, HttpServletRequest request) {
        String owner = actor(request);
        bodyless(request);
        var version = version(request);
        String alias = required(request, "X-HC-Scheduler-Visit", ALIAS);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(service.getObject().submit(owner, id, stepId, strategy, alias, version));
    }

    @GetMapping("/dynamic/jobs/{id}")
    ResponseEntity<DynamicDemoService.Job> get(@PathVariable String id, HttpServletRequest request) {
        String owner = actor(request);
        bodyless(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.getObject().get(owner, id));
    }

    @GetMapping("/scenarios/{id}/steps/{stepId}/baseline-next/{visitAlias}")
    ResponseEntity<DynamicDemoService.Baseline> baseline(@PathVariable String id, @PathVariable String stepId,
                                                        @PathVariable String visitAlias, HttpServletRequest request) {
        actor(request);
        bodyless(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.getObject().baseline(id, stepId, visitAlias, version(request)));
    }

    private static DynamicDemoService.Version version(HttpServletRequest request) {
        return new DynamicDemoService.Version(required(request, "X-HC-Scheduler-Baseline-Run", VERSION_ID),
                required(request, "X-HC-Scheduler-Baseline-Revision", VERSION_ID),
                required(request, "X-HC-Scheduler-Snapshot", SNAPSHOT));
    }

    private static String required(HttpServletRequest request, String header, Pattern format) {
        var values = request.getHeaders(header);
        if (!values.hasMoreElements()) throw V2ApiException.invalid();
        String value = values.nextElement();
        if (values.hasMoreElements() || value.length() > 128 || !format.matcher(value).matches()) {
            throw V2ApiException.invalid();
        }
        return value;
    }

    private static void bodyless(HttpServletRequest request) {
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null
                || request.getQueryString() != null) throw V2ApiException.invalid();
        try {
            if (request.getInputStream().read() != -1) throw V2ApiException.invalid();
        } catch (IOException invalid) {
            throw V2ApiException.invalid();
        }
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
