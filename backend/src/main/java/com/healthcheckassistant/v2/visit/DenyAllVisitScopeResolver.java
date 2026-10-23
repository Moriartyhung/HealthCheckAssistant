package com.healthcheckassistant.v2.visit;

import org.springframework.stereotype.Component;
import java.security.Principal;
import java.util.Optional;

/** No trusted patient grant source exists yet. Local roles alone intentionally grant no patient access. */
@Component
public final class DenyAllVisitScopeResolver implements VisitScopeResolver {
    @Override public Optional<VisitReadScope> resolve(Principal principal) { return Optional.empty(); }
}
