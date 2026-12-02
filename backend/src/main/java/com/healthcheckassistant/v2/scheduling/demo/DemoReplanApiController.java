package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.PlanStoreApiMode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.regex.Pattern;

/**
 * V2.1 A3: P5 (replan candidate) and P6 (activate it) on the integrated demo, only in the synthetic demo mode of
 * {@link PlanStoreApiMode}. The Oracle test mode has no P5/P6 (still frozen). Both commands are bodyless: the server
 * solves and verifies, and only a candidate it produced can be activated; a client never sends slots. Protected by the
 * plan-store write chain (writer account, loopback, CSRF).
 */
@RestController
@Conditional(PlanStoreApiMode.Demo.class)
@RequestMapping("/api/v2")
class DemoReplanApiController {
    static final String STATE_REV = "X-HC-State-Rev";
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._:-]{1,80}");
    private static final Pattern REVISION = Pattern.compile("0|[1-9][0-9]{0,17}");

    record SlotView(String taskId, String offeringId, int startSec, int endSec) {}

    record ReplanCandidateResponse(String dataClass, String publicationStatus, String sessionId, String outcome,
                                   long baseRevision, String baseVersion, String candidateVersion, String solverStatus,
                                   String javaValidation, List<SlotView> slots) {}

    record ActivateResponse(String dataClass, String sessionId, String outcome, String version, String parentVersion,
                            long revision) {}

    private final ObjectProvider<IntegratedDemoService> demo;

    DemoReplanApiController(ObjectProvider<IntegratedDemoService> demo) { this.demo = demo; }

    @PostMapping("/sessions/{sessionId}/replans")
    ResponseEntity<ReplanCandidateResponse> replan(HttpServletRequest request, @PathVariable String sessionId,
            @RequestHeader(name = STATE_REV, required = false) String stateRev) throws InterruptedException {
        bodyless(request);
        long expected = revision(stateRev);
        var service = session(sessionId);
        var proposal = service.proposeReplan(expected);
        var slots = proposal.slots().stream()
                .map(slot -> new SlotView(slot.taskId(), slot.offeringId(), slot.startSec(), slot.endSec())).toList();
        var body = new ReplanCandidateResponse("SYNTHETIC", "NOT_PUBLISHED", proposal.sessionId(), "CANDIDATE_READY",
                proposal.baseRevision(), proposal.baseVersion(), proposal.candidateVersion(), proposal.solverStatus(),
                "PASSED", slots);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(STATE_REV, Long.toString(proposal.baseRevision())).body(body);
    }

    @PostMapping("/sessions/{sessionId}/plans/{version}/activate")
    ResponseEntity<ActivateResponse> activate(HttpServletRequest request, @PathVariable String sessionId,
            @PathVariable String version, @RequestHeader(name = STATE_REV, required = false) String stateRev) {
        bodyless(request);
        long expected = revision(stateRev);
        if (version == null || !VERSION.matcher(version).matches()) throw V2ApiException.invalid();
        var activated = session(sessionId).activateCandidate(version, expected);
        var body = new ActivateResponse("SYNTHETIC", activated.sessionId(), "ACTIVATED", activated.version(),
                activated.parentVersion(), activated.revision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(STATE_REV, Long.toString(activated.revision())).body(body);
    }

    private IntegratedDemoService session(String sessionId) {
        if (sessionId == null || !ID.matcher(sessionId).matches()) throw V2ApiException.invalid();
        var service = demo.getObject();
        if (!service.sessionId().equals(sessionId)) throw new V2ApiException(404, "SESSION_NOT_FOUND", "找不到場次");
        return service;
    }

    private static long revision(String stateRev) {
        if (stateRev == null || !REVISION.matcher(stateRev).matches()) throw V2ApiException.invalid();
        return Long.parseLong(stateRev);
    }

    /** No client-supplied slots, times or versions in a body: a command with a body is refused before anything is read. */
    private static void bodyless(HttpServletRequest request) {
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) throw V2ApiException.invalid();
    }
}
