package com.healthcheckassistant.v2.security;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Hidden
@RestController
public class V2CsrfController {
    public record TokenResponse(String headerName,String token) {}
    @GetMapping("/api/v2/security/csrf")
    public ResponseEntity<TokenResponse> token(HttpServletRequest request) {
        var token=(CsrfToken)request.getAttribute(CsrfToken.class.getName());
        return ResponseEntity.ok().header("Cache-Control","no-store").body(new TokenResponse(token.getHeaderName(),token.getToken()));
    }
}
