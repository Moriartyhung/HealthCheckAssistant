package com.healthcheckassistant.v2.security;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockPropertySource;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stage 07B W2: when the plan-store write account may exist, offline. */
class PlanStoreWriteIdentityTest {
    private static final PasswordEncoder ENCODER = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private static final String SECRET = "write-secret-0123456789";

    private static StandardEnvironment env(Map<String, Object> system, String... profiles) {
        var env = new StandardEnvironment();
        env.setActiveProfiles(profiles);
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, system));
        env.getPropertySources().addFirst(new MockPropertySource().withProperty("server.address", "127.0.0.1")
                .withProperty("server.forward-headers-strategy", "none").withProperty("HC_PLANSTORE_ORACLE_ENABLED", "true"));
        return env;
    }

    private static Map<String, Object> account(String user, String password) {
        var map = new HashMap<String, Object>();
        if (user != null) map.put("V2_EXECUTION_TEST_USERNAME", user);
        if (password != null) map.put("V2_EXECUTION_TEST_PASSWORD", password);
        return map;
    }

    private static final V2LocalIdentitySource.Identity NONE = new V2LocalIdentitySource.Identity(false, null);

    @Test void createdWithBothRolesInTheIsolatedModeOnly() {
        var identity = PlanStoreWriteIdentity.load(env(account("w2-writer", SECRET), "scheduler-oracle-test"), ENCODER, NONE);
        assertThat(identity.username()).isEqualTo("w2-writer");
        assertThat(identity.user().getAuthorities()).extracting(Object::toString)
                .containsExactlyInAnyOrder("ROLE_V2_READ", "ROLE_V2_EXECUTION_WRITE");
        assertThat(identity.user().getPassword()).doesNotContain(SECRET);
        assertThat(identity.toString()).doesNotContain("w2-writer");
        assertThatThrownBy(() -> PlanStoreWriteIdentity.load(env(account("w2-writer", SECRET)), ENCODER, NONE))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PlanStoreWriteIdentity.load(env(account("w2-writer", SECRET), "scheduler-oracle-production"), ENCODER, NONE))
                .isInstanceOf(IllegalStateException.class);
        var off = env(account("w2-writer", SECRET), "scheduler-oracle-test");
        off.getPropertySources().addFirst(new MockPropertySource("off").withProperty("HC_PLANSTORE_ORACLE_ENABLED", "false"));
        assertThatThrownBy(() -> PlanStoreWriteIdentity.load(off, ENCODER, NONE)).isInstanceOf(IllegalStateException.class);
    }

    @Test void incompleteWeakOrSharedAccountsAndNonLoopbackBindsAreRefused() {
        for (var bad : new Map[] {account(null, SECRET), account("w2-writer", null), account("w2-writer", "short"),
                account(" w2-writer", SECRET), account("w2:writer", SECRET), account("w2 writer", SECRET), account("", SECRET)}) {
            @SuppressWarnings("unchecked") Map<String, Object> system = bad;
            assertThatThrownBy(() -> PlanStoreWriteIdentity.load(env(system, "scheduler-oracle-test"), ENCODER, NONE))
                    .isInstanceOf(IllegalStateException.class).hasMessageNotContaining(SECRET);
        }
        var reader = new V2LocalIdentitySource.Identity(true, User.withUsername("w2-writer").password("x").roles("V2_READ").build());
        assertThatThrownBy(() -> PlanStoreWriteIdentity.load(env(account("W2-WRITER", SECRET), "scheduler-oracle-test"), ENCODER, reader))
                .isInstanceOf(IllegalStateException.class);
        for (var address : new String[] {"0.0.0.0", "192.168.0.2", "localhost", ""}) {
            var env = env(account("w2-writer", SECRET), "scheduler-oracle-test");
            env.getPropertySources().addFirst(new MockPropertySource("bind").withProperty("server.address", address));
            assertThatThrownBy(() -> PlanStoreWriteIdentity.load(env, ENCODER, NONE)).isInstanceOf(IllegalStateException.class);
        }
        var forwarded = env(account("w2-writer", SECRET), "scheduler-oracle-test");
        forwarded.getPropertySources().addFirst(new MockPropertySource("fwd").withProperty("server.forward-headers-strategy", "native"));
        assertThatThrownBy(() -> PlanStoreWriteIdentity.load(forwarded, ENCODER, NONE)).isInstanceOf(IllegalStateException.class);
    }

    @Test void theGeneralLocalIdentityCannotBeGivenTheWriteRole() {
        var env = new StandardEnvironment();
        env.setActiveProfiles("v2-local-dev");
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of(
                        "V2_TEST_AUTH_ENABLED", "true", "V2_TEST_USERNAME", "reader", "V2_TEST_PASSWORD", SECRET,
                        "V2_TEST_PERMISSIONS", "V2_READ,V2_EXECUTION_WRITE")));
        env.getPropertySources().addFirst(new MockPropertySource().withProperty("server.address", "127.0.0.1")
                .withProperty("server.forward-headers-strategy", "none"));
        assertThatThrownBy(() -> V2LocalIdentitySource.load(env, ENCODER)).isInstanceOf(IllegalStateException.class);
    }
}
