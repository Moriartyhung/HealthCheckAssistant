package com.healthcheckassistant.v2.security;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Hidden
@RestController
public class SchedulerDemoCsrfController {
    public record TokenResponse(String token) {}

    @GetMapping(SchedulerDemoSecurityConfiguration.BASE_PATH + "/csrf")
    public TokenResponse token(HttpServletRequest request) {
        var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return new TokenResponse(token.getToken());
    }
}
