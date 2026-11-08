package com.healthcheckassistant.v2.security;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.healthcheckassistant.v2.visit.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.*;
import java.io.IOException;
import java.nio.file.*;
import java.security.Principal;
import java.time.*;
import java.util.*;

/** Local synthetic-data adapter only. Reads authoritative grants on every check; never caches a successful read. */
public final class LocalVisitScopeResolver implements VisitScopeResolver {
    static final int MAX_BYTES=65536;
    private final Path file;
    private final String subject;
    private final UserDetailsService users;
    private final Clock clock;
    private final ObjectMapper json=new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    LocalVisitScopeResolver(Path file,String subject,UserDetailsService users,Clock clock) {
        this.file=file;this.subject=subject;this.users=users;this.clock=clock;
    }
    @Override public Optional<VisitReadScope> resolve(Principal principal) {
        try {
            // Accept a server-authenticated local identity, never a bare Principal, header or client-supplied subject.
            if(!(principal instanceof UsernamePasswordAuthenticationToken auth) || !auth.isAuthenticated()
                    || !(auth.getPrincipal() instanceof UserDetails supplied) || !subject.equals(auth.getName())
                    || !subject.equals(supplied.getUsername())) return Optional.empty();
            var current=users.loadUserByUsername(subject);
            if(!current.isEnabled() || !current.isAccountNonLocked() || !current.isAccountNonExpired()
                    || !current.isCredentialsNonExpired()
                    || !new HashSet<>(current.getAuthorities()).equals(new HashSet<>(auth.getAuthorities())))
                return Optional.empty();
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
            byte[] bytes;
            try(var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
                bytes=input.readNBytes(MAX_BYTES+1);
            }
            if(bytes.length>MAX_BYTES) return Optional.empty();
            var root=json.readTree(bytes);
            if(!keys(root,Set.of("schemaVersion","subject","expiresAt","grants"))
                    || !root.get("schemaVersion").isIntegralNumber() || !root.get("schemaVersion").canConvertToInt()
                    || root.get("schemaVersion").intValue()!=1
                    || !root.get("subject").isTextual() || !subject.equals(root.get("subject").textValue())
                    || !root.get("expiresAt").isTextual()
                    || !clock.instant().isBefore(Instant.parse(root.get("expiresAt").textValue())))
                return Optional.empty();
            var grants=root.get("grants");
            if(!grants.isArray() || grants.isEmpty() || grants.size()>256) return Optional.empty();
            var pairs=new TreeMap<String,Set<String>>();
            for(var grant:grants) {
                if(!keys(grant,Set.of("sessionId","patientId"))
                        || !grant.get("sessionId").isTextual() || !grant.get("patientId").isTextual())
                    return Optional.empty();
                String session=grant.get("sessionId").textValue(), patient=grant.get("patientId").textValue();
                // This opt-in adapter cannot be used to configure real patient identifiers.
                if(!patient.matches("SYNTHETIC-[A-Za-z0-9_-]{1,10}")
                        || !pairs.computeIfAbsent(session,k->new TreeSet<>()).add(patient)) return Optional.empty();
            }
            return Optional.of(new VisitReadScope(subject,pairs));
        } catch(IOException | RuntimeException e) {
            // Missing/replaced/invalid file, expired grant, revoked identity, or source failure all fail closed.
            // Do not disclose a local path, subject, patient ID or parser/identity exception in API errors or logs.
            return Optional.empty();
        }
    }
    private static boolean keys(JsonNode node,Set<String> expected) {
        if(node==null || !node.isObject()) return false;
        var actual=new HashSet<String>();node.fieldNames().forEachRemaining(actual::add);
        return actual.equals(expected);
    }
    @Override public String toString() { return "LocalVisitScopeResolver[redacted]"; }
}
