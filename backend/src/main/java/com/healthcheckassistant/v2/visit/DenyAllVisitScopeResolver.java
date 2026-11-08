package com.healthcheckassistant.v2.visit;

import java.security.Principal;
import java.util.Optional;

/** Safe default. Production has no trusted patient grant adapter and local roles alone grant no patient access. */
public final class DenyAllVisitScopeResolver implements VisitScopeResolver {
    @Override public Optional<VisitReadScope> resolve(Principal principal) { return Optional.empty(); }
}
