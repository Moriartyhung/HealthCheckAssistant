package com.healthcheckassistant.v2.security;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import java.util.Set;
import java.util.HashSet;

/** Explicit OS opt-in; never takes credentials or write approval from application properties. */
public record V2DraftSessionSettings(boolean enabled, Set<String> allowedOrigins) {
    public V2DraftSessionSettings { allowedOrigins = Set.copyOf(allowedOrigins); }
    private static final Set<String> LOCAL_ORIGINS = Set.of("http://127.0.0.1:5173","http://localhost:5173",
            "http://127.0.0.1:8080","http://localhost:8080");
    public static V2DraftSessionSettings load(Environment env, V2LocalIdentitySource.Identity identity) {
        String flag = V2LocalIdentitySource.variable(env,"V2_DRAFT_SESSION_WRITE_ENABLED","false");
        if ("false".equals(flag)) return new V2DraftSessionSettings(false,Set.of());
        if (!"true".equals(flag) || !env.acceptsProfiles(Profiles.of("v2-local-dev")) || !identity.enabled()
                || !Set.of("127.0.0.1","::1","[::1]").contains(env.getProperty("server.address",""))
                || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy","none"))) throw invalid();
        String raw = V2LocalIdentitySource.variable(env,"V2_DRAFT_SESSION_ALLOWED_ORIGINS","");
        Set<String> origins = new HashSet<>();
        for (String origin : raw.split(",",-1)) {
            if (!LOCAL_ORIGINS.contains(origin) || !origins.add(origin)) throw invalid();
        }
        return new V2DraftSessionSettings(true,origins);
    }
    private static IllegalStateException invalid() {
        return new IllegalStateException("V2 draft session writes require explicit local settings and exact allowed origins");
    }
}
