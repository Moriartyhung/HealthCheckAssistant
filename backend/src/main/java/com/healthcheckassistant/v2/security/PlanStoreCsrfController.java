package com.healthcheckassistant.v2.security;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * CSRF token for the plan-store write chain. Same conditions as {@link PlanStoreWriteSecurityConfiguration}; reachable
 * only through that chain (write account, loopback). The token is returned once to the caller and never logged.
 */
@Hidden
@RestController
@Conditional(PlanStoreApiMode.Enabled.class)
class PlanStoreCsrfController {
    record TokenResponse(String headerName, String token) {}

    @GetMapping(PlanStoreWriteSecurityConfiguration.CSRF_PATH)
    ResponseEntity<TokenResponse> token(HttpServletRequest request) {
        var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(new TokenResponse(token.getHeaderName(), token.getToken()));
    }
}
