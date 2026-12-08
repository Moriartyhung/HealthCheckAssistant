package com.healthcheckassistant.v2.security;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockPropertySource;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.User;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** V2.1 U1: when synthetic patient accounts exist and how they authenticate, offline. */
class DemoPatientAccountsTest {
    private static final String SHARED = "demo-patient-secret-01";
    private static final V2LocalIdentitySource.Identity NONE = new V2LocalIdentitySource.Identity(false, null);

    private static StandardEnvironment env(Map<String, Object> system, String profile, String integrated, String address) {
        var env = new StandardEnvironment();
        if (profile != null) env.setActiveProfiles(profile);
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, system));
        env.getPropertySources().addFirst(new MockPropertySource().withProperty("server.address", address)
                .withProperty("server.forward-headers-strategy", "none").withProperty("V2_SCHEDULER_INTEGRATED_ENABLED", integrated));
        return env;
    }

    private static StandardEnvironment env(Map<String, Object> system) { return env(system, "v2-local-dev", "true", "127.0.0.1"); }

    private static Map<String, Object> on(String password) {
        var map = new HashMap<String, Object>();
        map.put(DemoPatientAccounts.ENABLE, "true");
        if (password != null) map.put(DemoPatientAccounts.PASSWORD, password);
        return map;
    }

    @Test void offByDefaultAndOnOnlyWithEveryCondition() {
        assertThat(DemoPatientAccounts.load(env(Map.of()), NONE).enabled()).isFalse();
        var accounts = DemoPatientAccounts.load(env(on(SHARED)), NONE);
        assertThat(accounts.enabled()).isTrue();
        assertThat(accounts.toString()).doesNotContain(SHARED);
        for (var refused : new StandardEnvironment[]{
                env(on(null)), env(on("short-pass")), env(on(" ".repeat(20))), env(on("x".repeat(257))),
                env(on(SHARED), null, "true", "127.0.0.1"), env(on(SHARED), "v2-local-dev", "false", "127.0.0.1"),
                env(on(SHARED), "v2-local-dev", "true", "0.0.0.0"), env(Map.of(DemoPatientAccounts.ENABLE, "yes"))}) {
            assertThatThrownBy(() -> DemoPatientAccounts.load(refused, NONE)).isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining(SHARED);
        }
        var patientShapedLocal = new V2LocalIdentitySource.Identity(true, User.withUsername("P001").password("x").roles("V2_READ").build());
        assertThatThrownBy(() -> DemoPatientAccounts.load(env(on(SHARED)), patientShapedLocal)).isInstanceOf(IllegalStateException.class);
    }

    @Test void onlyPatientShapedNamesOfTheCohortWithTheSharedPasswordAuthenticate() {
        var provider = new DemoPatientAuthenticationProvider(DemoPatientAccounts.load(env(on(SHARED)), NONE),
                id -> id.compareTo("P010") <= 0);
        var ok = provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("P007", SHARED));
        assertThat(ok.getName()).isEqualTo("P007");
        assertThat(ok.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_DEMO_PATIENT");
        assertThat(ok.getCredentials()).isNull();
        assertThatThrownBy(() -> provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("P007", SHARED + "x")))
                .isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("P011", SHARED)))
                .isInstanceOf(BadCredentialsException.class);
        // Not patient-shaped: left to the local demo identity.
        assertThat(provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("p007", SHARED))).isNull();
        assertThat(provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("local-readonly-test", SHARED))).isNull();
        assertThat(DemoPatientAccounts.username("P100")).isTrue();
        assertThat(DemoPatientAccounts.username("P1000")).isFalse();
        assertThat(DemoPatientAccounts.username(null)).isFalse();
    }
}
