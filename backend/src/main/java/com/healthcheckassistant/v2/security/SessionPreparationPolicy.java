package com.healthcheckassistant.v2.security;

import com.healthcheckassistant.v2.common.V2ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.util.Collections;
import java.util.Set;

/** A command must come through the approved HTTP security chain, including CSRF and authorization. */
@Component
public class SessionPreparationPolicy {
    private static final String ATTRIBUTE = SessionPreparationPolicy.class.getName()+".approved";
    private final Object marker = new Object();
    private final V2DraftSessionSettings settings;
    public SessionPreparationPolicy(V2DraftSessionSettings settings) { this.settings=settings; }
    static boolean matches(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return ("GET".equals(request.getMethod()) && "/api/v2/security/csrf".equals(path)) || isCreate(request);
    }
    private static boolean isCreate(HttpServletRequest request) {
        return "POST".equals(request.getMethod()) && "/api/v2/sessions".equals(
                request.getRequestURI().substring(request.getContextPath().length()));
    }
    void checkRequest(HttpServletRequest request) {
        if (!settings.enabled()) throw new V2ApiException(503,"FEATURE_DISABLED","場次準備寫入尚未啟用");
        if (!Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(request.getRemoteAddr())) throw forbidden();
        var origins = Collections.list(request.getHeaders("Origin"));
        if (origins.isEmpty() && "GET".equals(request.getMethod())) return;
        if (origins.size()!=1 || !settings.allowedOrigins().contains(origins.get(0))) throw forbidden();
    }
    // Called only by the command chain AFTER CSRF and authorization, never by controllers.
    void approve(HttpServletRequest request) { request.setAttribute(ATTRIBUTE,marker); }
    public String requireCreateActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken)
            throw new V2ApiException(401,"UNAUTHENTICATED","請先登入");
        Set<String> required=Set.of("ROLE_V2_READ","ROLE_V2_PREVIEW","ROLE_V2_SESSION_MANAGE");
        if (!auth.getAuthorities().stream().map(Object::toString).collect(java.util.stream.Collectors.toSet()).containsAll(required))
            throw forbidden();
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) throw forbidden();
        var request=attributes.getRequest();
        checkRequest(request);
        if (!isCreate(request) || request.getAttribute(ATTRIBUTE)!=marker) throw forbidden();
        String actor=auth.getName();
        if (actor==null || actor.isBlank() || actor.codePointCount(0,actor.length())>100
                || actor.codePoints().anyMatch(Character::isISOControl)) throw forbidden();
        return actor;
    }
    private static V2ApiException forbidden() { return new V2ApiException(403,"FORBIDDEN","無權執行此操作"); }
}
