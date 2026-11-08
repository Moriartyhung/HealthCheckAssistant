package com.healthcheckassistant.v2.registration;

import java.nio.charset.Charset;
import java.util.*;

/** Caller-supplied trusted snapshot, never client claims. Freshness must be revalidated by a future transaction. */
public record RegistrationContext(String sessionId,String rulesetId,String versionCode,String rulesetStatus,
        String sessionMode,String sessionStatus,String rulesetRowVersion,String sessionRowVersion,String stateRev,
        String scopeGeneration,Charset patientIdCharset,List<ExamDefinition> definitions,List<Rule> rules,
        RegistrationPolicy policy) {
    public RegistrationContext {
        if(definitions!=null) definitions=Collections.unmodifiableList(new ArrayList<>(definitions));
        if(rules!=null) rules=Collections.unmodifiableList(new ArrayList<>(rules));
    }
    public record ExamDefinition(String rulesetId,String examDefId,String examCode,String kind,String flowRole) {}
    public record Rule(String rulesetId,String ruleCode,String type,String strength,String fromExamId,String toExamId,
            String appliesVariant,String fromAnchor,String toAnchor,Long minLagSec,Long maxLagSec) {}
}
