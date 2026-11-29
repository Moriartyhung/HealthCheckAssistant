package com.healthcheckassistant.v2.scheduling.oracle;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

/**
 * Ephemeral read-only and write accounts for the plan-store security tests, generated in memory per JVM. Replaces only this
 * Spring context's system-environment source; never the operating system's environment.
 */
public final class PlanStoreTestIdentities implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    public static final String READER = "planstore-reader-test";
    public static final String WRITER = "planstore-writer-test";
    public static final String READER_PASSWORD = secret();
    public static final String WRITER_PASSWORD = secret();

    private static String secret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Override public void initialize(ConfigurableApplicationContext context) {
        var source = new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of(
                "V2_TEST_AUTH_ENABLED", "true", "V2_TEST_USERNAME", READER, "V2_TEST_PASSWORD", READER_PASSWORD,
                "V2_TEST_PERMISSIONS", "V2_READ",
                "V2_EXECUTION_TEST_USERNAME", WRITER, "V2_EXECUTION_TEST_PASSWORD", WRITER_PASSWORD));
        context.getEnvironment().getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, source);
    }
}
