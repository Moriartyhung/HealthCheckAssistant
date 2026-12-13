
package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.ws1.dto.Ws1CheckResponse;
import com.healthcheckassistant.ws2.dto.Ws2CompleteResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.regex.Pattern;

import static com.healthcheckassistant.v2.scheduling.demo.DynamicDemoController.bodyless;
import static com.healthcheckassistant.v2.scheduling.demo.DynamicDemoController.required;

@RestController
@Profile("v2-local-dev")
@ConditionalOnProperty(name = IntegratedDemoController.ENABLE, havingValue = "true")
@RequestMapping("/api/v2/scheduler-demo/integrated")
class IntegratedDemoController {
    static final String ENABLE = "V2_SCHEDULER_INTEGRATED_ENABLED";
    private static final String VERSION = "X-HC-Demo-Plan-Version";
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,96}");
    private final ObjectProvider<IntegratedDemoService> demo;

    IntegratedDemoController(ObjectProvider<IntegratedDemoService> demo) { this.demo = demo; }

    @GetMapping
    ResponseEntity<IntegratedDemoService.View> view(HttpServletRequest request) {
        bodyless(request);
        return ok(demo.getObject().view());
    }

    @PostMapping("/initial")
    ResponseEntity<IntegratedDemoService.View> initial(HttpServletRequest request) {
        bodyless(request);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(demo.getObject().initial());
    }

    @GetMapping("/initial-comparison")
    ResponseEntity<IntegratedDemoService.ComparisonView> comparison(HttpServletRequest request) {
        bodyless(request);
        return ok(demo.getObject().comparison());
    }

    @PostMapping("/initial-comparison")
    ResponseEntity<IntegratedDemoService.ComparisonView> compareInitial(HttpServletRequest request) {
        bodyless(request);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(demo.getObject().compareInitial());
    }

    @PostMapping("/apply")
    ResponseEntity<IntegratedDemoService.View> apply(HttpServletRequest request) {
        bodyless(request);
        return ok(demo.getObject().apply(required(request, VERSION, ID)));
    }

    @PostMapping("/ws1")
    ResponseEntity<Ws1CheckResponse> check(HttpServletRequest request) {
        bodyless(request);
        return ok(demo.getObject().check(required(request, "X-HC-Demo-Patient", ID),
                required(request, "X-HC-Demo-Station", ID), required(request, VERSION, ID)));
    }

    @PostMapping("/ws2")
    ResponseEntity<Ws2CompleteResponse> complete(HttpServletRequest request) {
        bodyless(request);
        return ok(demo.getObject().complete(required(request, "X-HC-Demo-Code", ID),
                required(request, "X-HC-Demo-Patient", ID), required(request, "X-HC-Demo-Station", ID),
                required(request, VERSION, ID)));
    }

    /* Android synthetic client. Read models are scoped to one visit or one station; commands share the same service. */

    /* V2.1 U1: a synthetic patient account reads only its own visit; the patient comes from the login, never the client. */

    @GetMapping("/me")
    ResponseEntity<IntegratedDemoService.MobilePatient> me(HttpServletRequest request, java.security.Principal principal) {
        bodyless(request);
        return ok(demo.getObject().patient(self(principal)));
    }

    @GetMapping("/mobile/me")
    ResponseEntity<IntegratedDemoService.MobilePatient> mobileMe(HttpServletRequest request, java.security.Principal principal) {
        return me(request, principal);
    }

    private static String self(java.security.Principal principal) {
        if (principal == null || !com.healthcheckassistant.v2.security.DemoPatientAccounts.username(principal.getName())) {
            throw new com.healthcheckassistant.v2.common.V2ApiException(403, "FORBIDDEN", "無權執行此操作");
        }
        return principal.getName();
    }

    @GetMapping("/mobile/directory")
    ResponseEntity<IntegratedDemoService.MobileDirectory> directory(HttpServletRequest request) {
        bodyless(request);
        return ok(demo.getObject().directory());
    }

    @GetMapping("/mobile/patients/{patientId}")
    ResponseEntity<IntegratedDemoService.MobilePatient> patient(HttpServletRequest request,
                                                               @PathVariable String patientId) {
        bodyless(request);
        return ok(demo.getObject().patient(id(patientId)));
    }

    @GetMapping("/mobile/stations/{stationId}")
    ResponseEntity<IntegratedDemoService.MobileStation> station(HttpServletRequest request,
                                                               @PathVariable String stationId) {
        bodyless(request);
        return ok(demo.getObject().station(id(stationId)));
    }

    @PostMapping("/mobile/ws1")
    ResponseEntity<Ws1CheckResponse> mobileCheck(HttpServletRequest request) {
        return check(request);
    }

    @PostMapping("/mobile/ws2")
    ResponseEntity<Ws2CompleteResponse> mobileComplete(HttpServletRequest request) {
        return complete(request);
    }

    private static String id(String value) {
        if (value == null || !ID.matcher(value).matches()) throw com.healthcheckassistant.v2.common.V2ApiException.invalid();
        return value;
    }

    @PostMapping("/retry")
    ResponseEntity<IntegratedDemoService.View> retry(HttpServletRequest request) {
        bodyless(request);
        return ok(demo.getObject().retry());
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
