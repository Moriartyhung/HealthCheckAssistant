package com.healthcheckassistant.v2.registration;

import java.util.*;

/** Explicit trusted policy evidence. No automatic FIRST/LAST insertion exists in F4A. */
public record RegistrationPolicy(String reference,FirstLast firstLast,Map<String,Set<String>> allowedVariants,
        Set<String> variantDecisionRequiredExamCodes,Set<String> allowedMobilityProfiles) {
    public enum FirstLast { UNCONFIRMED, EXPLICIT_REQUIREMENTS_ONLY }
    public RegistrationPolicy {
        if(allowedVariants!=null) {
            var copy=new LinkedHashMap<String,Set<String>>();
            allowedVariants.forEach((key,value)->copy.put(key,value==null?null:Collections.unmodifiableSet(new LinkedHashSet<>(value))));
            allowedVariants=Collections.unmodifiableMap(copy);
        }
        if(variantDecisionRequiredExamCodes!=null)
            variantDecisionRequiredExamCodes=Collections.unmodifiableSet(new LinkedHashSet<>(variantDecisionRequiredExamCodes));
        if(allowedMobilityProfiles!=null)
            allowedMobilityProfiles=Collections.unmodifiableSet(new LinkedHashSet<>(allowedMobilityProfiles));
    }
    public static RegistrationPolicy unconfirmed() {
        return new RegistrationPolicy(null,FirstLast.UNCONFIRMED,Map.of(),Set.of(),Set.of());
    }
}
