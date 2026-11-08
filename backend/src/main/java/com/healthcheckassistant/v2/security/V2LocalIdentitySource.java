package com.healthcheckassistant.v2.security;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.Arrays;
import java.util.Set;

/** Local, explicitly provisioned identity only. Never falls back to a generated account. */
public final class V2LocalIdentitySource {
    private V2LocalIdentitySource() {}
    public record Identity(boolean enabled, UserDetails user) {
        @Override public String toString() { return "V2LocalIdentity[enabled=" + enabled + "]"; }
    }
    public static Identity load(Environment env, PasswordEncoder encoder) {
        if (!env.acceptsProfiles(Profiles.of("v2-local-dev"))) return new Identity(false,null);
        String flag = variable(env,"V2_TEST_AUTH_ENABLED","false");
        if ("false".equals(flag)) return new Identity(false,null);
        if (!"true".equals(flag)) throw invalid();
        if (!Set.of("127.0.0.1","::1","[::1]").contains(env.getProperty("server.address",""))
                || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy","none"))) throw invalid();
        String username = variable(env,"V2_TEST_USERNAME",null);
        String password = variable(env,"V2_TEST_PASSWORD",null);
        String permissions = variable(env,"V2_TEST_PERMISSIONS",null);
        if (username == null || username.isBlank() || username.length() > 64 || !username.equals(username.strip())
                || username.contains(":") || username.codePoints().anyMatch(Character::isISOControl)
                || password == null || password.isBlank() || password.length() < 12 || password.length() > 256
                || permissions == null || permissions.isBlank()) throw invalid();
        String[] roles = Arrays.stream(permissions.split(",",-1)).map(String::strip).toArray(String[]::new);
        if (Arrays.stream(roles).anyMatch(r -> !Set.of("V2_READ","V2_PREVIEW","V2_SESSION_MANAGE","V2_VISIT_READ").contains(r))
                || Arrays.stream(roles).distinct().count() != roles.length) throw invalid();
        var user = User.withUsername(username).password(encoder.encode(password)).roles(roles).build();
        return new Identity(true,user);
    }
    static String variable(Environment env,String key,String fallback) {
        if (!(env instanceof ConfigurableEnvironment configurable)) throw invalid();
        var source = configurable.getPropertySources().get(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        Object value = source instanceof SystemEnvironmentPropertySource ? source.getProperty(key) : null;
        return value == null ? fallback : value.toString();
    }
    private static IllegalStateException invalid() {
        // Do not include supplied usernames, secrets, or property binding rejected values.
        return new IllegalStateException("V2 local authentication requires complete identity settings, allowed permissions, and a literal loopback bind with forwarded headers disabled");
    }
}
