package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.SchedulerDemoAccess;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

@RestController
@Hidden
@RequestMapping("/api/v2/scheduler-demo/analytics")
class SchedulingAnalyticsController {
    private static final int MAX_BODY_BYTES = 512;

    private final SchedulerDemoAccess access;
    private final ObjectProvider<SchedulingAnalyticsService> service;
    private final ObjectMapper json;

    SchedulingAnalyticsController(SchedulerDemoAccess access, ObjectProvider<SchedulingAnalyticsService> service,
                                  ObjectMapper json) {
        this.access = access;
        this.service = service;
        this.json = json;
    }

    @GetMapping("/scenarios")
    ResponseEntity<List<SchedulingAnalyticsCatalog.ScenarioInfo>> scenarios(HttpServletRequest request) {
        actor(request);
        return ok(service.getObject().scenarios());
    }

    @GetMapping("/saved")
    ResponseEntity<List<SchedulingAnalyticsCatalog.SavedInfo>> saved(HttpServletRequest request) {
        actor(request);
        return ok(service.getObject().saved());
    }

    @GetMapping("/saved/{id}")
    ResponseEntity<JsonNode> saved(@PathVariable String id, HttpServletRequest request) {
        actor(request);
        return ok(service.getObject().saved(id));
    }

    @PostMapping(path = "/jobs", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SchedulingAnalyticsService.Job> submit(HttpServletRequest request) {
        String owner = actor(request);
        var command = command(request);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(service.getObject().submit(owner, command.scenarioId(), command.mode(), command.solverBudgetSec()));
    }

    @GetMapping("/jobs/{id}")
    ResponseEntity<SchedulingAnalyticsService.Job> job(@PathVariable String id, HttpServletRequest request) {
        return ok(service.getObject().get(actor(request), id));
    }

    @PostMapping("/jobs/{id}/save")
    ResponseEntity<SchedulingAnalyticsCatalog.SavedInfo> save(@PathVariable String id, HttpServletRequest request) {
        String owner = actor(request);
        try {
            if (request.getQueryString() != null || request.getInputStream().read() >= 0) {
                throw V2ApiException.invalid();
            }
        } catch (IOException invalid) {
            throw V2ApiException.invalid();
        }
        return ok(service.getObject().save(owner, id));
    }

    private Command command(HttpServletRequest request) {
        if (request.getQueryString() != null || request.getContentLengthLong() > MAX_BODY_BYTES) {
            throw V2ApiException.invalid();
        }
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) throw V2ApiException.invalid();
            var body = json.reader().with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
            if (body == null || !body.isObject() || body.size() != (body.has("solverBudgetSec") ? 3 : 2)
                    || !body.path("scenarioId").isTextual() || !body.path("mode").isTextual()) {
                throw V2ApiException.invalid();
            }
            JsonNode budget = body.get("solverBudgetSec");
            if (budget != null && (!budget.isIntegralNumber() || !budget.canConvertToInt())) {
                throw V2ApiException.invalid();
            }
            return new Command(body.path("scenarioId").textValue(),
                    SchedulingAnalyticsService.Mode.valueOf(body.path("mode").textValue()), budget == null ? null : budget.intValue());
        } catch (IOException | IllegalArgumentException invalid) {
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

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private record Command(String scenarioId, SchedulingAnalyticsService.Mode mode, Integer solverBudgetSec) {}
}
