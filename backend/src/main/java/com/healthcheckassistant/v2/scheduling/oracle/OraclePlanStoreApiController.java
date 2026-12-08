package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.common.V2ApiException;
import jakarta.servlet.http.HttpServletRequest;
import com.healthcheckassistant.v2.security.PlanStoreApiMode;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

/**
 * Stage 07B W1 plan-store API. Exists only in one of the two {@link PlanStoreApiMode} modes: the Oracle test mode
 * (profile {@code scheduler-oracle-test} and {@code HC_PLANSTORE_ORACLE_ENABLED=true}, wired by
 * {@link OraclePlanStoreApiConfiguration}) or the synthetic demo mode (V2.1 A2, wired by
 * {@link DemoPlanStoreApiConfiguration}); otherwise the paths do not exist. Commands carry no body: the server takes the
 * actual time from its clock (the demo from its simulated timeline).
 */
@RestController
@Conditional(PlanStoreApiMode.Enabled.class)
@RequestMapping("/api/v2")
class OraclePlanStoreApiController {
    static final String STATE_REV = "X-HC-State-Rev";
    static final String PLAN_VERSION = "X-HC-Plan-Version";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final OraclePlanStoreApiService service;

    OraclePlanStoreApiController(OraclePlanStoreApiService service) { this.service = service; }

    @GetMapping("/sessions/{sessionId}/plan-state")
    ResponseEntity<OraclePlanStoreApiService.PlanStateResponse> planState(@PathVariable String sessionId) {
        var body = service.planState(sessionId);
        return ok(body, body.revision());
    }

    @GetMapping("/tasks/{taskId}/executions")
    ResponseEntity<OraclePlanStoreApiService.TaskExecutionsResponse> executions(@PathVariable String taskId) {
        var body = service.executions(taskId);
        return ok(body, body.revision());
    }

    @PostMapping("/sessions/{sessionId}/tasks/{taskId}/start")
    ResponseEntity<OraclePlanStoreApiService.CommandResponse> start(HttpServletRequest request, Principal principal,
            @PathVariable String sessionId, @PathVariable String taskId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
            @RequestHeader(name = STATE_REV, required = false) String stateRev,
            @RequestHeader(name = PLAN_VERSION, required = false) String planVersion) {
        bodyless(request);
        var body = service.start(sessionId, taskId, key, stateRev, planVersion, principal == null ? null : principal.getName());
        return ok(body, body.revision());
    }

    @PostMapping("/sessions/{sessionId}/tasks/{taskId}/complete")
    ResponseEntity<OraclePlanStoreApiService.CommandResponse> complete(HttpServletRequest request, Principal principal,
            @PathVariable String sessionId, @PathVariable String taskId,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
            @RequestHeader(name = STATE_REV, required = false) String stateRev,
            @RequestHeader(name = PLAN_VERSION, required = false) String planVersion) {
        bodyless(request);
        var body = service.complete(sessionId, taskId, key, stateRev, planVersion, principal == null ? null : principal.getName());
        return ok(body, body.revision());
    }

    /** No client-supplied time, slot or actor: a command with a body is refused before anything is read. */
    private static void bodyless(HttpServletRequest request) {
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) throw V2ApiException.invalid();
    }

    private static <T> ResponseEntity<T> ok(T body, long revision) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(STATE_REV, Long.toString(revision)).body(body);
    }
}
