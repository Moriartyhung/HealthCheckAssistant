package com.healthcheckassistant.v2.security;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * When the plan-store API (P1–P4) exists. Two mutually exclusive modes:
 * <ul>
 *   <li><b>Oracle test</b> (Stage 07B W1): profile {@value #ORACLE_PROFILE} and {@code HC_PLANSTORE_ORACLE_ENABLED=true}.
 *       Unchanged from W1–W3.</li>
 *   <li><b>Synthetic demo</b> (V2.1 A2): profile {@value #DEMO_PROFILE}, the integrated demo
 *       ({@code V2_SCHEDULER_INTEGRATED_ENABLED=true}) and {@code V2_DEMO_PLANSTORE_ENABLED=true}, and the Oracle
 *       switch off. The API then reads and writes the integrated demo's own state; nothing reaches a database.</li>
 * </ul>
 * Without either mode the paths, the write chain and the CSRF endpoint do not exist.
 */
public final class PlanStoreApiMode {
    public static final String ORACLE_PROFILE = "scheduler-oracle-test";
    public static final String ORACLE_ENABLE = "HC_PLANSTORE_ORACLE_ENABLED";
    public static final String DEMO_PROFILE = "v2-local-dev";
    public static final String DEMO_ENABLE = "V2_DEMO_PLANSTORE_ENABLED";
    public static final String INTEGRATED_ENABLE = "V2_SCHEDULER_INTEGRATED_ENABLED";

    private PlanStoreApiMode() {}

    public static boolean oracle(Environment env) {
        return env.acceptsProfiles(Profiles.of(ORACLE_PROFILE)) && on(env, ORACLE_ENABLE);
    }

    public static boolean demo(Environment env) {
        return env.acceptsProfiles(Profiles.of(DEMO_PROFILE)) && on(env, DEMO_ENABLE) && on(env, INTEGRATED_ENABLE)
                && !on(env, ORACLE_ENABLE) && !env.acceptsProfiles(Profiles.of(ORACLE_PROFILE));
    }

    public static boolean enabled(Environment env) { return oracle(env) || demo(env); }

    private static boolean on(Environment env, String key) {
        return "true".equalsIgnoreCase(env.getProperty(key, "false").strip());
    }

    /** Either mode: the API controller, the write chain and the CSRF endpoint. */
    public static final class Enabled implements Condition {
        @Override public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return enabled(context.getEnvironment());
        }
    }

    /** Synthetic demo mode only: the demo wiring. */
    public static final class Demo implements Condition {
        @Override public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return demo(context.getEnvironment());
        }
    }
}
