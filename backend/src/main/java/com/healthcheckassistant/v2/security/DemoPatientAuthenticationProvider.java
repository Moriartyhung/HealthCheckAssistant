package com.healthcheckassistant.v2.security;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Objects;

/**
 * V2.1 U1: authenticates a synthetic patient account (patient id + shared demo password). Usernames that are not
 * patient-shaped are left to the next provider; a patient-shaped username with a wrong password or an id the demo does
 * not have is refused. The only authority is {@code ROLE_DEMO_PATIENT}: no demo, staff or V2 read role.
 */
final class DemoPatientAuthenticationProvider implements AuthenticationProvider {
    private final DemoPatientAccounts accounts;
    private final DemoPatientDirectory directory;

    DemoPatientAuthenticationProvider(DemoPatientAccounts accounts, DemoPatientDirectory directory) {
        this.accounts = Objects.requireNonNull(accounts);
        this.directory = Objects.requireNonNull(directory);
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        String name = authentication.getName();
        if (!DemoPatientAccounts.username(name)) return null;
        if (!(authentication.getCredentials() instanceof String raw) || !accounts.matches(raw) || !directory.exists(name)) {
            throw new BadCredentialsException("Bad credentials");
        }
        return UsernamePasswordAuthenticationToken.authenticated(name, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + DemoPatientAccounts.ROLE)));
    }

    @Override
    public boolean supports(Class<?> type) { return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type); }
}
