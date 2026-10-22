package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.session.dto.CreateDraftSessionRequest;
import com.healthcheckassistant.v2.session.dto.SessionResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;

@RestController
@RequestMapping("/api/v2/sessions")
public class SessionCommandController {
    private final SessionCommandService service;
    public SessionCommandController(SessionCommandService service) { this.service=service; }
    @PostMapping(consumes="application/json")
    @ApiResponse(responseCode="201",description="已建立尚未啟用的DRAFT準備容器")
    public ResponseEntity<SessionResponse> create(@RequestBody CreateDraftSessionRequest body,HttpServletRequest request) {
        if(!request.getParameterMap().isEmpty()) throw V2ApiException.invalid();
        var result=service.create(body);
        return ResponseEntity.created(URI.create("/api/v2/sessions/"+result.sessionId())).header("Cache-Control","no-store").body(result);
    }
}
