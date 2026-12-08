package com.healthcheckassistant.v2.security;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * V2.1 U1: synthetic patient test accounts of the local integrated demo. Each synthetic patient logs in with its own
 * patient id (for example {@code P001}) and one shared demo password; the server, never the client, then decides which
 * patient's data is returned.
 *
 * <p>Off unless {@code V2_DEMO_PATIENT_ACCOUNTS_ENABLED=true}. When on, startup is refused (never falls back) unless the
 * profile is {@code v2-local-dev}, the integrated demo is enabled, the server binds to a literal loopback address with
 * forwarded headers disabled, the password ({@code V2_DEMO_PATIENT_PASSWORD}, 12–256 characters) comes from the
 * operating-system environment, and the general local identity does not use a patient-shaped username.
 *
 * <p>Only the SHA-256 digest of the password is kept, in memory, and compared in constant time; nothing is written to
 * disk or logged. A digest instead of PBKDF2 keeps 100 polling clients cheap; acceptable only because this is a
 * loopback-only synthetic demo.
 */
public final class DemoPatientAccounts {
    public static final String ENABLE = "V2_DEMO_PATIENT_ACCOUNTS_ENABLED";
    static final String PASSWORD = "V2_DEMO_PATIENT_PASSWORD";
    public static final String ROLE = "DEMO_PATIENT";
    private static final Pattern USERNAME = Pattern.compile("P[0-9]{3}");
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "[::1]");
    private static final DemoPatientAccounts DISABLED = new DemoPatientAccounts(null);

    private final byte[] digest;

    private DemoPatientAccounts(byte[] digest) { this.digest = digest; }

    public boolean enabled() { return digest != null; }

    /** A synthetic patient id as used for the account name. */
    public static boolean username(String value) { return value != null && USERNAME.matcher(value).matches(); }

    boolean matches(String raw) {
        return digest != null && raw != null && MessageDigest.isEqual(sha256(raw), digest);
    }

    @Override public String toString() { return "DemoPatientAccounts[enabled=" + enabled() + "]"; }

    static DemoPatientAccounts load(Environment env, V2LocalIdentitySource.Identity local) {
        String flag = V2LocalIdentitySource.variable(env, ENABLE, "false");
        if ("false".equals(flag)) return DISABLED;
        if (!"true".equals(flag)) throw invalid();
        if (!env.acceptsProfiles(Profiles.of("v2-local-dev"))
                || !"true".equalsIgnoreCase(env.getProperty("V2_SCHEDULER_INTEGRATED_ENABLED", "false").strip())) throw invalid();
        if (!LOOPBACK.contains(env.getProperty("server.address", ""))
                || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", ""))) throw invalid();
        String password = V2LocalIdentitySource.variable(env, PASSWORD, null);
        if (password == null || password.isBlank() || password.length() < 12 || password.length() > 256) throw invalid();
        if (local != null && local.enabled() && username(local.user().getUsername())) throw invalid();
        return new DemoPatientAccounts(sha256(password));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static IllegalStateException invalid() {
        // Never include the supplied values.
        return new IllegalStateException("Demo patient accounts require v2-local-dev, the integrated demo, a literal loopback "
                + "bind with forwarded headers disabled, a 12-256 character password from the environment and a local "
                + "identity that is not patient-shaped");
    }
}
