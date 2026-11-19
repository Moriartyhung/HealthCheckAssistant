package com.healthcheckassistant.v2.security;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.Set;

/** Startup opt-in shared by the scheduler demo and its request guard. */
public record SchedulerDemoAccess(boolean enabled) {
    static SchedulerDemoAccess load(Environment environment, V2LocalIdentitySource.Identity identity) {
        return new SchedulerDemoAccess(
                "true".equals(V2LocalIdentitySource.variable(environment, "V2_SCHEDULER_DEMO_ENABLED", "false"))
                        && environment.acceptsProfiles(Profiles.of("v2-local-dev"))
                        && identity.enabled()
                        && Set.of("127.0.0.1", "::1", "[::1]").contains(environment.getProperty("server.address", ""))
                        && "none".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy", "")));
    }
}
