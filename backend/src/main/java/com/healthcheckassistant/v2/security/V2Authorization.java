package com.healthcheckassistant.v2.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import com.healthcheckassistant.v2.common.V2ApiException;

/** Consumes only the container's trusted identity. Does not authenticate HTTP headers. */
@Component
public class V2Authorization {
    private final V2DraftSessionSettings writeSettings;
    public V2Authorization(V2DraftSessionSettings writeSettings) { this.writeSettings=writeSettings; }
    public record Access(boolean preview,boolean canSaveDraft) {
        public Access(boolean preview) { this(preview,false); }
    }
    public Access requireRead(HttpServletRequest request) {
        if (request.getUserPrincipal() == null)
            throw new V2ApiException(401, "UNAUTHENTICATED", "請先登入");
        if (!request.isUserInRole("V2_READ"))
            throw new V2ApiException(403, "FORBIDDEN", "無權查詢此資料");
        boolean preview=request.isUserInRole("V2_PREVIEW");
        // Advisory eligibility only; every POST independently revalidates Origin, CSRF and service policy.
        boolean canSaveDraft=writeSettings.enabled() && preview && request.isUserInRole("V2_SESSION_MANAGE")
                && java.util.Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(request.getRemoteAddr());
        return new Access(preview,canSaveDraft);
    }
    public static void requirePreview(Access access, String status) {
        if (!"APPROVED".equals(status) && !access.preview())
            throw new V2ApiException(403, "FORBIDDEN", "無權預覽未發布版本");
    }
}
