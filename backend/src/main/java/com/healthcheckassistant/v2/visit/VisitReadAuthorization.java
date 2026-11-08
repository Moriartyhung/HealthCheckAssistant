package com.healthcheckassistant.v2.visit;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.V2Authorization;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
public class VisitReadAuthorization {
    private final V2Authorization base;
    private final VisitScopeResolver resolver;
    public VisitReadAuthorization(V2Authorization base,VisitScopeResolver resolver) { this.base=base;this.resolver=resolver; }
    public record Access(boolean preview,VisitReadScope scope) {}
    public Access require(HttpServletRequest request) {
        var read=base.requireRead(request);
        if(!request.isUserInRole("V2_VISIT_READ")) throw forbidden();
        var principal=request.getUserPrincipal();
        var scope=resolver.resolve(principal).orElseThrow(VisitReadAuthorization::forbidden);
        if(!principal.getName().equals(scope.subject())) throw forbidden();
        return new Access(read.preview(),scope);
    }
    /** Re-resolve before returning data; a revoked or narrowed grant must not release the old query snapshot. */
    public void verifyStillAuthorized(HttpServletRequest request,Access original) {
        if(!original.equals(require(request))) throw forbidden();
    }
    static V2ApiException forbidden() { return new V2ApiException(403,"FORBIDDEN","無權查詢此資料"); }
}
