package com.healthcheckassistant.v2.security;

import com.healthcheckassistant.v2.visit.*;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;

/** No production grant adapter is installed. Explicit OS opt-in is confined to the single local profile. */
@Configuration(proxyBeanMethods=false)
public class V2VisitScopeConfiguration {
    @Bean VisitScopeResolver visitScopeResolver(Environment env,V2LocalIdentitySource.Identity identity,
            InMemoryUserDetailsManager users) {
        // Even production + v2-local-dev together must never install a permissive resolver.
        if(!Arrays.equals(env.getActiveProfiles(),new String[]{"v2-local-dev"})) return new DenyAllVisitScopeResolver();
        String enabled=V2LocalIdentitySource.variable(env,"V2_LOCAL_VISIT_SCOPE_ENABLED","false");
        if("false".equals(enabled)) return new DenyAllVisitScopeResolver();
        if(!"true".equals(enabled) || !identity.enabled()
                || !java.util.Set.of("127.0.0.1","::1","[::1]").contains(env.getProperty("server.address",""))
                || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy","none")))
            throw invalid();
        String raw=V2LocalIdentitySource.variable(env,"V2_LOCAL_VISIT_SCOPE_FILE",null);
        try {
            if(raw==null || raw.isBlank()) throw invalid();
            var file=Path.of(raw);
            if(!file.isAbsolute()) throw invalid();
            return new LocalVisitScopeResolver(file.normalize(),identity.user().getUsername(),users,Clock.systemUTC());
        } catch(RuntimeException e) { throw invalid(); }
    }
    private static IllegalStateException invalid() {
        return new IllegalStateException("Local synthetic visit scope requires explicit OS opt-in, local identity, loopback and an absolute grant-file path");
    }
}
