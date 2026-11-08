package com.healthcheckassistant.v2.visit;

import java.security.Principal;
import java.util.Optional;

/** Server-owned identity boundary. Never derive scope from request parameters, headers, or client storage. */
public interface VisitScopeResolver {
    Optional<VisitReadScope> resolve(Principal principal);
}
