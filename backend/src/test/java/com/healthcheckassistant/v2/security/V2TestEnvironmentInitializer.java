package com.healthcheckassistant.v2.security;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import java.util.Map;

/** Isolated Spring environment source only; never changes the operating system or another JVM's environment. */
public final class V2TestEnvironmentInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override public void initialize(ConfigurableApplicationContext context) {
        var source = new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of("V2_TEST_AUTH_ENABLED","true","V2_TEST_USERNAME",V2TestIdentity.USERNAME,
                        "V2_TEST_PASSWORD",V2TestIdentity.PASSWORD,"V2_TEST_PERMISSIONS","V2_READ,V2_PREVIEW"));
        context.getEnvironment().getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,source);
    }
}
