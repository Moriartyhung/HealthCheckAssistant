package com.healthcheckassistant.v2.security;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Set;

/**
 * Stage 07B W2: the dedicated local test account allowed to call the plan-store write commands. It exists only in the
 * isolated plan-store test mode (profile {@value #PROFILE} and {@code HC_PLANSTORE_ORACLE_ENABLED=true}) or, since V2.1
 * A2, in the synthetic demo mode of {@link PlanStoreApiMode}; it is read only from the operating-system environment,
 * like {@link V2LocalIdentitySource}, never from configuration files.
 *
 * <p>Roles: {@code V2_READ} and {@code V2_EXECUTION_WRITE}. {@code V2_EXECUTION_WRITE} is not a permission the general
 * local identity can be given, so the read-only account can never become a writer by configuration.</p>
 */
public final class PlanStoreWriteIdentity {
    static final String PROFILE = "scheduler-oracle-test";
    static final String ENABLE = "HC_PLANSTORE_ORACLE_ENABLED";
    static final String USERNAME = "V2_EXECUTION_TEST_USERNAME";
    static final String PASSWORD = "V2_EXECUTION_TEST_PASSWORD";
    static final String WRITE_ROLE = "V2_EXECUTION_WRITE";
    static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "[::1]");

    private final UserDetails user;

    private PlanStoreWriteIdentity(UserDetails user) { this.user = user; }

    UserDetails user() { return user; }

    String username() { return user.getUsername(); }

    @Override public String toString() { return "PlanStoreWriteIdentity[configured]"; }

    /**
     * Refuses (never falls back) unless: the isolated test mode is on; the server binds to a literal loopback address with
     * forwarded headers disabled; the username and password are complete; and the account differs from the general local
     * identity. Messages never contain the supplied values.
     */
    static PlanStoreWriteIdentity load(Environment env, PasswordEncoder encoder, V2LocalIdentitySource.Identity readIdentity) {
        boolean oracle = env.acceptsProfiles(Profiles.of(PROFILE)) && "true".equals(env.getProperty(ENABLE, "false").strip());
        if (!oracle && !PlanStoreApiMode.demo(env)) {
            throw invalid();
        }
        if (!LOOPBACK.contains(env.getProperty("server.address", ""))
                || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", ""))) {
            throw invalid();
        }
        String username = V2LocalIdentitySource.variable(env, USERNAME, null);
        String password = V2LocalIdentitySource.variable(env, PASSWORD, null);
        if (username == null || username.isBlank() || username.length() > 64 || !username.equals(username.strip())
                || username.contains(":") || !username.matches("[A-Za-z0-9._@-]+")
                || password == null || password.isBlank() || password.length() < 12 || password.length() > 256) {
            throw invalid();
        }
        if (readIdentity != null && readIdentity.enabled() && readIdentity.user().getUsername().equalsIgnoreCase(username)) {
            throw invalid();
        }
        var user = User.withUsername(username).password(encoder.encode(password)).roles("V2_READ", WRITE_ROLE).build();
        return new PlanStoreWriteIdentity(user);
    }

    private static IllegalStateException invalid() {
        // Do not include supplied usernames, secrets or addresses.
        return new IllegalStateException("The plan-store write account requires the isolated test mode, a literal loopback bind "
                + "with forwarded headers disabled, a complete dedicated account and a password of at least 12 characters");
    }
}
